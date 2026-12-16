package com.getinfinitary.app.journeys

import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.getinfinitary.app.CardAlerts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import java.io.File
import java.net.Socket
import java.net.URL
import java.util.regex.Pattern

/**
 * The base every emulator journey shares (docs/testing.md, "The Android check on request"): the disposable test home
 * the journey joins, the waits and the helpers the iPhone's `PhoneJourney` gives its parts. Each journey class is one
 * part of `scripts/android-test-plan.ts` and runs from its own fresh test home through `scripts/android-journeys.ts`,
 * which names the home to the test through two instrumentation arguments: `joinLink`, an `infinitary://join` link that
 * joins once, and `control`, the home's control address. Both reach the emulator through `adb reverse`.
 *
 * The app is driven through UiAutomator, since a card's body lives in a WebView that Compose's own test rule cannot
 * read, and the app's tags are the resource names its Compose tree publishes (`testTagsAsResourceId`).
 */
abstract class Journey {
    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val arguments = InstrumentationRegistry.getArguments()

    private val joinLink: String get() = requireNotNull(arguments.getString("joinLink")) { "joinLink names the test home's link" }
    protected val control: String get() = requireNotNull(arguments.getString("control")) { "control names the test home" }

    /** An instrumentation argument the runner passed, such as the emulator shape this journey was dealt (`shapeArguments`). */
    protected fun argument(name: String): String? = arguments.getString(name)

    /**
     * Folds the emulator through the runner's device control, which sends the emulator console's `fold`, `posture 2` and
     * `unfold` (scripts/android-device-control.ts). The console answers before Android has settled into the new state, so
     * a journey waits for what it reads after (`FoldControlJourney`). Only a foldable shape accepts them.
     */
    protected fun fold(pose: FoldPose): JSONObject = home(pose.path, at = requireNotNull(argument("deviceControl")) { "deviceControl names the runner's emulator control" })

    protected enum class FoldPose(val path: String) { Closed("fold"), Half("half-fold"), Open("unfold") }

    // The journey runs inside the app's own process, so it never force-stops the app: a stop would end the test too.
    // A "relaunch" is a new activity from the launcher with the old task cleared.
    @Before fun startFromTheHomeScreen() {
        CardAlerts.isolated = true
        device.pressHome()
        // A class run before this one can leave the soft keyboard up, which squeezes a bottom sheet to a few pixels and
        // hides its fields from the next class; Back closes the keyboard first.
        if (device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")) {
            device.pressBack()
            device.waitForIdle()
        }
    }

    /**
     * Asks the test home for one of its controls, as the iPhone's `home(_:)` does, and reads its JSON answer. A refused
     * control fails the journey with the home's own words. `at` names another home's control, such as the second
     * computer's (`second-home`).
     */
    protected fun home(command: String, method: String = "POST", body: String? = null, at: String = control): JSONObject {
        val target = URL("${at.trimEnd('/')}/$command")
        val payload = if (method == "GET") ByteArray(0) else (body ?: "{}").toByteArray()
        // A plain socket: the app's network policy, which this process shares, refuses cleartext HTTP to 127.0.0.1.
        Socket(target.host, target.port).use { socket ->
            socket.soTimeout = CONTROL_BUDGET_MS
            val request = buildString {
                append("$method ${target.path} HTTP/1.1\r\nHost: ${target.host}:${target.port}\r\nConnection: close\r\n")
                if (method != "GET") append("Content-Type: application/json\r\nContent-Length: ${payload.size}\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply { write(request.toByteArray()); write(payload); flush() }
            val raw = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = raw.substringBefore("\r\n").split(" ").getOrNull(1)?.toIntOrNull()
            val said = decodeChunks(raw.substringAfter("\r\n\r\n"), raw.substringBefore("\r\n\r\n").contains("chunked", ignoreCase = true))
            assertEquals("The test home refused $command: $said", 200, status)
            return JSONObject(said)
        }
    }

    /** An HTTP/1.1 body, whole or in chunks. */
    private fun decodeChunks(body: String, chunked: Boolean): String {
        if (!chunked) return body
        val out = StringBuilder()
        var rest = body
        while (true) {
            val size = rest.substringBefore("\r\n").trim().toIntOrNull(16) ?: break
            if (size == 0) break
            rest = rest.substringAfter("\r\n")
            out.append(rest.take(size))
            rest = rest.drop(size + 2)
        }
        return out.toString()
    }

    /** The app's own screen: launched fresh, from the launcher, with no earlier join (the runner uninstalls it). */
    protected fun launch() {
        val intent = instrumentation.targetContext.packageManager.getLaunchIntentForPackage(PACKAGE)!!
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.targetContext.startActivity(intent)
        assertTrue("The app never came forward", device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), LAUNCH_MS))
    }

