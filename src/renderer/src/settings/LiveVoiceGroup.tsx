import * as m from "@shared/i18n/messages.generated";
import {
  LIVE_VOICE_APPROVAL_VERSION,
  type LiveVoiceModel,
  type LiveVoiceView,
  liveVoiceCheckLine,
  liveVoiceConsent,
  liveVoiceSourceName,
} from "@shared/liveVoice";
import { useEffect, useState } from "react";
import { Button, Input, RowMenu, type RowMenuItem, StatusDot } from "../design";
import { ConsentDialog } from "../design/core/ConsentDialog";
import { MODELS_WORDS } from "./modelsWords";

/** Where Google lists the person's Gemini keys. */
const GEMINI_KEYS_URL = "aistudio.google.com/apikey";

const LABEL_STYLE = {
  fontSize: "var(--text-xs)",
  fontWeight: 500,
  letterSpacing: "var(--tracking-label)",
  textTransform: "uppercase",
  color: "var(--fg-3)",
} as const;

type Dialog = { kind: "approve"; model: LiveVoiceModel } | { kind: "key" };

/**
 * The Live voice group (docs/live-voice.md, "Settings"): the model a call
 * with the first mate talks through, picked from the models the person's
 * sign-ins and Gemini key reach. A first pick of a source goes through its
 * approval screen, and every new pick holds one short test call before it
 * is kept. The Gemini key has its own write-only form; nothing here reads
 * one back.
 */
/** Read at each use: a window drawn without the app's bridge, as a test draws it, reads nothing. */
function modelsApi() {
  return window.infinitary.models;
}

