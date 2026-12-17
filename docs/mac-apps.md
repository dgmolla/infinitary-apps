# Mac apps

A crewmate operates other apps on the person's Mac through a helper app that holds the Mac's permissions for it, so Infinitary and the shells its crewmates run hold none of them (issue #1716).

## Why a separate app

macOS counts a crewmate's command as the app that started it, so a grant to Infinitary would reach every crewmate and every program it runs, with no question before each action.
The helper is its own signed app, `com.getinfinitary.infinitary.mac-helper` (`mac-helper/`): Accessibility and Screen Recording are switched on for it in System Settings, and nothing else holds them.
Infinitary launches it through Launch Services (`launchMacHelper`, `src/core/integrations/providers/macApps.ts`), never as its own child, since macOS attributes a child's access to its parent; a second launch reaches the helper already running.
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
| `mac_press` | changes | Presses an element by path; refused if its role or label changed since the look. |
| `mac_type` | changes | Replaces a field's text by accessibility, without taking the keyboard. |
| `mac_request_access` | changes | Makes the helper ask macOS for its permissions. |

Window text is words anyone can write, so every answer carries the binding's fence (`mac-app-content`) and reaches an agent as evidence from outside.
The integration's pause or an action's Off switch in Settings refuses the call; closing the app stops the helper.

## The wire

One JSON object per line over a Unix socket in a private temporary folder: `{"id": 1, "op": "press", "app": "Safari", "element": "0.1", "role": "AXButton", "label": "Send"}`, answered by `{"id": 1, "ok": true, "text": "Pressed."}` or `{"id": 1, "ok": false, "error": "..."}`.
A request the helper does not answer in 20 seconds is an unknown outcome (`IntegrationOutcomeUnknown`), never retried.

## Who may use the helper

The helper answers only Infinitary's own signed app.
On each connection it reads the connecting process's audit token (`LOCAL_PEERTOKEN`) and checks its code signature against `identifier "com.getinfinitary.infinitary"`, adding this helper's own team when it has one (`callerIsInfinitary`, `mac-helper/Sources/InfinitaryMacHelper/main.swift`).
A crewmate's shell, or a program it runs, is a different process and is closed at once, whether it connects to the socket or starts a helper of its own.
If the helper cannot read its own team, it refuses every caller.
An unsigned development helper has no team, so it accepts only the process named by `--parent`; no build ships one.
The helper never drives Infinitary's own window (bundle id `com.getinfinitary.infinitary`) or the process `--parent` names, so a press cannot land on an approval button.
With a signed helper the caller check is what keeps a crewmate from starting a helper of its own with another `--parent`; an unsigned helper trusts whatever pid its starter passes, which is why no build ships one.
A press or a fill-in names the element's role and label as `mac_observe` printed them (a label is cut at 120 UTF-16 units on both sides), and is refused when either changed, so the approval card names the button.

## Words from other apps

Every answer carries the binding's fence (`mac-app-content`), kept 30 days like Google's content (`MAC_APPS_KEPT`): window text leaves saved conversations after that, a screenshot is on the outside-data ledger and goes when its task closes or after the 30 days, whichever comes first, and Settings' Data section can delete both sooner.

## Setups left out

- A first mate on Linux or Windows: the helper is a macOS app, so the connection does not exist there.
- macOS 12 and 13: the app runs there but the helper needs macOS 14, so the connection is left out rather than shown with every call refused (`startHomeIntegrations`).
- A crewmate on another computer that runs work: it reaches the home Mac's integrations, so it drives the home Mac's apps, not its own.
- `mac_request_access` from such a crewmate: macOS asks on the home Mac's screen, where nobody may be.
- A view older than the `mac-apps-integration` change: it reads integration kinds strictly, so the home leaves the Mac apps row out of what it sends that view.

## Not built

The helper's source builds with `swift build` in `mac-helper/`; nothing packages, signs or notarizes it, so a release build does not carry it and the connection does not appear.
There is no safety gate before sends, deletes and payments, and no Esc-twice stop; the integration's pause and an action's Off switch are the only stops.
No action sends Apple Events yet.
