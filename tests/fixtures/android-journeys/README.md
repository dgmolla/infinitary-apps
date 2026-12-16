# Android journey failure reports

Each file is an unchanged JUnit report the Android plugin wrote for one failed emulator journey, read from the `android-journeys-job-<n>` artifact of an `android.yml` run.

- `shortcuts-title.xml`: `ShortcutsJourney` on the `compact` emulator, run [49699067188](https://github.com/infinitary-labs/infinitary-apps/actions/runs/49699067188), artifact `16955171519`; a build that skipped the placed card shortcut's retitle on purpose, so the journey's comparison failure escapes `<` and `>`.
- `fold-screen-dump.xml`: `FoldJourney` on the `foldable` emulator, run [49699701646](https://github.com/infinitary-labs/infinitary-apps/actions/runs/49699701646), artifact `16954517792`, from a short-lived diagnostic branch; its message carries the screen's dump (`dump()` in `Journey.kt`).
- `panels-log-export.xml`: `PanelsTabJourney` on the `tablet` emulator, run [49705836560](https://github.com/infinitary-labs/infinitary-apps/actions/runs/49705836560), artifact `16958600626`; a diagnostic build failed it on purpose with the device's log in its message, which the report holds at 65,536 characters.
