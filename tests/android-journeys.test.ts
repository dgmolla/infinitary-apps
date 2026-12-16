import { readFileSync } from "node:fs";
import { describe, expect, it } from "vitest";
import { failureLines } from "../scripts/android-journeys.ts";

// The ask: a failed Android journey's words stay in its job's log after its reports' three-day artifact expires, since a
// PanelsTabJourney failure could not be read back once its artifact had gone. The reports are real ones from the Android
// check's journey jobs (tests/fixtures/android-journeys/README.md).
const report = (name: string) =>
  readFileSync(new URL(`./fixtures/android-journeys/${name}.xml`, import.meta.url), "utf8");

describe("a failed journey's words in the log", () => {
  it("prints the assertion message and the frames naming the journey's line, as the report holds them", () => {
    expect(
      failureLines("com.getinfinitary.app.journeys.ShortcutsJourney", [report("shortcuts-title")]),
    ).toEqual([
      "com.getinfinitary.app.journeys.ShortcutsJourney.startEachShortcut failed:",
      "  org.junit.ComparisonFailure: The placed card shortcut keeps no title expected:<[Open a waiting card]> but was:<[A card from this computer, number 1]>",
      "  \tat org.junit.Assert.assertEquals(Assert.java:117)",
      "  \tat com.getinfinitary.app.journeys.ShortcutsJourney.startEachShortcut(ShortcutsJourney.kt:167)",
    ]);
  });

  it("keeps a journey's whole screen dump", () => {
    const lines = failureLines("com.getinfinitary.app.journeys.FoldJourney", [
      report("fold-screen-dump"),
    ]);
    // The failure's text is 67 lines: the message, 64 lines of the screen's parts and two frames.
    expect(lines).toHaveLength(1 + 67);
    expect(lines[1]).toBe(
      "  java.lang.AssertionError: off, the sidebar keeps a tablet's share, short of the fold",
    );
    expect(lines).toContain(
      "  card-title | Choose the harbour entrance |  | TextView | [191,357][816,414]",
    );
    expect(lines.at(-1)).toBe(
      "  \tat com.getinfinitary.app.journeys.FoldJourney.theLayoutFollowsTheFold(FoldJourney.kt:89)",
    );
  });

  it("cuts a message that carries a device log and says how many lines it left out", () => {
    const lines = failureLines("com.getinfinitary.app.journeys.PanelsTabJourney", [
      report("panels-log-export"),
    ]);
    const kept = lines.slice(1, -1).map((line) => line.slice(2));
    expect(lines[0]).toBe("com.getinfinitary.app.journeys.PanelsTabJourney.panelsTab failed:");
    expect(kept[0]).toBe("java.lang.AssertionError: DIAG EXPORT, every step passed");
    expect(kept.join("\n").length).toBeLessThanOrEqual(12_000);
    // The failure's text is 628 lines, 65,536 characters.
    expect(lines.at(-1)).toBe(`  … ${628 - kept.length} more lines left out of the log`);
    expect(kept.at(-1)).toBe(
      "12-16 03:06:14.306 I/PanelDiag( 5860): row page=1 settled=1 stage=[card-fm-phone-first-1, panel-card:phone-tally/note]",
    );
  });

  it("reads only the failed class's tests from a report another class left", () => {
    expect(
      failureLines("com.getinfinitary.app.journeys.PanelsTabJourney", [report("shortcuts-title")]),
    ).toEqual(["com.getinfinitary.app.journeys.PanelsTabJourney: no JUnit result names it"]);
  });
});
