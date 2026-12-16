import type { AddressInfo } from "node:net";
import { type WebSocket, WebSocketServer } from "ws";

/**
 * A stand-in for Grok Voice's realtime address (docs/live-voice.md,
 * "Stand-ins"), for tests and journeys: it accepts the session, answers typed
 * words by speaking and calling the work tool with them, and speaks each work
 * result it is asked to reply to. It plays no model: every answer is fixed,
 * so it proves the app's side of the protocol, never a real voice's
 * instruction-following.
 */

/** The stand-in's fixed speech: a short tone, as 24 kHz 16-bit PCM. */
const SPEECH = Buffer.alloc(4_800, 1).toString("base64");

export type StandInMessage = Record<string, unknown> & { type: string };

export class GrokVoiceStandIn {
  readonly received: StandInMessage[] = [];
  readonly headers: Record<string, string | string[] | undefined>[] = [];
  readonly urls: string[] = [];
  private server: WebSocketServer | undefined;
  private socket: WebSocket | undefined;
  private calls = 0;
  /** Sessions the app closed or lost. */
  closes = 0;
  /** Refuse the next session with this HTTP status, as xAI does a bad sign-in. */
  refuseWith: number | undefined;
  /** Closes each session at its setup with this code instead of accepting it, as xAI does at a quota limit. */
  closeAtSetup: number | undefined;
  /** Answers typed words by speaking alone, never calling work, as a voice model without tool calls does. */
  speaksWithoutWork = false;

  async start(): Promise<string> {
    const server = new WebSocketServer({
      port: 0,
      host: "127.0.0.1",
      verifyClient: (_info, done) => {
        if (this.refuseWith) done(false, this.refuseWith);
        else done(true);
      },
    });
    this.server = server;
    await new Promise<void>((resolve) => server.once("listening", () => resolve()));
    server.on("connection", (socket, request) => {
      this.socket = socket;
      this.headers.push(request.headers);
      this.urls.push(request.url ?? "");
      socket.on("message", (data) => this.heard(socket, data.toString()));
      socket.on("close", () => {
        this.closes += 1;
      });
    });
    return `ws://127.0.0.1:${(server.address() as AddressInfo).port}/v1/realtime`;
  }

  /** The newest session's instructions, as its last `session.update` set them. */
  instructions(): string | undefined {
    const update = this.received.filter((message) => message.type === "session.update").at(-1);
    return (update?.session as { instructions?: string } | undefined)?.instructions;
  }

  /** The captain asked for something aloud: the voice calls work with these words. */
  askForWork(request: string): string {
    const callId = `call-${++this.calls}`;
    this.speak([
      { type: "response.created" },
      {
        type: "response.function_call_arguments.done",
        call_id: callId,
        arguments: JSON.stringify({ request }),
      },
      { type: "response.done", response: { usage: { input_tokens: 120, output_tokens: 8 } } },
    ]);
    return callId;
  }

  /** The voice speaks these words, as audio with its transcript. */
  say(words: string): void {
    this.speak([
      { type: "response.created" },
      { type: "response.output_audio.delta", delta: SPEECH },
      { type: "response.output_audio_transcript.delta", delta: words },
      { type: "response.done", response: { usage: { input_tokens: 30, output_tokens: 10 } } },
    ]);
  }

  /** The captain started talking over the voice. */
  talkOver(): void {
    this.speak([{ type: "input_audio_buffer.speech_started" }]);
  }

  /** Closes the session from the provider's side. */
  hangUp(): void {
    this.socket?.close(1000, "done");
  }

  async stop(): Promise<void> {
    for (const client of this.server?.clients ?? []) client.terminate();
    await new Promise<void>((resolve) =>
      this.server ? this.server.close(() => resolve()) : resolve(),
    );
  }

  private speak(messages: StandInMessage[]): void {
    for (const message of messages) this.socket?.send(JSON.stringify(message));
  }

  private heard(socket: WebSocket, text: string): void {
    const message = JSON.parse(text) as StandInMessage;
    this.received.push(message);
    if (message.type === "session.update") {
      if (this.closeAtSetup) {
        socket.close(this.closeAtSetup);
        return;
      }
      socket.send(JSON.stringify({ type: "session.updated" }));
      return;
    }
    if (message.type !== "response.create") return;
    const items = this.received.filter((item) => item.type === "conversation.item.create");
    const last = items.at(-1)?.item as
      | { type: string; content?: { text?: string }[]; output?: string }
      | undefined;
    if (last?.type === "message") {
      if (!this.speaksWithoutWork) this.askForWork(last.content?.[0]?.text ?? "");
      this.speak([
        { type: "response.created" },
        { type: "response.output_audio.delta", delta: SPEECH },
        { type: "response.done", response: { usage: { input_tokens: 40, output_tokens: 12 } } },
      ]);
      return;
    }
    this.speak([
      { type: "response.created" },
      { type: "response.output_audio.delta", delta: SPEECH },
      { type: "response.output_audio_transcript.delta", delta: last?.output ?? "" },
      { type: "response.done", response: { usage: { input_tokens: 60, output_tokens: 20 } } },
    ]);
  }
}