export function LiveVoiceGroup() {
  const [view, setView] = useState<LiveVoiceView | null>(null);
  const [picking, setPicking] = useState(false);
  const [checking, setChecking] = useState<LiveVoiceModel | null>(null);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  /** The key as it is typed, cleared once sent or the dialog closes. */
  const [keyDraft, setKeyDraft] = useState("");
  const [problem, setProblem] = useState<string | null>(null);

  useEffect(() => {
    let live = true;
    void modelsApi()
      .liveVoice()
      .then((read) => live && setView(read))
      .catch(() => {});
    return () => {
      live = false;
    };
  }, []);

  if (!view) return null;

  const pickRow = view.pick
    ? view.models.find((row) => row.source === view.pick?.source && row.model === view.pick.model)
    : undefined;
  const pickName = pickRow?.name ?? view.pick?.model;
  const line =
    view.state === "ready" && pickRow
      ? m.settingsLiveVoiceLine({
          model: pickRow.name,
          provider: liveVoiceSourceName(pickRow.source),
        })
      : view.pick && pickName
        ? m.settingsLiveVoiceUnavailable({ model: pickName })
        : view.models.length
          ? m.settingsLiveVoiceOff()
          : m.settingsLiveVoiceNoModels();
  const tone = view.state === "ready" ? "ok" : view.state === "unavailable" ? "warn" : "ring";

  const choose = (model: LiveVoiceModel, approve: boolean) => {
    setChecking(model);
    setProblem(null);
    void modelsApi()
      .setLiveVoice({
        pick: { source: model.source, model: model.model },
        ...(approve ? { approve: LIVE_VOICE_APPROVAL_VERSION } : {}),
      })
      .then((next) => {
        setView(next);
        if (next.pick?.source === model.source && next.pick.model === model.model)
          setPicking(false);
      })
      .catch(() => {})
      .finally(() => setChecking(null));
  };
  const approved = (model: LiveVoiceModel) =>
    (view.approvals[model.source] ?? 0) >= view.approvalVersion;

  const keyKept = view.geminiKey === "kept" || view.geminiKey === "rejected";
  const menu: RowMenuItem[] = [
    ...(view.models.length
      ? [
          {
            id: "pick",
            label: m.settingsLiveVoiceModels(),
            onSelect: () => setPicking((open) => !open),
          },
        ]
      : []),
    ...(view.pick
      ? [
          {
            id: "off",
            label: m.settingsLiveVoiceTurnOff(),
            onSelect: () =>
              void modelsApi()
                .setLiveVoice({ pick: null })
                .then(setView, () => {}),
          },
        ]
      : []),
    ...(view.geminiKey === "unavailable"
      ? []
      : [
          {
            id: "key",
            label: keyKept ? m.settingsLiveVoiceReplaceKey() : m.settingsLiveVoiceAddKey(),
            onSelect: () => setDialog({ kind: "key" }),
          },
        ]),
    ...(keyKept
      ? [
          {
            id: "remove-key",
            label: m.settingsLiveVoiceRemoveKey(),
            onSelect: () =>
              void modelsApi()
                .removeLiveVoiceKey()
                .then(setView, () => {}),
          },
        ]
      : []),
  ];

  const closeDialog = () => {
    setKeyDraft("");
    setDialog(null);
  };
  const checkLine =
    checking !== null
      ? m.settingsLiveVoiceChecking({ model: checking.name })
      : view.check && pickRow
        ? liveVoiceCheckLine(view.check, pickRow)
        : view.check && view.pick
          ? liveVoiceCheckLine(view.check, { name: view.pick.model })
          : undefined;

  return (
    <div
      data-slot-group="live-voice"
      style={{
        background: "var(--bg-2)",
        border: "1px solid var(--line-1)",
        borderRadius: "var(--radius-m)",
        padding: "10px 12px",
        display: "flex",
        flexDirection: "column",
        gap: 8,
        minWidth: 0,
      }}
    >
      <div style={{ display: "flex", alignItems: "baseline", gap: 10, minWidth: 0 }}>
        <span style={LABEL_STYLE}>{m.settingsLiveVoiceHeading()}</span>
        <span style={{ fontSize: "var(--text-xs)", color: "var(--fg-3)", minWidth: 0, flex: 1 }}>
          {m.settingsLiveVoiceSubtitle()}
        </span>
      </div>
      <div
        data-live-voice-row
        style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}
      >
        <span style={{ flexShrink: 0, width: 64, display: "flex", alignItems: "center" }}>
          <StatusDot tone={tone} label={line} />
        </span>
        <span
          style={{
            flex: 1,
            minWidth: 0,
            fontFamily: "var(--font-mono)",
            fontSize: "var(--text-sm)",
            color: "var(--fg-2)",
            overflowWrap: "anywhere",
          }}
        >
          {line}
        </span>
        <RowMenu label={m.settingsLiveVoiceActions()} items={menu} size={24} />
      </div>
      {view.geminiKey === "rejected" && (
        <span style={{ fontSize: "var(--text-xs)", color: "var(--danger)" }}>
          {m.settingsLiveVoiceKeyRejected()}
        </span>
      )}
      <div
        role="status"
        style={{ fontFamily: "var(--font-mono)", fontSize: "var(--text-xs)", color: "var(--fg-2)" }}
      >
        {problem ?? checkLine}
      </div>
      {picking && (
        <fieldset
          aria-label={m.settingsLiveVoiceModels()}
          style={{
            border: 0,
            borderTop: "1px solid var(--line-1)",
            margin: 0,
            padding: "8px 0 0",
            display: "flex",
            flexDirection: "column",
            gap: 2,
          }}
        >
          {view.models.map((model) => (
            <Button
              key={`${model.source}/${model.model}`}
              variant="ghost"
              size="sm"
              disabled={checking !== null}
              aria-label={m.settingsLiveVoiceTalkThrough({ model: model.name })}
              onClick={() => {
                if (approved(model)) choose(model, false);
                else setDialog({ kind: "approve", model });
              }}
            >
              <span style={{ display: "flex", flexDirection: "column", alignItems: "start" }}>
                <span>
                  {m.settingsLiveVoiceLine({
                    model: model.name,
                    provider: liveVoiceSourceName(model.source),
                  })}
                </span>
                {model.refused && (
                  <span style={{ fontSize: "var(--text-xs)", color: "var(--fg-3)" }}>
                    {m.settingsLiveVoiceCannotCall()}
                  </span>
                )}
              </span>
            </Button>
          ))}
        </fieldset>
      )}
      {dialog?.kind === "approve" && (
        <ConsentDialog
          title={m.settingsLiveVoiceTurnOnTitle({ model: dialog.model.name })}
          facts={MODELS_WORDS.decisionDisclosureLabels.map(
            (label, index) => [label, liveVoiceConsent(dialog.model)[index] ?? ""] as const,
          )}
          act={m.settingsLiveVoiceTurnOn()}
          onClose={closeDialog}
          onAct={() => {
            choose(dialog.model, true);
            closeDialog();
          }}
        />
      )}
      {dialog?.kind === "key" && (
        <ConsentDialog
          title={m.settingsLiveVoiceKeyTitle()}
          facts={[[MODELS_WORDS.decisionDisclosureLabels[0], m.settingsLiveVoiceKeyNote()]]}
          act={m.settingsLiveVoiceKeySave()}
          actDisabled={!keyDraft.trim()}
          onClose={closeDialog}
          onAct={() => {
            const key = keyDraft.trim();
            if (!key) return;
            closeDialog();
            void modelsApi()
              .setLiveVoiceKey(key)
              .then(
                (next) => {
                  setView(next);
                  setProblem(null);
                  if (next.models.some((row) => row.source === "gemini")) setPicking(true);
                },
                () => setProblem(m.settingsLiveVoiceKeyNotKept()),
              );
          }}
        >
          <div style={{ display: "flex", flexDirection: "column", gap: "var(--space-1)" }}>
            <Input
              // Write-only: the field starts empty every time, and no call here returns a kept key.
              type="password"
              mono
              autoComplete="off"
              aria-label={m.settingsLiveVoiceKeyLabel()}
              placeholder={m.settingsLiveVoiceKeyPlaceholder()}
              value={keyDraft}
              onChange={(event) => setKeyDraft(event.target.value)}
            />
            <span style={{ fontSize: "var(--text-xs)", color: "var(--fg-3)" }}>
              {m.settingsLiveVoiceKeysFrom({ url: GEMINI_KEYS_URL })}
            </span>
          </div>
        </ConsentDialog>
      )}
    </div>
  );
}
