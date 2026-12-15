import type { Card } from "@shared/cards";
import type { FmEvent } from "@shared/events";
import { LIVE_VOICE_GROK_PROVIDER } from "@shared/liveVoice";
import type { IntegrationKeys } from "../integrations/secrets";
import type { AccountVault } from "../pi/accountVault";
import type { SessionBinding } from "../session/session";
import type { SettingsStore } from "../storage/settingsStore";
import { type CallFirstMate, Calls, type CallsOptions } from "./calls";
import { GEMINI_API_URL, liveVoiceKeys } from "./liveVoiceKeys";
import { LiveVoiceModels, type LiveVoiceModelsOptions } from "./liveVoiceModels";

/**
 * The live voice models list and calls, built at the home (docs/live-voice.md).
 * The Gemini key is a Secrets entry of its own; a Grok call uses the Grok
 * subscription sign-in's own runtime, as Grok pictures do.
 */
export function openHomeCalls(input: {
  settings: SettingsStore;
  keys: IntegrationKeys;
  vault: Pick<AccountVault, "list" | "connectedSync">;
  bindAccount(accountId: string, providerId: string): Promise<SessionBinding>;
  firstMate: () => CallFirstMate;
  card(cardId: string): Card | undefined;
  onEvent(listener: (event: FmEvent) => void): () => void;
  recordUsage: LiveVoiceModelsOptions["recordUsage"] & CallsOptions["recordUsage"];
  /** Stand-in addresses, honored only in development and journeys (`standIns.ts`). */
  grokUrl?: string;
  geminiUrl?: string;
}): { liveVoice: LiveVoiceModels; calls: Calls } {
  const geminiUrl = input.geminiUrl ?? GEMINI_API_URL;
  const keys = liveVoiceKeys({ secrets: input.keys, settings: input.settings, url: geminiUrl });
  const liveVoice = new LiveVoiceModels({
    settings: input.settings,
    keys,
    grokAccounts: () =>
      input.vault.list(LIVE_VOICE_GROK_PROVIDER).map((account) => ({
        id: account.id,
        enabled: account.enabled,
        kind: account.kind,
        connected: input.vault.connectedSync(account.id) !== false,
      })),
    bindGrok: async (accountId) => {
      const binding = await input.bindAccount(accountId, LIVE_VOICE_GROK_PROVIDER);
      // i18n-exempt: never shown; the call reads it as an unreachable sign-in
      if (binding.backend !== "pi") throw new Error("401 not a Grok sign-in");
      return binding.runtime;
    },
    ...(input.grokUrl ? { grokUrl: input.grokUrl } : {}),
    geminiUrl,
    recordUsage: input.recordUsage,
  });
  const calls = new Calls({
    voices: liveVoice,
    firstMate: { converse: (turn) => input.firstMate().converse(turn) },
    card: input.card,
    onEvent: input.onEvent,
    recordUsage: input.recordUsage,
  });
  return { liveVoice, calls };
}
