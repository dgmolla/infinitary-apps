import { randomUUID } from "node:crypto";
import type { Card } from "@shared/cards";
import { cardWords } from "@shared/cardWords";
import type { FmEvent } from "@shared/events";
import type { CallEnd, CallLive, CallStarted } from "@shared/liveVoice";
import { CALL_SETUP, cardNoteText } from "../prompts/liveVoiceCall";
import { CallBridge, type WorkResult } from "./callBridge";
import { type LiveVoiceModels, NoVoice, type OpenedVoice } from "./liveVoiceModels";
import type { VoiceEvents } from "./voiceSession";

/**
 * A call with the first mate (docs/live-voice.md): the live voice model the
 * person picked talks and listens, knows the card in front, and sends
 * anything the app or the crew must do to the first mate's own turn as a
 * message marked spoken, whose reply it speaks as its own. One call at a
 * time; it belongs to the window that started it, and ends when that window
 * goes. Its audio is only ever in memory.
 */

/** The usage purpose a call's voice tokens land under (docs/usage.md). */
export const LIVE_VOICE_CALL_PURPOSE = "live-voice-call";

/** How long a work request waits for the first mate before the voice says it goes on a card. */
export const WORK_WAIT_MS = 3 * 60_000;

/** The longest card text the voice is given: the title, the words and the choices. */
const CARD_NOTE_CHARS = 1_200;

/** Who started a call: its pushes go to that one window alone. */
export type CallListener = {
  hear(live: CallLive): void;
  onGone(listener: () => void): void;
};

/** What a call asks of the first mate. */
export type CallFirstMate = {
  /** One spoken request as a captain message; `onAsk` names its message as it opens. */
  converse(turn: {
    text: string;
    visibleCardId?: string;
    spoken: true;
    onAsk: (askId: string) => void;
  }): Promise<void>;
};

export type CallsOptions = {
  voices: Pick<LiveVoiceModels, "open">;
  firstMate: CallFirstMate;
  card(cardId: string): Card | undefined;
  /** Every event the first mate broadcasts; answers the unsubscribe. */
  onEvent(listener: (event: FmEvent) => void): () => void;
  recordUsage(input: {
    taskId: string;
    accountId?: string;
    model: { provider: string; id: string };
    usage: { input?: number; output?: number };
  }): void;
  workWaitMs?: number;
};

type Call = {
  id: string;
  listener: CallListener;
  opened?: OpenedVoice;
  cardId?: string;
  bridge: CallBridge;
  timers: Map<string, NodeJS.Timeout>;
  ended: boolean;
  unsubscribe: () => void;
};

/** The card in front as the voice reads it: its title, words and choices. */
export function cardNote(card: Card): string {
  const words = cardWords(card.body).replace(/\s+/g, " ").trim();
  const choices = card.actions.map((action) => action.label).filter(Boolean);
  const note = cardNoteText({ title: card.title, words, choices });
  return note.length <= CARD_NOTE_CHARS ? note : `${note.slice(0, CARD_NOTE_CHARS - 1).trimEnd()}…`;
}

export class Calls {
  private call: Call | undefined;

  constructor(private readonly options: CallsOptions) {}

  /** Whether a call is on; the window's microphone permission reads it. */
  get live(): boolean {
    return this.call !== undefined && !this.call.ended;
  }

  async start(input: { cardId?: string }, listener: CallListener): Promise<CallStarted> {
    if (this.call && !this.call.ended) return { started: false, reason: "busy" };
    const call: Call = {
      id: randomUUID(),
      listener,
      ...(input.cardId ? { cardId: input.cardId } : {}),
      bridge: new CallBridge(),
      timers: new Map(),
      ended: false,
      unsubscribe: () => {},
    };
    this.call = call;
    listener.onGone(() => this.end(call.id, "listener-gone"));
    listener.hear({ kind: "state", callId: call.id, state: "connecting" });
    call.unsubscribe = this.options.onEvent((event) => this.heard(call, event));
    try {
      call.opened = await this.options.voices.open(CALL_SETUP, this.events(call));
    } catch (error) {
      const reason: CallEnd =
        error instanceof NoVoice
          ? error.why === "no-model"
            ? "no-model"
            : "unavailable"
          : "failed";
      this.finish(call, reason);
      return { started: false, reason };
    }
    if (call.ended) {
      call.opened.session.close();
      return { started: false, reason: "hung-up" };
    }
    call.opened.session.setCard(this.note(call.cardId));
    listener.hear({ kind: "state", callId: call.id, state: "live" });
    return { started: true, callId: call.id };
  }

