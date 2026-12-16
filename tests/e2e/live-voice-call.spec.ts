import { expect, type Locator, test } from "@playwright/test";
import { GrokVoiceStandIn } from "../../src/core/call/grokVoiceStandIn";
import { SettingsStore } from "../../src/core/storage/settingsStore";
import * as m from "../../src/shared/i18n/messages.generated";
import { GROK_VOICE_MODEL, GROK_VOICE_NAME } from "../../src/shared/liveVoice";
import { scratchDir } from "../helpers/scratchDirs";
import { seedAccountAuth, seedAccountRegistry, seedAccountStore } from "./accountFixtures";
import { type LaunchedApp, launchApp } from "./launch";
import { readSavedData } from "./savedData";
import { focusOn, pressKey, pressWindowKey } from "./windowKeys";

/**
 * INF-13678, from the captain's words: "we should have a type of models
 * called 'live voice models', just like how we have 'decision models'" and
 * "a real time continuous chat experience ... like a phone call with the
 * first mate". With a Grok subscription sign-in, Settings > Intelligence >
 * Models lists Grok Voice under Live voice; picking it goes through its
 * approval screen and one test call, by keyboard alone; then a call through
 * the window's call connection sends its speech to the voice, its spoken
 * request reaches the first mate as a message marked spoken, and hanging up
 * closes the voice's session. No key or control starts a call until the
 * call's own look adds one, so this starts it where that look will.
 *
 * The voice is a stand-in for xAI's realtime address (docs/live-voice.md,
 * "Stand-ins"), so this shows what the app sends and does, never what a
 * real voice model says. The microphone is Chromium's fake device.
 */

let launched: LaunchedApp | undefined;
let standIn: GrokVoiceStandIn | undefined;

test.afterEach(async () => {
  await launched?.close();
  launched = undefined;
  await standIn?.stop();
  standIn = undefined;
});

/** A Grok subscription sign-in, on, whose session token is a made-up one. */
function seedGrokSubscription(userDataDir: string): void {
  seedAccountStore(userDataDir, "xai", "acct-grok");
  seedAccountAuth(userDataDir, "xai", "acct-grok", {
    xai: {
      type: "oauth",
      access: "grok-session-made-up-for-tests",
      refresh: "r",
      expires: Date.now() + 30 * 24 * 60 * 60 * 1000,
    },
  });
  seedAccountRegistry(userDataDir, [
    {
      id: "acct-grok",
      providerId: "xai",
      kind: "subscription_oauth",
      label: "Personal",
      enabled: true,
      createdAt: Date.parse("2026-08-01T00:00:00Z"),
    },
  ]);
}

async function openIntelligence(app: LaunchedApp): Promise<Locator> {
  await pressWindowKey(app.app, ",", ["meta"]);
  const tab = app.page.locator('[role="tab"][id$="-tab-subscriptions"]');
  await focusOn(tab);
  await pressKey(tab, "Enter");
  const group = app.page.locator('[data-slot-group="live-voice"]');
  await expect(group).toBeVisible();
  return group;
}

const savedPick = (userDataDir: string) =>
  readSavedData(userDataDir, (db) => new SettingsStore(db).getLiveVoice().pick);

const spokenMessages = (userDataDir: string) =>
  readSavedData(
    userDataDir,
    (db) =>
      db.prepare("SELECT text FROM captain_asks WHERE spoken = 1 ORDER BY at").all() as {
        text: string;
      }[],
  );

test("a Grok subscription's Grok Voice is picked by keyboard after its test call, and holds a call", async () => {
  standIn = new GrokVoiceStandIn();
  const url = await standIn.start();
  const userDataDir = scratchDir("infinitary-live-voice-call-");
  seedGrokSubscription(userDataDir);
  launched = await launchApp({
    userDataDir,
    withMockProvider: true,
    env: { INFINITARY_LIVE_VOICE_GROK_URL: url },
  });
  const app = launched;
  const { page } = app;

  const group = await openIntelligence(launched);
  const row = group.locator("[data-live-voice-row]");
  await expect(row).toContainText(m.settingsLiveVoiceOff());

  await test.step("pick Grok Voice through its approval screen and test call", async () => {
    const actions = row.getByRole("button", { name: m.settingsLiveVoiceActions() });
    await focusOn(actions);
    await pressKey(actions, "Enter");
    const models = page.getByRole("menuitem", { name: m.settingsLiveVoiceModels() });
    await focusOn(models);
    await pressKey(models, "Enter");
    const grok = group.getByRole("button", {
      name: m.settingsLiveVoiceTalkThrough({ model: GROK_VOICE_NAME }),
    });
    await focusOn(grok);
    await pressKey(grok, "Enter");
    const approval = page.getByRole("dialog", {
      name: m.settingsLiveVoiceTurnOnTitle({ model: GROK_VOICE_NAME }),
    });
    await expect(approval).toBeVisible();
    const turnOn = approval.getByRole("button", { name: m.settingsLiveVoiceTurnOn() });
    await focusOn(turnOn);
    await pressKey(turnOn, "Enter");

    await expect(row).toContainText(
      m.settingsLiveVoiceLine({ model: GROK_VOICE_NAME, provider: "Grok" }),
    );
    await expect
      .poll(() => savedPick(userDataDir))
      .toEqual({ source: "xai", model: GROK_VOICE_MODEL });
    // The test call opened one session and closed it.
    expect(standIn?.urls).toEqual([`/v1/realtime?model=${GROK_VOICE_MODEL}`]);
    await expect.poll(() => standIn?.closes).toBe(1);
    await group.screenshot({ path: test.info().outputPath("live-voice-group.png") });
  });

  await test.step("a call sends speech to the voice and hangs up", async () => {
    const callId = await page.evaluate(async () => {
      const started = await window.infinitary.voice.callStart({});
      return started.started ? started.callId : started.reason;
    });
    await expect.poll(() => standIn?.urls.length).toBe(2);
    // 100 ms of 16 kHz silence, as the window's capture sends it.
    await page.evaluate(([id, pcm]) => window.infinitary.voice.callAudio(id, pcm), [
      callId,
      btoa("\0".repeat(3200)),
    ] as const);
    await expect
      .poll(() => standIn?.received.some((message) => message.type === "input_audio_buffer.append"))
      .toBe(true);

    standIn?.askForWork("Show me the board");
    await expect
      .poll(() => spokenMessages(userDataDir), { timeout: 30_000 })
      .toEqual([{ text: "Show me the board" }]);

    await page.evaluate((id) => window.infinitary.voice.callEnd(id), callId);
    await expect.poll(() => standIn?.closes).toBe(2);
  });
});
