import { createServer, type Server, type Socket } from "node:net";
import { join } from "node:path";
import type { IntegrationAsk } from "@shared/writeAsk";
import { afterEach, describe, expect, it } from "vitest";
import { scratchDir, socketScratchDir } from "../../../../tests/helpers/scratchDirs";
import { IntegrationOutcomeUnknown } from "../binding";
import { IntegrationSettingsStore, IntegrationsService } from "../index";
import { MAC_APPS_FENCE, macAppsIntegration, macHelperLink } from "./macApps";

/**
 * Issue #1716: crewmates operate other Mac apps through a separate helper,
 * every action behind the integration approvals. The helper's Swift source
 * needs a Mac's permissions to run for real, so these tests stand a socket
 * server in for it, speaking its line-per-request JSON protocol, and drive
 * the binding and the integrations service against it.
 */

const SAFARI_TREE =
  '[app] AXApplication "Safari"\n  [0] AXWindow "Inbox"\n    [0.1] AXButton "Send"';
const PNG = Buffer.from([0x89, 0x50, 0x4e, 0x47]);

type Seen = {
  op: string;
  app?: string;
  element?: string;
  role?: string;
  label?: string;
  text?: string;
};

function fakeHelper(options: { silent?: boolean } = {}) {
  const seen: Seen[] = [];
  const socketPath = join(socketScratchDir("inf-mh-"), "s");
  let stopped: () => void = () => {};
  const sawStop = new Promise<void>((resolve) => {
    stopped = resolve;
  });
  let server: Server | undefined;
  const sockets: Socket[] = [];
  const launch = async (path: string) => {
    server = createServer((socket) => {
      sockets.push(socket);
      let pending = "";
      socket.on("data", (chunk) => {
        pending += String(chunk);
        for (let at = pending.indexOf("\n"); at >= 0; at = pending.indexOf("\n")) {
          const request = JSON.parse(pending.slice(0, at)) as Seen & { id: number };
          pending = pending.slice(at + 1);
          seen.push(request);
          if (request.op === "stop") stopped();
          if (options.silent || request.op === "stop") continue;
          const answer = (fields: object) =>
            socket.write(`${JSON.stringify({ id: request.id, ...fields })}\n`);
          if (request.op === "status")
            answer({
              ok: true,
              accessibility: true,
              screenRecording: false,
              apps: ["Safari (com.apple.Safari)"],
            });
          else if (request.op === "observe") answer({ ok: true, text: SAFARI_TREE });
          else if (request.op === "screenshot") answer({ ok: true, png: PNG.toString("base64") });
          else if (
            request.op === "press" &&
            (request.role !== "AXButton" || request.label !== "Send")
          )
            answer({
              ok: false,
              error: "That element changed since it was observed; observe the app again.",
            });
          else answer({ ok: true, text: "Pressed." });
        }
      });
    });
    await new Promise<void>((resolve) => server?.listen(path, resolve));
  };
  const link = macHelperLink({ socketPath: () => socketPath, launch, timeoutMs: 300, tries: 4 });
  return {
    seen,
    sawStop,
    link,
    stop: async () => {
      for (const socket of sockets) socket.destroy();
      await new Promise((resolve) => (server ? server.close(resolve) : resolve(undefined)));
    },
  };
}

let open: ReturnType<typeof fakeHelper> | undefined;
afterEach(async () => {
  await open?.stop();
  open = undefined;
});

