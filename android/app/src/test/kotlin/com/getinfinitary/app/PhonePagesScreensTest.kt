package com.getinfinitary.app

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.getinfinitary.kit.StandInComputer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The goal for Android tablets and foldables pictures Home with the hero card in each size and fold the layout meets, in
 * light, dark and Arabic: a phone, a tablet on its side and upright, a foldable closed, open like a book with the panel
 * folded and shown, and half folded on its side. Each picture also reads where the sidebar and the card stand, so it
 * fails when the layout picks another pose. The pictures go into `build/outputs/roborazzi` as `pages-<pose>-<look>.png`.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [35])
class PhonePagesScreensTest(private val pose: Pose, private val look: String) : PhoneScreenFixture() {
    /** A window in dp at density 2 (xhdpi), and its fold, if any, in its pixels. */
    enum class Pose(val widthDp: Int, val heightDp: Int, val fold: WindowFold? = null, val panelsShown: Boolean? = null) {
        Phone(411, 891),
        TabletOnItsSide(1280, 800),
        TabletUpright(800, 1280),
        // The 7.6 inch foldable closed is a phone; open it is 841 by 701 dp, its fold a line down the middle.
        FoldableClosed(411, 891),
        BookPanelsFolded(841, 701, WindowFold(Rect(841f, 0f, 841f, 1402f), halfOpened = false)),
        BookPanelsShown(841, 701, WindowFold(Rect(841f, 0f, 841f, 1402f), halfOpened = false), panelsShown = true),
        // The emulator's 7.6 inch foldable opens taller than wide, 673 by 841 dp, as a Galaxy Z Fold does; turned and half
        // folded like a laptop it is 841 by 673 with its fold across.
        BookUprightPanelsShown(673, 841, WindowFold(Rect(673f, 0f, 673f, 1682f), halfOpened = false), panelsShown = true),
        HalfFoldedOnItsSide(841, 673, WindowFold(Rect(0f, 673f, 1682f, 673f), halfOpened = true)),
    }

    @Test fun homeTakesThePosesLayout() {
        val qualifiers = buildString {
            if (look == "arabic") append("ar-")
            append("w${pose.widthDp}dp-h${pose.heightDp}dp")
            if (look == "dark") append("-night")
            append("-xhdpi")
        }
        RuntimeEnvironment.setQualifiers(qualifiers)
        val prefs = PhoneFoldPrefs(MemorySaved()).apply { pose.panelsShown?.let(::panels) }
        inReach(StandInComputer(), dark = look == "dark", folds = listOfNotNull(pose.fold), foldPrefs = prefs)
        compose.waitForIdle()
        val sidebar = bounds("phone-sidebar")
        val card = bounds(hasTestTag("card-title") and hasText(HERO))
        when (pose) {
            Pose.Phone, Pose.FoldableClosed, Pose.TabletUpright -> assertEquals("one column with the strip", null, sidebar)
            Pose.TabletOnItsSide -> assertEquals("a tablet's sidebar keeps its share", PhonePages.SIDEBAR, sidebar!!.width.value, 1f)
            Pose.BookPanelsFolded -> assertEquals("a card folds the open foldable's panel", null, sidebar)
            Pose.BookPanelsShown, Pose.BookUprightPanelsShown -> {
                // The fold's line stands at half the width; Arabic mirrors the pages, so the sidebar reaches it from the right.
                val fold = pose.widthDp / 2f
                val edge = if (look == "arabic") sidebar!!.left.value else sidebar!!.right.value
                assertEquals("the sidebar reaches the fold", fold, edge, 1f)
                assertTrue("the card sits beyond the fold: $card", if (look == "arabic") card!!.right.value <= fold else card!!.left.value >= fold)
            }
            Pose.HalfFoldedOnItsSide -> {
                assertTrue("the card stays above the fold: $card", card!!.bottom.value <= sidebar!!.top.value)
                assertTrue("the panel is below the fold: $sidebar", sidebar.top.value >= pose.heightDp / 2f - TOP_BAR)
            }
        }
        picture("pages-${pose.name.kebab()}-$look")
    }

    private fun bounds(tag: String): DpRect? = bounds(hasTestTag(tag))

    private fun bounds(matcher: SemanticsMatcher): DpRect? = runCatching {
        val box = compose.onNode(matcher, useUnmergedTree = true).getBoundsInRoot()
        DpRect(box.left, box.top, box.right, box.bottom)
    }.getOrNull()

    data class DpRect(val left: Dp, val top: Dp, val right: Dp, val bottom: Dp) {
        val width: Dp get() = right - left
    }

    private fun String.kebab() = replace(Regex("([a-z])([A-Z])"), "$1-$2").lowercase()

    companion object {
        /** The bar above the content, whose space the fold's place in the window includes. */
        private const val TOP_BAR = 64f
        /** The Home fixture's shown card. */
        private const val HERO = "Chart the northern entrance"

        @JvmStatic
        @Parameters(name = "{0}-{1}")
        fun cases(): List<Array<Any>> = Pose.entries.flatMap { pose -> listOf("light", "dark", "arabic").map { arrayOf(pose, it) } }
    }
}
