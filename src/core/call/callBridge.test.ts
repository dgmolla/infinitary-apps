import { describe, expect, it } from "vitest";
import { coversEarlier, WORK_FAILED_RESULT, WORK_SLOW_RESULT } from "../prompts/liveVoiceCall";
import { CallBridge, type WorkResult } from "./callBridge";

/**
 * The call's bridge rule (docs/live-voice.md, "The bridge"; the approved
 * plan: "first mate answers every request since its last reply"): every work
 * request the voice sends gets exactly one result; a reply beside a message
 * answers every still-open request whose message opened no later, and none
 * opened after it; each batch of results speaks exactly one, its newest.
 *
 * A bounded check: every sequence of up to 5 events over two spoken
 * requests, one typed message, replies beside each message, a failed turn,
 * a slow request and one that never reached the first mate, run on the real bridge.
 */

type Event =
  | { kind: "request"; n: number }
  | { kind: "typed" }
  | { kind: "reply"; ask: string }
  | { kind: "failed" }
  | { kind: "slow"; n: number }
  | { kind: "unsent"; n: number };

const REQUESTS = 2;
const BOUND = 5;
const ALPHABET: Event[] = [
  ...Array.from({ length: REQUESTS }, (_, n) => ({ kind: "request" as const, n })),
  { kind: "typed" },
  ...Array.from({ length: REQUESTS }, (_, n) => ({ kind: "reply" as const, ask: `a${n}` })),
  { kind: "reply", ask: "typed" },
  { kind: "failed" },
  ...Array.from({ length: REQUESTS }, (_, n) => ({ kind: "slow" as const, n })),
  ...Array.from({ length: REQUESTS }, (_, n) => ({ kind: "unsent" as const, n })),
];

/** Runs one sequence on the real bridge and checks the rule after every step. */
function run(events: Event[]): void {
  const bridge = new CallBridge();
  /** When each message opened, by event index, as the test saw it. */
  const openedAt = new Map<string, number>();
  /** The message each request opened. */
  const askOf = new Map<string, string>();
  const answered = new Set<string>();
  const made: string[] = [];
  const take = (batch: WorkResult[], text: string, context: string) => {
    if (batch.length === 0) return;
    expect(
      batch.filter((result) => result.speak),
      context,
    ).toHaveLength(1);
    expect(batch.at(-1)?.speak, context).toBe(true);
    for (const [index, result] of batch.entries()) {
      expect(answered.has(result.id), `${context}: ${result.id} answered twice`).toBe(false);
      expect(made, context).toContain(result.id);
      answered.add(result.id);
      expect(result.result, context).toBe(index === batch.length - 1 ? text : coversEarlier(text));
    }
  };
  events.forEach((event, step) => {
    const context = JSON.stringify(events.slice(0, step + 1));
    if (event.kind === "request") {
      const id = `r${event.n}`;
      if (made.includes(id)) return;
      const ask = `a${event.n}`;
      openedAt.set(ask, step);
      askOf.set(id, ask);
      made.push(id);
      bridge.requested(id, ask);
    } else if (event.kind === "typed") {
      if (openedAt.has("typed")) return;
      openedAt.set("typed", step);
      bridge.opened("typed");
    } else if (event.kind === "reply") {
      const at = openedAt.get(event.ask);
      const batch = bridge.replied(event.ask, "done");
      const ids = new Set(batch.map((result) => result.id));
      for (const id of made) {
        const ask = askOf.get(id) as string;
        const before = at !== undefined && (openedAt.get(ask) as number) <= at;
        // Every still-open request opened no later is answered, and none opened after.
        expect(ids.has(id), `${context}: ${id}`).toBe(before && !answered.has(id));
      }
      take(batch, "done", context);
    } else if (event.kind === "failed") {
      const batch = bridge.failed();
      expect(batch.map((result) => result.id).sort(), context).toEqual(
        made.filter((id) => !answered.has(id)).sort(),
      );
      take(batch, WORK_FAILED_RESULT, context);
    } else {
      const id = `r${event.n}`;
      const batch = event.kind === "slow" ? bridge.slow(id) : bridge.unsent(id);
      expect(
        batch.map((result) => result.id),
        context,
      ).toEqual(made.includes(id) && !answered.has(id) ? [id] : []);
      if (batch[0])
        take(batch, event.kind === "slow" ? WORK_SLOW_RESULT : WORK_FAILED_RESULT, context);
    }
    expect(bridge.open, context).toBe(made.length - answered.size);
  });
  // Whatever is still open at the end gets its one result, so every request gets exactly one.
  take(bridge.failed(), WORK_FAILED_RESULT, JSON.stringify(events));
  expect([...answered].sort()).toEqual([...made].sort());
}

describe("CallBridge", () => {
  it(`answers every request exactly once, never with a later message's reply, over every sequence of up to ${BOUND} events`, () => {
    let sequences = 0;
    const walk = (prefix: Event[]) => {
      run(prefix);
      sequences++;
      if (prefix.length === BOUND) return;
      for (const event of ALPHABET) walk([...prefix, event]);
    };
    walk([]);
    expect(sequences).toBeGreaterThan(ALPHABET.length ** (BOUND - 1));
  });
});
