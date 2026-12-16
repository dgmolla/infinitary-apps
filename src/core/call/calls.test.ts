import { type Card, cardSchema } from "@shared/cards";
import type { FmEvent } from "@shared/events";
import {
  type CallLive,
  GROK_VOICE_MODEL,
  LIVE_VOICE_APPROVAL_VERSION,
  LIVE_VOICE_GROK_PROVIDER,
} from "@shared/liveVoice";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { WORK_FAILED_RESULT } from "../prompts/liveVoiceCall";
import { openInMemoryDatabase } from "../storage/db";
import { SettingsStore } from "../storage/settingsStore";
import { type CallFirstMate, Calls, LIVE_VOICE_CALL_PURPOSE } from "./calls";
import { GrokVoiceStandIn } from "./grokVoiceStandIn";
import type { LiveVoiceKeys } from "./liveVoiceKeys";
import { LIVE_VOICE_CHECK_PURPOSE, LiveVoiceModels } from "./liveVoiceModels";

/**
 * INF-13678, from the captain's words: a call should "feel like a phone call
 * with the first mate", the first mate "needs to be aware of what card i'm
 * looking at, and able to take immediate actions", and "the voice model IS
 * the first mate". Each test runs the real call service and Grok Voice
 * adapter against a stand-in for xAI's realtime address, so it shows what
 * the app sends and does, never what a real voice model says.
 */

const MERGE_CARD = cardSchema.parse({
  id: "card-merge-footer",
  title: "Merge the footer fix?",
  body: "<p>The footer no longer overlaps the last card on small windows.</p>",
  author: "crewmate",
  meta: "Fix the footer overlap",
  priority: 1,
  status: "ready",
  createdAt: 1000,
  actions: [
    { id: "merge", label: "Merge", default: true },
    { id: "wait", label: "Not now" },
  ],
});

const RELEASE_NOTE = cardSchema.parse({
  id: "card-release-note",
  title: "Release 0.29 is out",
  body: "<p>The phone apps caught up to 0.29.</p>",
  author: "firstmate",
  meta: "Infinitary",
  priority: 1,
  status: "ready",
  createdAt: 2000,
  actions: [],
});

const CARDS = new Map<string, Card>([MERGE_CARD, RELEASE_NOTE].map((card) => [card.id, card]));

/** Gemini is not under test here: no key is kept. */
const NO_GEMINI_KEY: LiveVoiceKeys = {
  has: () => false,
  available: () => true,
  set: async () => {},
  remove: async () => {},
  models: async () => ({ ok: false, why: "no-key" }),
  token: async () => ({ ok: false, why: "no-key" }),
};

type Converse = Parameters<CallFirstMate["converse"]>[0];

let standIn: GrokVoiceStandIn;
let settings: SettingsStore;
let models: LiveVoiceModels;
let usage: { taskId: string; accountId?: string; model: { provider: string; id: string } }[];
let listeners: ((event: FmEvent) => void)[];
let asked: Converse[];
let calls: Calls;
let heard: CallLive[];
let gone: (() => void) | undefined;

const broadcast = (event: FmEvent) => {
  for (const listener of listeners) listener(event);
};

/** Waits for the stand-in or the listener to see something, without a fixed sleep. */
async function until<T>(read: () => T | undefined, what: string): Promise<T> {
  for (let tries = 0; tries < 400; tries += 1) {
    const value = read();
    if (value !== undefined && value !== false) return value;
    await new Promise((resolve) => setImmediate(resolve));
    await new Promise((resolve) => setTimeout(resolve, 5));
  }
  throw new Error(`never saw ${what}`);
}

const listener = {
  hear: (live: CallLive) => heard.push(live),
  onGone: (go: () => void) => {
    gone = go;
  },
};

