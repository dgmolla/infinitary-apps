import { z } from "zod";
import * as m from "./i18n/messages.generated";
import { GROK_PROVIDER_ID } from "./providers";

/**
 * Live voice models (docs/live-voice.md): the models a call with the first
 * mate talks through, listed from the person's sign-ins and keys, picked
 * once in Settings, Intelligence, Models, Live voice, as Decisions picks its
 * model. A pick is kept only after its approval screen and one test call.
 */

/** Where a live voice model comes from: a Grok subscription sign-in, or a Gemini key kept in Secrets. */
export const LIVE_VOICE_SOURCES = ["xai", "gemini"] as const;
export const liveVoiceSourceSchema = z.enum(LIVE_VOICE_SOURCES);
export type LiveVoiceSource = z.infer<typeof liveVoiceSourceSchema>;

/** The provider a Grok live voice model is listed through, as the accounts list names it. */
export const LIVE_VOICE_GROK_PROVIDER = GROK_PROVIDER_ID;

/**
 * Grok Voice, which xAI's model list leaves out, so the app's own adapter
 * lists it for every Grok subscription sign-in.
 */
export const GROK_VOICE_MODEL = "grok-voice-latest";
// i18n-exempt: a product's own name
export const GROK_VOICE_NAME = "Grok Voice";

/** The approval screen's version: a newer screen asks again before a call uses that source. */
export const LIVE_VOICE_APPROVAL_VERSION = 1;

export const liveVoicePickSchema = z.strictObject({
  source: liveVoiceSourceSchema,
  model: z.string().min(1).max(160),
});
export type LiveVoicePick = z.infer<typeof liveVoicePickSchema>;

/** The saved row (`live-voice`): the pick and each source's approval, never a key. */
export const liveVoiceSettingsSchema = z.strictObject({
  version: z.literal(1),
  pick: liveVoicePickSchema.nullable(),
  approvals: z.strictObject({
    xai: z.number().int().positive().optional(),
    gemini: z.number().int().positive().optional(),
  }),
});
export type LiveVoiceSettings = z.infer<typeof liveVoiceSettingsSchema>;

export const DEFAULT_LIVE_VOICE: LiveVoiceSettings = { version: 1, pick: null, approvals: {} };

/** One model the person's sign-ins and keys reach, as the list shows it. */
export const liveVoiceModelSchema = z.strictObject({
  source: liveVoiceSourceSchema,
  model: z.string().min(1).max(160),
  name: z.string().min(1).max(200),
  /** Its test call came back without speech or work on this computer: it cannot hold a call. */
  refused: z.boolean().optional(),
});
export type LiveVoiceModel = z.infer<typeof liveVoiceModelSchema>;

/** Where the Gemini key stands: none kept, kept, or refused by Google. */
export const liveVoiceKeyStateSchema = z.enum(["none", "kept", "rejected", "unavailable"]);
export type LiveVoiceKeyState = z.infer<typeof liveVoiceKeyStateSchema>;

/**
 * What a pick's test call came to: `passed` once the model spoke and called
 * work; `refused` when it answered without both, which marks it; `unreachable`
 * when it could not be reached, which marks nothing.
 */
export const liveVoiceCheckSchema = z.discriminatedUnion("outcome", [
  z.strictObject({ outcome: z.literal("passed") }),
  z.strictObject({ outcome: z.literal("refused") }),
  z.strictObject({
    outcome: z.literal("unreachable"),
    reason: z.enum(["timeout", "sign-in", "limited", "network", "no-account"]),
  }),
]);
export type LiveVoiceCheck = z.infer<typeof liveVoiceCheckSchema>;

/** The pick as it stands: `ready` while a call can open on it, `unavailable` when its sign-in or key is gone. */
export const liveVoicePickStateSchema = z.enum(["none", "ready", "unavailable"]);

export const liveVoiceViewSchema = z.strictObject({
  pick: liveVoicePickSchema.nullable(),
  state: liveVoicePickStateSchema,
  models: z.array(liveVoiceModelSchema),
  geminiKey: liveVoiceKeyStateSchema,
  approvals: liveVoiceSettingsSchema.shape.approvals,
  approvalVersion: z.number().int().positive(),
  /** The newest pick's test call, until the next write. */
  check: liveVoiceCheckSchema.optional(),
});
export type LiveVoiceView = z.infer<typeof liveVoiceViewSchema>;

