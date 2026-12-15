import * as m from "@shared/i18n/messages.generated";
import type { CallEnd, CallLive, CallState } from "@shared/liveVoice";
import { create } from "zustand";
import { isHeldEntry, shownEntry } from "../app/stack";
import { useShellStore } from "../app/store";
import { CallCapture, CallPlayback } from "./callAudio";

/**
 * The window's side of a call with the first mate (docs/live-voice.md): it
 * starts and ends the call, sends the microphone, plays the voice, and
 * names the card in front whenever it changes. It draws nothing; the call's
 * own look reads `useCallStore`, the one place the window keeps a call.
 */

/**
 * One line of what was said on the call, for a caption. The voice's words
 * arrive in pieces as it speaks, so a piece joins the voice's line before it
 * until the captain says something.
 */
export type CallLine = { who: "captain" | "first-mate"; text: string };

export type CallView = {
  callId: string | null;
  state: CallState | "idle";
  /** Why the last call ended or could not start, as the core said it; null before the first call. */
  ended: CallEnd | null;
  /** Why the last call ended or could not start, in the person's words; null after a hang-up. */
  problem: string | null;
  lines: CallLine[];
  /** Requests the voice sent to the first mate that have no answer yet. */
  working: number;
};

/** The most caption lines a call keeps in memory. */
const LINES_KEPT = 40;

export const useCallStore = create<CallView>(() => ({
  callId: null,
  state: "idle",
  ended: null,
  problem: null,
  lines: [],
  working: 0,
}));

/** What a call's end says to the person; nothing for their own hang-up. */
export function callProblem(reason: CallEnd | undefined): string | null {
  switch (reason) {
    case undefined:
    case "hung-up":
    case "listener-gone":
      return null;
    case "no-model":
      return m.refuseNoLiveVoiceModel();
    case "unavailable":
      return m.refuseLiveVoiceUnavailable();
    case "busy":
      return m.refuseACallIsOn();
    default:
      return m.refuseCallFailed();
  }
}

let capture: CallCapture | null = null;
let playback: CallPlayback | null = null;
let unhear: (() => void) | null = null;
let unfollow: (() => void) | null = null;

/** The card in front, as the composer names it: none while a held entry or no card shows. */
function cardInFront(): string | undefined {
  const entry = shownEntry(useShellStore.getState());
  return entry && !isHeldEntry(entry) ? (entry.pastCardId ?? entry.id) : undefined;
}

function heard(live: CallLive): void {
  const { callId } = useCallStore.getState();
  if (!callId || live.callId !== callId) return;
  if (live.kind === "audio") playback?.play(live.pcm);
  else if (live.kind === "cut") playback?.cut();
  else if (live.kind === "working") useCallStore.setState({ working: live.open });
  else if (live.kind === "words")
    useCallStore.setState((now) => {
      const last = now.lines.at(-1);
      const lines =
        live.who === "first-mate" && last?.who === "first-mate"
          ? [...now.lines.slice(0, -1), { who: last.who, text: last.text + live.text }]
          : [...now.lines, { who: live.who, text: live.text }];
      return { lines: lines.slice(-LINES_KEPT) };
    });
  else if (live.state === "ended") stopHere(live.ended ?? "failed");
  else useCallStore.setState({ state: live.state });
}

function stopHere(ended: CallEnd, problem = callProblem(ended)): void {
  capture?.stop();
  playback?.stop();
  capture = null;
  playback = null;
  unhear?.();
  unfollow?.();
  unhear = null;
  unfollow = null;
  useCallStore.setState({ callId: null, state: "idle", ended, problem, working: 0 });
}

export async function startCall(): Promise<void> {
  if (useCallStore.getState().state !== "idle") return;
  const api = window.infinitary.voice;
  useCallStore.setState({ state: "connecting", ended: null, problem: null, lines: [], working: 0 });
  // Listen before starting: the call's first pushes can arrive before its answer.
  const early: CallLive[] = [];
  unhear = api.onCall((live) => {
    if (useCallStore.getState().callId) heard(live);
    else early.push(live);
  });
  const cardId = cardInFront();
  const started = await api
    .callStart(cardId ? { cardId } : {})
    .catch(() => ({ started: false as const, reason: "failed" as const }));
  if (!started.started) {
    stopHere(started.reason);
    return;
  }
  const callId = started.callId;
  // Hung up while it was connecting: the call that just started ends at once.
  if (useCallStore.getState().state === "idle") {
    void api.callEnd(callId).catch(() => {});
    return;
  }
  useCallStore.setState({ callId });
  playback = new CallPlayback();
  for (const live of early.splice(0)) heard(live);
  capture = new CallCapture();
  try {
    await capture.start((pcm) => {
      void api.callAudio(callId, pcm).catch(() => {});
    });
  } catch {
    void api.callEnd(callId).catch(() => {});
    stopHere("failed");
    return;
  }
  let lastCard = cardId;
  unfollow = useShellStore.subscribe(() => {
    const now = cardInFront();
    if (now === lastCard) return;
    lastCard = now;
    void api.callCard(callId, now ?? null).catch(() => {});
  });
}

export function endCall(): void {
  const { callId } = useCallStore.getState();
  if (callId) void window.infinitary.voice.callEnd(callId).catch(() => {});
  stopHere("hung-up");
}

/** The keyboard command: a call starts, or the one on ends. */
export function toggleCall(): void {
  if (useCallStore.getState().state === "idle") void startCall();
  else endCall();
}