beforeEach(async () => {
  standIn = new GrokVoiceStandIn();
  const url = await standIn.start();
  settings = new SettingsStore(openInMemoryDatabase());
  usage = [];
  listeners = [];
  asked = [];
  heard = [];
  gone = undefined;
  models = new LiveVoiceModels({
    settings,
    keys: NO_GEMINI_KEY,
    grokAccounts: () => [{ id: "grok-personal", enabled: true, kind: "subscription_oauth" }],
    bindGrok: async () => ({
      isUsingOAuth: () => true,
      getAuth: async () => ({ auth: { apiKey: "grok-sign-in-token" } }),
    }),
    grokUrl: url,
    geminiUrl: "http://127.0.0.1:9",
    recordUsage: (input) => usage.push(input),
    testCallMs: 2_000,
  });
  let asks = 0;
  calls = new Calls({
    voices: models,
    firstMate: {
      converse: async (turn) => {
        asked.push(turn);
        turn.onAsk(`ask-${++asks}`);
      },
    },
    card: (id) => CARDS.get(id),
    onEvent: (hear) => {
      listeners.push(hear);
      return () => {
        listeners = listeners.filter((entry) => entry !== hear);
      };
    },
    recordUsage: (input) => usage.push(input),
  });
});

afterEach(async () => {
  await standIn.stop();
});

const pickGrok = () =>
  settings.setLiveVoice({
    version: 1,
    pick: { source: "xai", model: GROK_VOICE_MODEL },
    approvals: { xai: LIVE_VOICE_APPROVAL_VERSION },
  });

async function startCall(cardId?: string): Promise<string> {
  pickGrok();
  const started = await calls.start(cardId ? { cardId } : {}, listener);
  if (!started.started) throw new Error(`call did not start: ${started.reason}`);
  return started.callId;
}

