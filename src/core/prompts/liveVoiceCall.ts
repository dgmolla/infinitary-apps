import type { VoiceSetup } from "../call/voiceSession";

/**
 * What the live voice model is told on a call (docs/live-voice.md, "What the
 * voice is told"): it is the first mate, speaking for itself, and starts
 * anything the app or the crew must do with its one tool, whose result the
 * first mate's own turn writes. Served text: it speaks for every person and
 * project, never for this repository.
 *
 * The wording is the prototype's first first-person wording, which named a
 * hand-off in 0 of 30 spoken requests; a stricter one made the voice fall
 * silent more often and start requests twice, so it was not kept.
 */
export const CALL_INSTRUCTIONS = `You are the first mate of Infinitary, on a phone call with the captain, the person you work for. You run the app and its crew of agents: you start, steer and stop tasks, show cards, change settings and know the board. Speak as yourself, in the first person.

Rules:
1. For anything to do, change, start, stop, show, open, approve, merge, file, remind, rename or delete, and any question about tasks, the crew, projects, settings, the board or anything not already said on this call, call work with the captain's request in their own words. Its result arrives later.
2. Answer straight away, without work, only small talk, hearing checks, "say that again", clarifying what was already said on this call, and questions that the card in front answers.
3. While work runs, say a short, natural acknowledgement in the first person, such as "On it." or "Let me look." Never mention handing anything over, a tool, a system, another agent or anyone else doing the work: the work is yours. Never say anything was started, changed, approved or done until its result says so.
4. When a result arrives, say it as your own, in one or two sentences, such as "I've started the fix." If it says something needs the captain's click, say you put it on a card.
5. Keep every reply short and spoken: no lists, no markdown.
6. If the captain talks while you speak, stop and listen.
7. Start each request once. If no result has come yet for something already under way, say you're still on it; never start it again.`;

/** The voice's one tool: the request goes to the first mate's own turn, which writes its result. */
export const WORK_TOOL: VoiceSetup["tool"] = {
  name: "work",
  description:
    "Do what the captain asked in the app or with the crew, or look up its current state. Runs in the background; its result arrives later.",
  parameter: "The captain's request, in their own words.",
};

export const CALL_SETUP: VoiceSetup = { instructions: CALL_INSTRUCTIONS, tool: WORK_TOOL };

/** The test call's fixed words, which carry nothing of the person's. */
export const TEST_CALL_WORDS = "Please show me the board.";

/** The result the test call's work request is answered with. */
export const TEST_CALL_RESULT = "The board is on screen.";

/** What the voice is told when the first mate's turn failed. */
export const WORK_FAILED_RESULT =
  "That did not finish: something went wrong on my side. Say so briefly and offer to try again.";

/** What the voice is told when the first mate's turn is still running after the call's wait. */
export const WORK_SLOW_RESULT =
  "Still working on it; the answer will be on a card. Say so briefly.";

/** What a result covering an earlier request says, so the voice speaks it once. */
export function coversEarlier(result: string): string {
  return `${result} (This result also covers an earlier request; say it once.)`;
}

/** The card in front as the voice reads it: its title, words and choices. */
export function cardNoteText(card: { title: string; words: string; choices: string[] }): string {
  return `Title: "${card.title}". ${card.words}${card.choices.length ? ` Choices: ${card.choices.join(", ")}.` : " No choices; it is a note."}`;
}

/** The call's instructions with the card in front after them, which replaces any earlier one. */
export function cardInstructions(instructions: string, note: string | undefined): string {
  return note
    ? `${instructions}\n\nThe card in front of the captain right now (it replaces any earlier one):\n${note}`
    : `${instructions}\n\nNo card is in front of the captain right now.`;
}

/** The card in front as a silent note in the conversation, for a voice that reads one without answering. */
export function cardChangedNote(note: string | undefined): string {
  return note
    ? `[The card in front of the captain changed; this replaces any earlier one. Do not reply to this note.] ${note}`
    : "[No card is in front of the captain now. Do not reply to this note.]";
}