/** A write from Settings: the pick (null turns calls off) and, from the approval screen, its approval. */
export const liveVoiceSetSchema = z.strictObject({
  pick: liveVoicePickSchema.nullable(),
  /** The approval screen's version the person just approved for the pick's source. */
  approve: z.number().int().positive().optional(),
});
export type LiveVoiceSet = z.infer<typeof liveVoiceSetSchema>;

/** Whether a source's approval covers the current screen. */
export function liveVoiceApproved(settings: LiveVoiceSettings, source: LiveVoiceSource): boolean {
  return (settings.approvals[source] ?? 0) >= LIVE_VOICE_APPROVAL_VERSION;
}

/** The provider's name a source shows. */
export function liveVoiceSourceName(source: LiveVoiceSource): string {
  // i18n-exempt: providers' own names
  return source === "xai" ? "Grok" : "Google";
}

/** The approval screen's three rows, Shared, Your choice and Cost, for a model. */
export function liveVoiceConsent(
  model: Pick<LiveVoiceModel, "source" | "name">,
): [string, string, string] {
  const words = { model: model.name, provider: liveVoiceSourceName(model.source) };
  return [
    m.settingsLiveVoiceShared(words),
    m.settingsLiveVoiceChoice(),
    model.source === "xai" ? m.settingsLiveVoiceCostGrok() : m.settingsLiveVoiceCostGemini(),
  ];
}

/** What a pick's test call came to, in one line; nothing once it passed. */
export function liveVoiceCheckLine(
  check: LiveVoiceCheck,
  model: Pick<LiveVoiceModel, "name">,
): string | undefined {
  const words = { model: model.name };
  if (check.outcome === "passed") return undefined;
  if (check.outcome === "refused") return m.settingsLiveVoiceCheckRefused(words);
  switch (check.reason) {
    case "timeout":
      return m.settingsLiveVoiceCheckTimeout(words);
    case "sign-in":
      return m.settingsLiveVoiceCheckSignIn(words);
    case "limited":
      return m.settingsLiveVoiceCheckLimited(words);
    case "no-account":
      return m.settingsLiveVoiceCheckNoAccount(words);
    default:
      return m.settingsLiveVoiceCheckNetwork(words);
  }
}

// ---- A call ---------------------------------------------------------------

/** A call's state as its window hears it. */
export const callStateSchema = z.enum(["connecting", "live", "ended"]);
export type CallState = z.infer<typeof callStateSchema>;

/** Why a call ended or could not start. */
export const callEndSchema = z.enum([
  "hung-up",
  "no-model",
  "unavailable",
  "busy",
  "failed",
  "provider-closed",
  "listener-gone",
]);
export type CallEnd = z.infer<typeof callEndSchema>;

export const callStartSchema = z.strictObject({
  /** The card in front when the call starts, as the composer names it. */
  cardId: z.string().min(1).max(128).optional(),
});

export const callStartedSchema = z.discriminatedUnion("started", [
  z.strictObject({ started: z.literal(true), callId: z.string().min(1).max(64) }),
  z.strictObject({ started: z.literal(false), reason: callEndSchema }),
]);
export type CallStarted = z.infer<typeof callStartedSchema>;

/** At most a second of 16 kHz 16-bit mono speech per piece, as base64. */
export const CALL_AUDIO_IN_RATE = 16_000;
export const CALL_AUDIO_OUT_RATE = 24_000;
export const callAudioSchema = z.string().max(Math.ceil((CALL_AUDIO_IN_RATE * 2 * 4) / 3) + 4);

/**
 * What a call says to the one window that started it, unnumbered and never
 * kept (docs/live-voice.md, "Audio"): its state, a piece of the voice's
 * speech, the cut when the captain talks over it, and the words heard and
 * said, for a caption.
 */
export const callLiveSchema = z.discriminatedUnion("kind", [
  z.strictObject({
    kind: z.literal("state"),
    callId: z.string(),
    state: callStateSchema,
    ended: callEndSchema.optional(),
  }),
  z.strictObject({ kind: z.literal("audio"), callId: z.string(), pcm: z.string() }),
  z.strictObject({ kind: z.literal("cut"), callId: z.string() }),
  z.strictObject({
    kind: z.literal("words"),
    callId: z.string(),
    who: z.enum(["captain", "first-mate"]),
    text: z.string().max(4000),
  }),
  z.strictObject({
    kind: z.literal("working"),
    callId: z.string(),
    /** Requests the call started that have no result yet. */
    open: z.number().int().nonnegative(),
  }),
]);
export type CallLive = z.infer<typeof callLiveSchema>;