describe("a call", () => {
  it("opens on the picked Grok voice with the person's own Grok sign-in and the card in front", async () => {
    const callId = await startCall(MERGE_CARD.id);

    expect(heard.filter((live) => live.kind === "state").map((live) => live.state)).toEqual([
      "connecting",
      "live",
    ]);
    expect(standIn.urls[0]).toBe(`/v1/realtime?model=${GROK_VOICE_MODEL}`);
    expect(standIn.headers[0]?.authorization).toBe("Bearer grok-sign-in-token");
    const instructions = await until(
      () =>
        standIn.instructions()?.includes("Merge the footer fix?")
          ? standIn.instructions()
          : undefined,
      "the card in the session's instructions",
    );
    expect(instructions).toContain("Choices: Merge, Not now.");
    expect(calls.live).toBe(true);
    calls.end(callId);
  });

  it("follows the card in front as the captain moves between cards", async () => {
    const callId = await startCall(MERGE_CARD.id);
    calls.card(callId, RELEASE_NOTE.id);
    await until(
      () => standIn.instructions()?.includes("Release 0.29 is out"),
      "the new card in the instructions",
    );
    expect(standIn.instructions()).toContain("No choices; it is a note.");
    expect(standIn.instructions()).not.toContain("Merge the footer fix?");

    calls.card(callId, undefined);
    await until(
      () => standIn.instructions()?.includes("No card is in front of the captain right now."),
      "no card in the instructions",
    );
    calls.end(callId);
  });

  it("sends a spoken request to the first mate marked spoken, with the card in front, and speaks its reply", async () => {
    const callId = await startCall(MERGE_CARD.id);
    const toolCall = standIn.askForWork("Merge it");

    const turn = await until(() => asked[0], "the request reaching the first mate");
    expect(turn).toMatchObject({ text: "Merge it", visibleCardId: MERGE_CARD.id, spoken: true });
    await until(
      () => heard.find((live) => live.kind === "working" && live.open === 1),
      "one request working",
    );

    broadcast({ type: "user_turn", text: "Merge it", spoken: true, askId: "ask-1" });
    broadcast({ type: "firstmate_reply", text: "Merged the footer fix.", askId: "ask-1" });

    const output = await until(
      () =>
        standIn.received.find(
          (message) =>
            message.type === "conversation.item.create" &&
            (message.item as { type: string }).type === "function_call_output",
        ),
      "the reply sent to the voice",
    );
    expect(output.item).toEqual({
      type: "function_call_output",
      call_id: toolCall,
      output: "Merged the footer fix.",
    });
    await until(
      () => standIn.received.at(-1)?.type === "response.create",
      "the voice asked to speak the reply",
    );
    await until(
      () => heard.find((live) => live.kind === "words" && live.who === "first-mate"),
      "the spoken reply's words",
    );
    expect(heard.filter((live) => live.kind === "working").at(-1)).toMatchObject({ open: 0 });
    calls.end(callId);
  });

  it("answers a request at once when nothing reached the first mate", async () => {
    calls = new Calls({
      voices: models,
      firstMate: { converse: async () => {} },
      card: (id) => CARDS.get(id),
      onEvent: () => () => {},
      recordUsage: () => {},
    });
    const callId = await startCall();
    const toolCall = standIn.askForWork("Start the release");

    const output = await until(
      () =>
        standIn.received.find(
          (message) =>
            message.type === "conversation.item.create" &&
            (message.item as { call_id?: string }).call_id === toolCall,
        ),
      "a result for the unsent request",
    );
    expect((output.item as { output: string }).output).toBe(WORK_FAILED_RESULT);
    calls.end(callId);
  });

  it("answers only its own request when its message fails to send, leaving earlier ones open", async () => {
    let sends = 0;
    calls = new Calls({
      voices: models,
      firstMate: {
        converse: (turn) => {
          turn.onAsk(`ask-${++sends}`);
          // The first message stays with the first mate; the second fails to send.
          return sends === 1 ? new Promise(() => {}) : Promise.reject(new Error("send failed"));
        },
      },
      card: (id) => CARDS.get(id),
      onEvent: () => () => {},
      recordUsage: () => {},
    });
    const callId = await startCall();
    const first = standIn.askForWork("Show me the board");
    await until(() => sends === 1 || undefined, "the first request reached the first mate");
    const second = standIn.askForWork("Start the release");
    const resultFor = (id: string) =>
      standIn.received.find(
        (message) =>
          message.type === "conversation.item.create" &&
          (message.item as { call_id?: string }).call_id === id,
      );

    const output = await until(() => resultFor(second), "a result for the failed request");
    expect((output.item as { output: string }).output).toBe(WORK_FAILED_RESULT);
    expect(resultFor(first)).toBeUndefined();
    calls.end(callId);
  });

  it("carries the captain's speech to the voice and the voice's speech to the window", async () => {
    const callId = await startCall();
    const pcm = Buffer.from([1, 0, 2, 0, 3, 0]).toString("base64");
    calls.audio(callId, pcm);
    const append = await until(
      () => standIn.received.find((message) => message.type === "input_audio_buffer.append"),
      "the captain's audio",
    );
    expect(append.audio).toBe(pcm);

    standIn.say("Two cards wait for you.");
    await until(() => heard.find((live) => live.kind === "audio"), "the voice's audio");
    expect(heard.find((live) => live.kind === "words")).toMatchObject({
      who: "first-mate",
      text: "Two cards wait for you.",
    });

    standIn.talkOver();
    await until(
      () => heard.find((live) => live.kind === "cut"),
      "a cut when the captain talks over it",
    );
    calls.end(callId);
  });

  it("counts the call's tokens under the call's usage purpose on the Grok account", async () => {
    const callId = await startCall();
    standIn.askForWork("What's on my plate?");
    await until(() => usage[0], "usage");
    expect(usage[0]).toEqual({
      taskId: LIVE_VOICE_CALL_PURPOSE,
      accountId: "grok-personal",
      model: { provider: LIVE_VOICE_GROK_PROVIDER, id: GROK_VOICE_MODEL },
      usage: { input: 120, output: 8 },
    });
    calls.end(callId);
  });

  it("ends when the captain hangs up, the window goes or xAI closes it", async () => {
    let callId = await startCall();
    calls.end(callId);
    expect(heard.at(-1)).toMatchObject({ kind: "state", state: "ended", ended: "hung-up" });
    expect(calls.live).toBe(false);

    heard = [];
    callId = await startCall();
    gone?.();
    expect(heard.at(-1)).toMatchObject({ kind: "state", callId, ended: "listener-gone" });

    heard = [];
    callId = await startCall();
    standIn.hangUp();
    await until(
      () => heard.find((live) => live.kind === "state" && live.state === "ended"),
      "the call ending",
    );
    expect(heard.at(-1)).toMatchObject({ ended: "provider-closed" });
  });

  it("refuses a second call while one is on, and a call with no live voice model picked", async () => {
    expect(await calls.start({}, listener)).toEqual({ started: false, reason: "no-model" });
    const callId = await startCall();
    expect(await calls.start({}, listener)).toEqual({ started: false, reason: "busy" });
    calls.end(callId);
  });

  it("opens no session on a picked model whose source was never approved", async () => {
    settings.setLiveVoice({
      version: 1,
      pick: { source: "xai", model: GROK_VOICE_MODEL },
      approvals: {},
    });
    expect(await calls.start({}, listener)).toEqual({ started: false, reason: "unavailable" });
    expect(standIn.urls).toEqual([]);
  });
});

