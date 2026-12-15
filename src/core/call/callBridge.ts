import { coversEarlier, WORK_FAILED_RESULT, WORK_SLOW_RESULT } from "../prompts/liveVoiceCall";

/**
 * Which first mate reply answers which work request on a call
 * (docs/live-voice.md, "The bridge"). The voice asks for work; each request
 * goes to the first mate as a message of its own; the first mate's turn may
 * read several messages and write one reply, which stands beside the newest
 * message it read. So a reply answers that message's request and every older
 * one still open, never a newer one, and every request gets exactly one
 * result: only the newest is spoken, the rest go in silently, so the voice
 * says it once and never starts an earlier request again.
 */

export type WorkResult = { id: string; result: string; speak: boolean };

type Request = { id: string; askId?: string; order: number; open: boolean };

export class CallBridge {
  private readonly requests: Request[] = [];
  /** Every message the captain sent, on the call or typed, in the order they opened. */
  private readonly asks = new Map<string, number>();
  private nextOrder = 0;

  /** A message opened, from this call or the window. */
  opened(askId: string): void {
    if (!this.asks.has(askId)) this.asks.set(askId, this.nextOrder++);
  }

  /** The voice asked for work; its message opens as `askId`. A repeated id is the same request. */
  requested(id: string, askId: string | undefined): void {
    if (this.requests.some((request) => request.id === id)) return;
    if (askId) this.opened(askId);
    this.requests.push({
      id,
      ...(askId ? { askId } : {}),
      order: askId ? (this.asks.get(askId) ?? this.nextOrder++) : this.nextOrder++,
      open: true,
    });
  }

  /** Requests still waiting for a result. */
  get open(): number {
    return this.requests.filter((request) => request.open).length;
  }

  /** Whether a request with this id was already made. */
  has(id: string): boolean {
    return this.requests.some((request) => request.id === id);
  }

  /**
   * A first mate reply beside message `askId`: it answers every open request
   * whose message opened no later. A reply beside a message the bridge never
   * saw opening answers nothing.
   */
  replied(askId: string, text: string): WorkResult[] {
    const order = this.asks.get(askId);
    if (order === undefined) return [];
    return this.answer(
      this.requests.filter((request) => request.open && request.order <= order),
      text,
    );
  }

  /** The first mate's turn failed: every open request hears so. */
  failed(): WorkResult[] {
    return this.answer(
      this.requests.filter((request) => request.open),
      WORK_FAILED_RESULT,
    );
  }

  /** One request waited too long: it hears that the answer will come in the conversation. */
  slow(id: string): WorkResult[] {
    return this.alone(id, WORK_SLOW_RESULT);
  }

  /** One request never reached the first mate, or its message failed to send: it alone hears that it failed. */
  unsent(id: string): WorkResult[] {
    return this.alone(id, WORK_FAILED_RESULT);
  }

  private alone(id: string, text: string): WorkResult[] {
    return this.answer(
      this.requests.filter((request) => request.open && request.id === id),
      text,
    );
  }

  private answer(requests: Request[], text: string): WorkResult[] {
    for (const request of requests) request.open = false;
    return requests.map((request, index) => {
      const newest = index === requests.length - 1;
      return { id: request.id, result: newest ? text : coversEarlier(text), speak: newest };
    });
  }
}