  /** A piece of the captain's speech, 16 kHz 16-bit mono as base64. */
  audio(callId: string, pcm: string): void {
    const call = this.current(callId);
    call?.opened?.session.sendAudio(Buffer.from(pcm, "base64"));
  }

  /** The card in front changed, or none is. */
  card(callId: string, cardId: string | undefined): void {
    const call = this.current(callId);
    if (!call || call.cardId === cardId) return;
    if (cardId) call.cardId = cardId;
    else delete call.cardId;
    call.opened?.session.setCard(this.note(cardId));
  }

  end(callId: string, reason: CallEnd = "hung-up"): void {
    const call = this.current(callId);
    if (call) this.finish(call, reason);
  }

  private current(callId: string): Call | undefined {
    const call = this.call;
    return call && !call.ended && call.id === callId ? call : undefined;
  }

  private finish(call: Call, reason: CallEnd): void {
    if (call.ended) return;
    call.ended = true;
    call.unsubscribe();
    for (const timer of call.timers.values()) clearTimeout(timer);
    call.timers.clear();
    call.opened?.session.close();
    call.listener.hear({ kind: "state", callId: call.id, state: "ended", ended: reason });
  }

  private note(cardId: string | undefined): string | undefined {
    if (!cardId) return undefined;
    const card = this.options.card(cardId);
    return card ? cardNote(card) : undefined;
  }

  private events(call: Call): VoiceEvents {
    return {
      audio: (pcm) => {
        if (!call.ended)
          call.listener.hear({ kind: "audio", callId: call.id, pcm: pcm.toString("base64") });
      },
      cut: () => {
        if (!call.ended) call.listener.hear({ kind: "cut", callId: call.id });
      },
      heard: (text) => {
        if (!call.ended)
          call.listener.hear({ kind: "words", callId: call.id, who: "captain", text });
      },
      said: (text) => {
        if (!call.ended)
          call.listener.hear({ kind: "words", callId: call.id, who: "first-mate", text });
      },
      work: (request) => this.work(call, request),
      usage: (usage) => {
        if (!call.opened) return;
        this.options.recordUsage({
          taskId: LIVE_VOICE_CALL_PURPOSE,
          ...(call.opened.accountId ? { accountId: call.opened.accountId } : {}),
          model: call.opened.model,
          usage,
        });
      },
      closed: (how) => this.finish(call, how === "failed" ? "failed" : "provider-closed"),
    };
  }

  /** The voice asked for work: one message to the first mate, marked spoken, with the card in front. */
  private work(call: Call, request: { id: string; request: string }): void {
    if (call.ended || call.bridge.has(request.id)) return;
    const text = request.request.trim();
    let askId: string | undefined;
    if (text) {
      void this.options.firstMate
        .converse({
          text,
          ...(call.cardId ? { visibleCardId: call.cardId } : {}),
          spoken: true,
          onAsk: (id) => {
            askId = id;
          },
        })
        .catch(() => this.send(call, call.bridge.failed()));
    }
    call.bridge.requested(request.id, askId);
    if (!askId) {
      // Nothing reached the first mate, so nothing will answer it.
      this.send(call, call.bridge.unsent(request.id));
      return;
    }
    call.timers.set(
      request.id,
      setTimeout(
        () => this.send(call, call.bridge.slow(request.id)),
        this.options.workWaitMs ?? WORK_WAIT_MS,
      ),
    );
    this.working(call);
  }

  private heard(call: Call, event: FmEvent): void {
    if (call.ended) return;
    if (event.type === "user_turn" && event.askId) call.bridge.opened(event.askId);
    else if (event.type === "firstmate_reply" && event.askId && !event.withdrawn)
      this.send(call, call.bridge.replied(event.askId, event.words ?? event.text));
    else if (event.type === "turn_failed" && event.taskId === "firstmate")
      this.send(call, call.bridge.failed());
  }

  private send(call: Call, results: WorkResult[]): void {
    if (call.ended || results.length === 0) return;
    for (const result of results) {
      clearTimeout(call.timers.get(result.id));
      call.timers.delete(result.id);
      call.opened?.session.sendResult(result.id, result.result, result.speak);
    }
    this.working(call);
  }

  private working(call: Call): void {
    call.listener.hear({ kind: "working", callId: call.id, open: call.bridge.open });
  }
}