describe("picking a live voice model", () => {
  it("keeps Grok Voice once its test call spoke and called work, counting its tokens as a check", async () => {
    const view = await models.set({
      pick: { source: "xai", model: GROK_VOICE_MODEL },
      approve: LIVE_VOICE_APPROVAL_VERSION,
    });
    expect(view.check).toEqual({ outcome: "passed" });
    expect(view.state).toBe("ready");
    expect(settings.getLiveVoice().pick).toEqual({ source: "xai", model: GROK_VOICE_MODEL });
    expect(usage.every((entry) => entry.taskId === LIVE_VOICE_CHECK_PURPOSE)).toBe(true);
    expect(usage.length).toBeGreaterThan(0);
  });

  it("keeps no pick when xAI refuses the sign-in, and says so", async () => {
    standIn.refuseWith = 401;
    const view = await models.set({
      pick: { source: "xai", model: GROK_VOICE_MODEL },
      approve: LIVE_VOICE_APPROVAL_VERSION,
    });
    expect(view.check).toEqual({ outcome: "unreachable", reason: "sign-in" });
    expect(settings.getLiveVoice().pick).toBeNull();
  });

  it("marks nothing about the model when xAI closes the connection during setup", async () => {
    standIn.closeAtSetup = 1011;
    const view = await models.set({
      pick: { source: "xai", model: GROK_VOICE_MODEL },
      approve: LIVE_VOICE_APPROVAL_VERSION,
    });
    expect(view.check).toEqual({ outcome: "unreachable", reason: "network" });
    expect(settings.getLiveVoice().pick).toBeNull();
    expect(settings.getLiveVoiceRefusals()).toEqual([]);
  });

  it("keeps the earlier pick and marks the model refused when its test call speaks but never calls work", async () => {
    const earlier = { source: "gemini" as const, model: "gemini-live-earlier" };
    settings.setLiveVoice({
      version: 1,
      pick: earlier,
      approvals: { gemini: LIVE_VOICE_APPROVAL_VERSION },
    });
    standIn.speaksWithoutWork = true;
    const view = await models.set({
      pick: { source: "xai", model: GROK_VOICE_MODEL },
      approve: LIVE_VOICE_APPROVAL_VERSION,
    });
    expect(view.check).toEqual({ outcome: "refused" });
    expect(settings.getLiveVoice().pick).toEqual(earlier);
    expect(settings.getLiveVoiceRefusals()).toEqual([`xai/${GROK_VOICE_MODEL}`]);
  });

  it("opens no session for a new pick sent without its approval", async () => {
    await expect(models.set({ pick: { source: "xai", model: GROK_VOICE_MODEL } })).rejects.toThrow(
      "approve this model first",
    );
    expect(standIn.urls).toEqual([]);
    expect(settings.getLiveVoice().pick).toBeNull();
  });
});