describe("the Mac apps binding", () => {
  it("lists what the helper can do and which apps are open", async () => {
    open = fakeHelper();
    const binding = macAppsIntegration({ link: open.link });
    const answer = await binding.call("mac-apps", "mac_status", {}, { kind: "firstmate" });
    expect(answer.text).toBe(
      "Accessibility: on. Screen Recording: off.\nOpen apps:\nSafari (com.apple.Safari)",
    );
  });

  it("sends an element's path, role and label with a press, and answers the helper's refusal in its words", async () => {
    open = fakeHelper();
    const binding = macAppsIntegration({ link: open.link });
    const caller = { kind: "task", taskId: "t1" } as const;
    const pressed = await binding.call(
      "mac-apps",
      "mac_press",
      { app: "Safari", element: "0.1", role: "AXButton", label: "Send" },
      caller,
    );
    expect(pressed.text).toBe("Pressed.");
    expect(open.seen.at(-1)).toMatchObject({
      op: "press",
      app: "Safari",
      element: "0.1",
      role: "AXButton",
      label: "Send",
    });
    const stale = await binding.call(
      "mac-apps",
      "mac_press",
      { app: "Safari", element: "0.1", role: "AXButton", label: "Delete" },
      caller,
    );
    expect(stale).toEqual({
      text: "That element changed since it was observed; observe the app again.",
      refused: "refused",
    });
  });

  it("delivers a screenshot as a file and marks window text as from outside", async () => {
    open = fakeHelper();
    const binding = macAppsIntegration({ link: open.link });
    const shot = await binding.call(
      "mac-apps",
      "mac_screenshot",
      { app: "Safari" },
      { kind: "task", taskId: "t1" },
    );
    expect(shot.file).toEqual({ name: "Safari.png", type: "image/png", bytes: PNG });
    expect(binding.fence).toBe(MAC_APPS_FENCE);
    expect(binding.kept?.days).toBe(30);
    expect(
      binding.connections()[0]?.actions.find((a) => a.name === "mac_screenshot")?.delivers,
    ).toBe("file");
  });

  it("does not count a press as unsent when the helper stays silent", async () => {
    open = fakeHelper({ silent: true });
    const binding = macAppsIntegration({ link: open.link });
    await expect(
      binding.call(
        "mac-apps",
        "mac_press",
        { app: "Safari", element: "0", role: "AXButton", label: "Send" },
        { kind: "task", taskId: "t1" },
      ),
    ).rejects.toBeInstanceOf(IntegrationOutcomeUnknown);
  });

  it("tells the helper to stop when the app closes", async () => {
    open = fakeHelper();
    const binding = macAppsIntegration({ link: open.link });
    await binding.call("mac-apps", "mac_status", {}, { kind: "firstmate" });
    await binding.close?.();
    await open.sawStop;
    expect(open.seen.map((r) => r.op)).toEqual(["status", "stop"]);
  });

  it("answers a refusal, not a crash, when the helper cannot be started", async () => {
    const link = macHelperLink({
      socketPath: () => "/tmp/inf-mh-never/s",
      launch: async () => {
        throw new Error("no such app");
      },
    });
    const answer = await macAppsIntegration({ link }).call(
      "mac-apps",
      "mac_status",
      {},
      { kind: "firstmate" },
    );
    expect(answer).toEqual({
      text: "The Mac helper is not available: no such app",
      refused: "refused",
    });
  });
});

describe("Mac apps behind the integration approvals", () => {
  it("holds a crewmate's press until the captain approves it, and sends the helper nothing before", async () => {
    open = fakeHelper();
    const store = new IntegrationSettingsStore(join(scratchDir("inf-mac-apps-"), "integrations"));
    const kept = new Map<string, IntegrationAsk>();
    const service = new IntegrationsService({
      bindings: [macAppsIntegration({ link: open.link })],
      store,
      asks: {
        keep: (_task, ask) => {
          kept.set(ask.id, ask);
        },
        present: () => {},
        take: (_task, id) => {
          const ask = kept.get(id);
          return ask ? { ask } : { refused: "absent" };
        },
        record: () => {},
      },
    });
    expect(service.view().integrations[0]?.actions.map((a) => a.rule)).toEqual(
      Array(6).fill("ask"),
    );
    const crew = service.forTask("task-1");
    const input = { app: "Safari", element: "0.1", role: "AXButton", label: "Send" };
    await crew.call(
      "Mac apps",
      "mac_press",
      input,
      undefined,
      "Send the draft the captain asked for.",
    );
    expect(open.seen).toEqual([]);
    const ask = [...kept.values()][0];
    expect(ask).toMatchObject({ action: "mac_press", effect: "changes" });
    const sent = await service.sendAsk("task-1", ask?.id ?? "", "once");
    expect(sent.answer).toMatch(
      /\[\[mac-app-content fence=\w+ read=[^\]]+\]\]\nPressed\.\n\[\[\/mac-app-content/,
    );
    expect(open.seen.map((r) => r.op)).toEqual(["press"]);
  });
});
