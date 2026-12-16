# Mac apps

A crewmate operates other apps on the person's Mac through a helper app that holds the Mac's permissions for it, so Infinitary and the shells its crewmates run hold none of them (issue #1716).

## Why a separate app

macOS counts a crewmate's command as the app that started it, so a grant to Infinitary would reach every crewmate and every program it runs, with no question before each action.
The helper is its own signed app, `com.getinfinitary.infinitary.mac-helper` (`mac-helper/`): Accessibility and Screen Recording are switched on for it in System Settings, and nothing else holds them.
Infinitary launches it through Launch Services (`launchMacHelper`, `src/core/integrations/providers/macApps.ts`), never as its own child, since macOS attributes a child's access to its parent.
It quits when Infinitary does (`--parent`) or when told to `stop`.

## The permissions

| Permission | How the helper holds it |
| --- | --- |
| Accessibility | Granted by the person in System Settings, Privacy & Security. The helper reads and acts through the accessibility tree and never moves the pointer or brings an app forward. |
| Screen Recording | The same, for `mac_screenshot` (ScreenCaptureKit, one window of one app). |
| Apple Events | `com.apple.security.automation.apple-events` in `mac-helper/entitlements.plist`, with `NSAppleEventsUsageDescription` in `mac-helper/Info.plist`. macOS refuses Automation without the entitlement under the hardened runtime. No action sends Apple Events yet. |

`packaging/entitlements.plist` is Infinitary's own and stays as it is: nothing in it is for the helper.
`mac_request_access` is the one call that makes macOS raise its own question, and the person answers it on the Mac.

## The connection

`macAppsIntegration` is one more binding (`docs/integrations.md`): kind `mac-apps`, one connection, on a Mac whose build carries the helper in `resources/mac-helper/`.
Its actions are ordinary integration actions, so each starts at Asks you and raises the existing approval card (Only this time, Allow for this task, Always allow, Not now); the helper receives nothing before the yes.
Allow for this task covers one app (`IntegrationActionSpec.scope`), so a yes for Safari does not reach Messages.

| Action | Effect | What it does |
| --- | --- | --- |
| `mac_status` | reads | Permissions and open apps. |
| `mac_observe` | reads | An app's accessibility tree, each element named by a path. |
| `mac_screenshot` | reads | One window as a PNG in the task's hand-over folder. |
| `mac_press` | changes | Presses an element by path; refused if its role changed since the look. |
| `mac_type` | changes | Replaces a field's text by accessibility, without taking the keyboard. |
| `mac_request_access` | changes | Makes the helper ask macOS for its permissions. |

Window text is words anyone can write, so every answer carries the connection's fence (`mac-app-content`) and reaches an agent as evidence from outside.
The one stop is the integration's pause or an action's Off switch in Settings, which refuses the call; closing the app stops the helper.

## The wire

One JSON object per line over a Unix socket in a private temporary folder: `{"id": 1, "op": "press", "app": "Safari", "element": "0.1", "role": "AXButton"}`, answered by `{"id": 1, "ok": true, "text": "Pressed."}` or `{"id": 1, "ok": false, "error": "..."}`.
A request the helper does not answer in 20 seconds is an unknown outcome (`IntegrationOutcomeUnknown`), never retried.

## Not built yet

The helper's source builds with `swift build` in `mac-helper/`; nothing packages, signs or notarizes it, so a release build does not carry it and the connection does not appear.
Freefall (github.com/walidboulanouar/freefall) is the pattern for what comes next: a safety gate before sends, deletes and payments, and an Esc-twice stop.