    /** Brings the app back from the launcher as a person's tap on its icon does: the same window starts again. */
    protected fun bringBack() {
        val intent = instrumentation.targetContext.packageManager.getLaunchIntentForPackage(PACKAGE)!!
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        instrumentation.targetContext.startActivity(intent)
        assertTrue("The app never came forward", device.wait(Until.hasObject(By.pkg(PACKAGE).depth(0)), LAUNCH_MS))
    }

    /** Waits until no window of the app is started, as the iPhone's journey waits for the app to leave the front. */
    protected fun waitForStop(timeout: Long = WAIT_MS) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            var shown = true
            instrumentation.runOnMainSync {
                val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                shown = listOf(Stage.STARTED, Stage.RESUMED, Stage.PAUSED).any { monitor.getActivitiesInStage(it).isNotEmpty() }
            }
            if (!shown) return
            SystemClock.sleep(100)
        }
        fail("The app's window never stopped")
    }

    /** Starts the app on the join screen: the first thing a person sees before they have a computer. */
    protected fun launchFresh() {
        launch()
        assertNotNull("The join screen never showed", waitFor(By.res("join-paste")))
    }

    /** Joins the test home by the typed way, then waits until the computer is in reach. */
    protected fun join(link: String = joinLink, typed: Boolean = true) {
        submitLink(link, typed)
        reach()
    }

    /** Opens the link as the iPhone's `submitLink` does, typed into the paste field or opened as a link, and confirms it. */
    protected fun submitLink(link: String = joinLink, typed: Boolean = true) {
        if (typed) {
            tap(By.res("join-paste"))
            val field = requireVisible(By.clazz("android.widget.EditText"), "the paste field")
            field.text = link
            // The keyboard can cover the sheet's Continue on a small screen, so Back puts it away first.
            if (!exists(By.text("Continue"))) device.pressBack()
            tap(By.text("Continue"))
        } else {
            device.executeShellCommand("am start -W -a android.intent.action.VIEW -d '$link' $PACKAGE")
        }
        val confirm = waitFor(By.res("join-confirm")) ?: waitFor(By.text(Pattern.compile("Join [^?]+")))
        assertNotNull("The app never asked to join", confirm)
        confirm!!.click()
    }


    /** The test home's counters, as the iPhone's `home("state", method: "GET")`. */
    protected fun state(): JSONObject = home("state", method = "GET")

    protected fun readings(): JSONObject = state().getJSONObject("readings")

    /** Presses a tab of the bar's strip: `home`, `tasks` or `activity`. */
    protected fun tab(name: String) {
        // A wide screen has no strip: the sidebar's picker holds Tasks, Activity and Panels, and Home is always beside it.
        if (waitFor(By.res("phone-sidebar"), 1_500) != null) {
            if (name != "home") tap(By.res("sidebar-tab-$name"))
        } else {
            tap(By.res("tab-$name"))
        }
        device.waitForIdle()
    }

    /** Whether the screen is wide enough for the sidebar, where the strip's tabs are the sidebar picker's and Home is always shown. */
    protected fun isWide(): Boolean = device.findObject(By.res("phone-sidebar")) != null

    /** The resource of a tab's button: the strip's, or on a wide screen the sidebar picker's. */
    protected fun tabRes(name: String): String = if (isWide()) "sidebar-tab-$name" else "tab-$name"

    /**
     * Of the card pages the row draws, the one the stage shows: the widest on screen, by `width`. A neighbour peeks in as
     * a sliver of 16 pixels at the row's edge, and a wide window's row is narrower than half its screen, so no fraction of
     * the screen's width tells them apart.
     */
    protected fun <T> shownOf(pages: Iterable<T>, width: (T) -> Int): T? = pages.filter { width(it) > MIN_PAGE_PX }.maxByOrNull(width)

    /** The card whose title is on the stage, reached through the pager's chevrons the way a person pages. */
    protected fun showCard(title: String) {
        repeat(MOST_CARDS) {
            val shown = runCatching { card()?.text }.getOrNull()
            if (shown == title) return
            // A card back on the stage under its opening keeps the place it was read at, which can hold its title above
            // its view (docs/android.md, "Home"): a shown card with no title in view is read at its top.
            if (shown == null && CardNodes.toTop(device) && runCatching { card()?.text }.getOrNull() == title) return
            val pager = waitFor(By.res("card-pager"), 2_000) ?: return@repeat
            val before = rowPlace()
            val chevrons = pager.children.filter { it.isClickable }
            chevrons.lastOrNull()?.click()
            // The chevron turns the row in an animation waitForIdle does not wait for. While it runs both cards' titles
            // show, and the first found is the card being left, which then slides away; read then, it names the wrong
            // card and the next press turns the row back. So the title is read once the pager names the row's new place
            // and one title is left on the stage.
            CardNodes.waitUntil(TURN_MS) { rowPlace() != before && device.findObjects(By.res("card-title")).size <= 1 }
        }
        assertEquals("The card never came to the stage\n${dump()}", title, card()?.text)
    }

    /** The row's place as its pager names it, such as 2 of 3; null while the pager is not drawn. */
    private fun rowPlace(): String? =
        runCatching { device.findObject(By.res("card-pager-count"))?.text }.getOrNull()

    /** The shown card's title, or null. */
    protected fun card(): UiObject2? = waitFor(By.res("card-title"), 5_000)

    protected fun cardTitle(title: String): UiObject2 = requireVisible(By.res("card-title").text(title), "the card titled $title")

    /** Fails with the screen's contents when something matching is there. */
    protected fun requireAbsent(selector: BySelector, why: String) {
        if (device.hasObject(selector)) fail("$why\n${dump()}")
    }

    /** Waits for a view with these words and fails with the screen's contents when none shows. */
    protected fun seeText(text: String, timeout: Long = WAIT_MS): UiObject2 = requireVisible(By.text(text), "the words \"$text\"", timeout)

    /** The Android back gesture, which closes a sheet or a record. */
    protected fun back() = device.pressBack()

    /** The link a control makes, as the iPhone's `home("wrong-link")` and others hand one back. */
    protected fun linkFrom(command: String): String = home(command).getString("link")

    /** Waits until the computer is in reach: Home shows and its reach line is not about to change. */
    protected fun reach(timeout: Long = REACH_MS) {
        assertNotNull("Home never showed after joining", waitFor(By.res("settings-button"), timeout))
    }

    /** The first object matching, waiting up to `timeout`, or null. */
    protected fun waitFor(selector: BySelector, timeout: Long = WAIT_MS): UiObject2? = device.wait(Until.findObject(selector), timeout)

    protected fun waitForText(text: String, timeout: Long = WAIT_MS): UiObject2? = waitFor(By.text(text), timeout)

    protected fun waitForGone(selector: BySelector, timeout: Long = WAIT_MS): Boolean = device.wait(Until.gone(selector), timeout)

    /**
     * INF-14041, the captain's picks: Settings shows one side at a time under a switch, First mate (the computer's rows)
     * as it opens and This phone (Notifications, Appearance, Secrets approvals, About), which this shows.
     */
    protected fun showThisPhoneSide() {
        tap(By.res("settings-side-phone"))
        settingsReveal(By.res("settings-about"), "This phone's About row")
    }

    /** True once something matches, without waiting longer than the app takes to draw. */
    protected fun exists(selector: BySelector): Boolean = device.hasObject(selector)

    protected fun tap(selector: BySelector, timeout: Long = WAIT_MS): UiObject2 {
        val target = waitFor(selector, timeout) ?: fail("Nothing to tap: $selector\n${dump()}").let { error("unreachable") }
        target.click()
        return target
    }

    /**
     * Taps a control the app may draw again between its find and the tap, such as the message area's newest round, which
     * the conversation page read at each reach replaces with the page's own round. UiAutomator throws
     * StaleObjectException before it sends any touch to a node gone by the tap, so finding it again taps once; a control
     * still gone each time fails once the wait is spent.
     */
    protected fun tapRedrawn(selector: BySelector, timeout: Long = WAIT_MS) {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (true) {
            val target = waitFor(selector, maxOf(0L, deadline - SystemClock.uptimeMillis()))
                ?: fail("Nothing to tap: $selector\n${dump()}").let { error("unreachable") }
            try {
                target.click()
                return
            } catch (gone: StaleObjectException) {
                if (SystemClock.uptimeMillis() >= deadline) throw AssertionError("$selector left the window each time it was found\n${dump()}", gone)
            }
        }
    }

    protected fun requireVisible(selector: BySelector, why: String = "$selector", timeout: Long = WAIT_MS): UiObject2 =
        waitFor(selector, timeout) ?: run { fail("Never showed: $why\n${dump()}"); error("unreachable") }

    /** What the screen holds, one line a part that has a name, for a failure's message. */
    protected fun dump(): String {
        val xml = java.io.ByteArrayOutputStream().also { device.dumpWindowHierarchy(it) }.toString()
        val node = Regex("<node [^>]*>")
        fun attribute(tag: String, name: String) = Regex("""$name="([^"]*)"""").find(tag)?.groupValues?.get(1).orEmpty()
        return node.findAll(xml).map { it.value }.filter { attribute(it, "text").isNotEmpty() || attribute(it, "resource-id").isNotEmpty() || attribute(it, "content-desc").isNotEmpty() }
            .joinToString("\n") { "${attribute(it, "resource-id")} | ${attribute(it, "text")} | ${attribute(it, "content-desc")} | ${attribute(it, "class").substringAfterLast('.')} | ${attribute(it, "bounds")}" }
            .take(DUMP_LIMIT)
    }

    /** Keeps a picture of the screen in the journey's reports, as the iPhone's `picture(_:)` does. */
    protected fun picture(name: String) {
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "journey-pictures").apply { mkdirs() }
        device.takeScreenshot(File(directory, "$name.png"))
    }

    protected fun openLink(link: String) {
        instrumentation.targetContext.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(link)).setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /**
     * Finds `selector` in the open Settings sheet, wholly in view: from the sheet's top, it pages the sheet down by its
     * accessibility action, as a screen reader does, since a swipe at the sheet's top would drag the sheet closed. A small
     * phone shows only the first rows. A row cut by the sheet's foot lists only the lines above the cut, and a page down
     * would carry it past the top, so a cut row is brought up by short swipes until it clears the foot.
     */
    protected fun settingsReveal(selector: BySelector, why: String, timeout: Long = WAIT_MS): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeout
        fun foot(): Int? = runCatching { device.findObject(By.res("settings-sheet"))?.visibleBounds?.bottom }.getOrNull()
        fun found(): UiObject2? = runCatching { device.findObject(selector) }.getOrNull()
        // Null when the row was redrawn as it was read; a stale reading says nothing about where it stands.
        fun whole(node: UiObject2): Boolean? = try {
            node.visibleBounds.bottom < (foot() ?: Int.MAX_VALUE)
        } catch (_: StaleObjectException) {
            null
        }
        fun cleared(node: UiObject2): UiObject2 {
            for (attempt in 0 until SETTINGS_NUDGES * 2) {
                val now = found() ?: return node
                when (whole(now)) {
                    true -> return now
                    null -> device.waitForIdle()
                    false -> {
                        val sheet = device.findObject(By.res("settings-sheet")) ?: return now
                        sheet.setGestureMarginPercentage(0.25f)
                        sheet.scroll(Direction.DOWN, 0.3f)
                        device.waitForIdle()
                    }
                }
            }
            return found() ?: node
        }
        while (true) {
            waitFor(selector, 500)?.let { if (whole(it) == true) return it }
            settingsToTop()
            for (step in 0 until SETTINGS_SCROLLS) {
                found()?.let { return cleared(it) }
                if (!settingsScroll(forward = true)) break
            }
            found()?.let { return cleared(it) }
            if (SystemClock.uptimeMillis() > deadline) return requireVisible(selector, why, 1_000)
        }
    }

    protected fun settingsToTop() {
        repeat(SETTINGS_SCROLLS) { if (!settingsScroll(forward = false)) return }
    }

    protected fun settingsToBottom() {
        repeat(SETTINGS_SCROLLS) { if (!settingsScroll(forward = true)) return }
    }

    /**
     * Pages the open Settings sheet a step, false once it is at that end. The sheet animates a step, so the step waits
     * until the sheet's parts stand still on two readings in a row, at most a second: a reading taken mid-step sees rows
     * the next step carries past unread. The end is read from the sheet's offered actions, since a step's answer can say
     * no while the sheet still moves on.
     */
    private fun settingsScroll(forward: Boolean): Boolean {
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val page = settingsSheet() ?: return false
        if (page.actionList.none { it.id == action }) return false
        val before = settingsPlaces()
        page.performAction(action)
        val deadline = SystemClock.uptimeMillis() + SCROLL_SETTLE_MS
        var last = before
        var moved = false
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(SCROLL_READ_MS)
            val now = settingsPlaces()
            if (now != before) moved = true
            if (moved && now == last) break
            last = now
        }
        return true
    }

    /** Where the open Settings sheet's parts stand on screen, which changes while the sheet scrolls. */
    private fun settingsPlaces(): List<Int> {
        val page = settingsSheet() ?: return emptyList()
        val bounds = Rect()
        return (0 until page.childCount).mapNotNull { index -> page.getChild(index)?.let { it.getBoundsInScreen(bounds); bounds.top } }
    }

    protected fun settingsSheet(): AccessibilityNodeInfo? {
        val automation = instrumentation.uiAutomation
        return findSettings(automation.rootInActiveWindow) ?: automation.windows.firstNotNullOfOrNull { findSettings(it.root) }
    }

    /** How many windows show Settings: two while an activity made again for a new configuration replaces the old one. */
    protected fun settingsWindows(): Int = instrumentation.uiAutomation.windows.count { findSettings(it.root) != null }

    private fun findSettings(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        node ?: return null
        if (node.viewIdResourceName == "settings-sheet") return node
        for (index in 0 until node.childCount) findSettings(node.getChild(index))?.let { return it }
        return null
    }

    /**
     * A row of the open Filter sheet, scrolled to as a person scrolls down it. Only downward: a swipe down at the
     * sheet's top would drag the sheet closed.
     */
    protected fun sheetRow(selector: BySelector, why: String): UiObject2 {
        repeat(SHEET_SCROLLS) {
            waitFor(selector, 1_000)?.let { return it }
            scrollSheet()
        }
        return requireVisible(selector, why)
    }

    /**
     * Moves the open Filter sheet a step down its rows, as a person's quick swipe up does: it first raises a half-open
     * sheet, then scrolls its rows. A fling, since Material's half-open sheet settles back after a drag that stops
     * short of halfway before it lets go, and UiAutomator's scroll is such a drag. The swipe starts a quarter of the
     * sheet above its bottom edge: from UiAutomator's default tenth, a small screen's sheet starts it in the system's
     * gesture strip, which sends the app to the launcher.
     */
    protected fun scrollSheet() {
        waitFor(By.res("filter-sheet"), 1_000)?.apply { setGestureMarginPercentage(0.25f) }?.fling(Direction.DOWN)
    }

    companion object {
        const val PACKAGE = "com.getinfinitary.app"
        const val WAIT_MS = 10_000L
        const val REACH_MS = 20_000L
        /** The phone says Out of reach only after the 20-second grace, so a wait for it allows 35, as the iPhone's does. */
        const val OUT_OF_REACH_MS = 35_000L
        const val LAUNCH_MS = 20_000L
        private const val MOST_CARDS = 12
        /** Narrower than any card page the stage shows, on the smallest emulator turned upright, and wider than a neighbour's sliver. */
        private const val MIN_PAGE_PX = 200
        const val SHEET_SCROLLS = 6
        const val SETTINGS_SCROLLS = 20
        const val SETTINGS_NUDGES = 4
        /** The longest a step of the Settings sheet is waited for; a refused step moves nothing and waits it all. */
        private const val SCROLL_SETTLE_MS = 1_000L
        /** How far apart the sheet's places are read while a step settles: under a frame would read one frame twice. */
        private const val SCROLL_READ_MS = 50L
        /** The longest a turn of the row is waited for; on a busy emulator a turn takes about a second. */
        private const val TURN_MS = 5_000L
        private const val CONTROL_BUDGET_MS = 60_000
        private const val DUMP_LIMIT = 8_000
    }
}
