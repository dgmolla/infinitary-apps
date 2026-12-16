import { describe, expect, it } from "vitest";
import { drained, fakeClockEachTest, setup, tick } from "../../../tests/helpers/firstmateHarness";
import { scratchDir } from "../../../tests/helpers/scratchDirs";
import { prepareComposerTurn } from "../composerTurn";
import { initOverflowDir } from "../overflow";
import { SPOKEN_ON_A_CALL_NOTE } from "./wakes";

/**
 * Intent: the approved correction detector may use only new captain-written
 * input, not attached files or a replay of accepted work. These disposable
 * submissions use the real composer producer, agent and SQLite ask owner.
 * Classification quality and provider access are not simulated here.
 * INF-13678: a message spoken on a voice call keeps no captain text, so the
 * correction detector and a retry never read a transcript as typed input,
 * and its wake carries the spoken note, the only thing that keeps the
 * own-words actions on cards during a call (docs/orchestrator-contract.md
 * leaves own-words to the first mate's judgment).
 */
fakeClockEachTest();

describe("original composer input", () => {
  it("keeps the caption before file decoration while delivering the attachment to its author", async () => {
    const h = setup();
    initOverflowDir(scratchDir("composer-caption-overflow-"));
    const caption = "For the next four reviews here, show the wording before keeping it.";
    const attached = "An attached example is not a captain instruction.";
    const turn = prepareComposerTurn({
      text: caption,
      files: [{ name: "example.txt", text: attached }],
    });
    await h.agent.converse(turn);
    await drained(h.session, 1);
    const id = h.tasks.capture.latestAskId();
    expect(id).toBeDefined();
    expect(h.tasks.capture.captainAskText(id ?? "")).toBe(caption);
    expect(h.tasks.capture.getAsk(id ?? "")?.text).toBe(turn.text);
    expect(h.session.prompts.join("\n")).toContain(attached);
  });

  it("records a file-only submission as known empty text, not an inferred caption", async () => {
    const h = setup();
    initOverflowDir(scratchDir("composer-file-only-"));
    await h.agent.converse(
      prepareComposerTurn({
        files: [{ name: "example.txt", text: "Attached reference material." }],
      }),
    );
    await drained(h.session, 1);
    const id = h.tasks.capture.latestAskId();
    expect(id).toBeDefined();
    expect(h.tasks.capture.captainAskText(id ?? "")).toBe("");
  });

  it("does not admit a retry as a second new correction", async () => {
    const h = setup();
    const turn = prepareComposerTurn("Keep verification summaries brief for later work here.");
    await h.agent.converse(turn);
    await drained(h.session, 1);
    const original = h.tasks.capture.latestAskId();
    expect(h.tasks.capture.captainAskText(original ?? "")).toBe(turn.captainText);
    h.supervisor.hostOps.runHostOp({ kind: "host", op: "retry-firstmate" });
    await tick();
    const retry = h.tasks.capture.latestAskId();
    expect(retry).toBeDefined();
    expect(retry).toBe(original);
    expect(h.tasks.capture.captainAskText(retry ?? "")).toBe(turn.captainText);
    expect(h.tasks.capture.getAsk(retry ?? "")?.text).toBe(turn.text);
  });

  it("keeps no captain text for a message spoken on a call, so it is not their typed words", async () => {
    const h = setup();
    await h.agent.converse({ text: "Merge the footer fix", spoken: true });
    await drained(h.session, 1);
    const id = h.tasks.capture.latestAskId();
    expect(id).toBeDefined();
    expect(h.tasks.capture.getAsk(id ?? "")?.text).toBe("Merge the footer fix");
    expect(h.tasks.capture.captainAskText(id ?? "")).toBeUndefined();
  });

  it("serves the spoken note with a spoken message on an idle turn, as a steer and as an unread steer delivered later, and none with a typed one", async () => {
    const h = setup();
    await h.agent.converse({ text: "What is on the footer card?", spoken: true });
    await drained(h.session, 1);
    expect(h.session.prompts[0]).toContain(SPOKEN_ON_A_CALL_NOTE);
    await h.agent.converse({ text: "Start the footer fix", spoken: true });
    await tick();
    expect(h.session.steers).toHaveLength(1);
    expect(h.session.steers[0]).toContain("Start the footer fix");
    expect(h.session.steers[0]).toContain(SPOKEN_ON_A_CALL_NOTE);
    await h.agent.converse("And the header one");
    await tick();
    expect(h.session.steers).toHaveLength(2);
    expect(h.session.steers[1]).toContain("And the header one");
    expect(h.session.steers[1]).not.toContain(SPOKEN_ON_A_CALL_NOTE);
    // A spoken steer the run never read is delivered later from its kept copy.
    h.session.holdSteers();
    await h.agent.converse({ text: "Pause the header fix", spoken: true });
    h.session.emitTurnEnd("ok");
    h.session.resolveNextPrompt();
    await tick();
    expect(h.session.prompts).toHaveLength(2);
    expect(h.session.prompts[1]).toContain("Pause the header fix");
    expect(h.session.prompts[1]).toContain(SPOKEN_ON_A_CALL_NOTE);
  });
});
