import type { IntegrationsView } from "@shared/integrations";
import { expect, it } from "vitest";
import { connectClient } from "../../../tests/helpers/connectionClient";
import { home } from "../../../tests/helpers/connectionHome";
import type { CoreDispatch } from "../dispatcher";

// The Mac apps kind (`mac-apps-integration`, issue #1716): a view from before
// reads the integration kinds as a closed list, so its answers and pushes
// leave the Mac apps row out and its other rows come as before; a view naming
// the change reads the row.
it("leaves the Mac apps row out for a view without the change", async () => {
  const row = (id: string, kind: "mcp" | "mac-apps") => ({
    id,
    kind,
    name: id,
    account: null,
    health: "ok" as const,
    paused: false,
    actions: [],
  });
  const listed: IntegrationsView = {
    integrations: [row("mcp-notes", "mcp"), row("mac-apps", "mac-apps")],
    addable: [],
  };
  const at = await home({
    dispatch: (async (channel) => {
      if (channel === "inf:integrations:list") return listed;
      throw new Error("Unexpected request");
    }) as CoreDispatch,
  });
  const grant = await at.join();
  const changes = ["mcp-command-edit", "integration-sign-in-attempts", "integration-runs-at"];
  const older = await connectClient(grant, { changes });
  const current = await connectClient(grant, { changes: [...changes, "mac-apps-integration"] });
  const withoutMacApps = { ...listed, integrations: [row("mcp-notes", "mcp")] };
  expect(await older.invoke("inf:integrations:list", [])).toEqual(withoutMacApps);
  expect(await current.invoke("inf:integrations:list", [])).toEqual(listed);
  at.events.emit("inf:integrations", listed);
  expect((await older.push((push) => push.channel === "inf:integrations")).payload).toEqual(
    withoutMacApps,
  );
  expect((await current.push((push) => push.channel === "inf:integrations")).payload).toEqual(
    listed,
  );
  await older.close();
  await current.close();
});
