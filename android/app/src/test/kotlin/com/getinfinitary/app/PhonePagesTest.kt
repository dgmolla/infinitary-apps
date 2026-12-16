package com.getinfinitary.app

import com.getinfinitary.app.PhonePages.Choices
import com.getinfinitary.app.PhonePages.Pages
import com.getinfinitary.app.PhonePages.Placement
import com.getinfinitary.app.PhonePages.Room
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The bounded check of the tablet's and the foldable's layout rules (the goal for Android tablets and foldables, after the
 * iPad's and the iPhone Duo's layouts in docs/ios.md). It walks every case up to its bound on the real `PhonePages.place`:
 * each window size in [SIZES] both ways, no fold, a fold down the middle or across it (a line or a 20 dp hinge, flat or half
 * folded), Split at the fold on and off, every panel, card, record and maximize choice, each keyboard state, no keyboard and
 * a keyboard of 300 dp, and a short and a tall message box.
 */
class PhonePagesTest {
    private val bar = 64f

    /** Window widths and heights in dp: phones, split screen, the foldable's inner screen and tablets, either side of 600 and 480. */
    private val sizes = listOf(320f, 360f, 412f, 479f, 480f, 599f, 600f, 673f, 700f, 841f, 884f, 1024f, 1280f)

    private data class Case(val room: Room, val choices: Choices, val keyboard: Float, val composer: Float)

    private fun folds(w: Float, h: Float): List<List<PhoneFold>> {
        val content = h - bar
        val out = mutableListOf<List<PhoneFold>>(emptyList())
        for (hinge in listOf(0f, 20f)) for (half in listOf(false, true)) {
            out += listOf(PhoneFold(PageRect(w / 2 - hinge / 2, 0f, w / 2 + hinge / 2, content), half))
            out += listOf(PhoneFold(PageRect(0f, h / 2 - bar - hinge / 2, w, h / 2 - bar + hinge / 2), half))
        }
        return out
    }

    private fun cases(): Sequence<Case> = sequence {
        val flags = listOf(false, true)
        for (w in sizes) for (h in sizes) for (folds in folds(w, h)) {
            val room = Room(w, h, w, h - bar, folds)
            for (split in flags) for (shown in listOf(null, false, true)) for (max in flags) for (card in flags) for (record in flags)
                for (typing in flags) for (panelTyping in flags) {
                    if (typing && panelTyping) continue
                    val choices = Choices(split, shown, max, card, record, typing, panelTyping)
                    for (keyboard in if (typing || panelTyping) listOf(0f, 300f) else listOf(0f)) for (composer in listOf(56f, 400f))
                        yield(Case(room, choices, keyboard, composer))
                }
        }
    }

    private fun place(case: Case): Placement = PhonePages.place(case.room, case.choices, case.keyboard) { case.composer }

    private fun walk(rule: (Case, Placement) -> String?) {
        var count = 0
        for (case in cases()) {
            count++
            rule(case, place(case))?.let { throw AssertionError("$it\n  in $case") }
        }
        // 13 by 13 sizes, 9 fold shapes, 48 choices of split, panels, maximize, card and record, 5 keyboard states, 2 message boxes.
        assertEquals("the bound walks every case", 13 * 13 * 9 * 48 * 5 * 2, count)
    }

    private fun visible(p: Placement): List<Pair<String, PageRect>> = buildList {
        p.panel?.takeIf { !p.panelWaits }?.let { add("panel" to it) }
        p.divider?.let { add("divider" to it) }
        p.stage?.takeIf { !p.homeWaits }?.let { add("stage" to it) }
        p.composer?.takeIf { !p.homeWaits }?.let { add("message box" to it) }
    }.filter { it.second.width > 0f && it.second.height > 0f }

    private fun overlaps(a: PageRect, b: PageRect) = a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /**
     * The window's room decides: a fold across a regular window puts the card above it, else a regular window wider than
     * tall or open like a book past the sidebar's share shows the sidebar beside Home, and with Split at the fold off a fold
     * changes nothing.
     */
    @Test
    fun theWindowsRoomDecidesTheLayout() = walk { case, p ->
        val (w, h) = case.room.windowWidth to case.room.windowHeight
        val regular = w >= 600f && h >= 480f
        val heeded = if (case.choices.split) case.room.folds.map { it.bounds } else emptyList()
        val across = regular && heeded.any { it.width > it.height }
        // Each page a fold down the window leaves is at least a compact phone's 320 dp column.
        val book = heeded.any { it.height > it.width && it.left >= 320f && case.room.width - it.right >= 320f }
        val beside = !across && regular && (w > h || book)
        val unfolded = PhonePages.place(case.room.copy(folds = emptyList()), case.choices, case.keyboard) { case.composer }
        when {
            beside != (p.pages is Pages.Beside) -> "a window $w by $h got ${p.pages}"
            across != (p.pages is Pages.PanelBelow || p.pages is Pages.Typing || p.pages is Pages.PanelTyping) -> "a fold across a window $w by $h got ${p.pages}"
            !case.choices.split && p != unfolded -> "Split at the fold off still heeded the fold: $p, not $unfolded"
            else -> null
        }
    }

    /** Open like a book with Split at the fold on, the sidebar reaches the fold and the card sits beyond it. */
    @Test
    fun openLikeABookTheSidebarReachesTheFoldAndTheCardSitsBeyondIt() = walk { case, p ->
        // A fold leaving each page a compact phone's 320 dp column: one nearer an edge leaves the sidebar its own share.
        val fold = case.room.folds.singleOrNull()?.bounds?.takeIf { (it.runsDown || (it.width == 0f && it.height > 0f)) && it.left >= 320f && case.room.width - it.right >= 320f }
        if (fold == null || !case.choices.split || p.pages !is Pages.Beside || p.folded || p.maximized) return@walk null
        val panel = p.panel ?: return@walk "no panel beside Home"
        val stage = p.stage!!
        when {
            panel.right != fold.left -> "the sidebar ends at ${panel.right}, not at the fold's ${fold.left}"
            stage.left < fold.right -> "the card's stage starts at ${stage.left}, on the fold ending at ${fold.right}"
            else -> null
        }
    }

    /** Open on its side or half folded, the card is above the fold and the panel with the message box below it. */
    @Test
    fun aFoldAcrossPutsTheCardAboveAndThePanelAndMessageBoxBelow() = walk { case, p ->
        val pages = p.pages as? Pages.PanelBelow ?: return@walk null
        if (p.maximized || p.folded) return@walk null
        val fold = pages.fold
        val stage = p.stage!!
        when {
            stage.bottom > fold.top -> "the card's stage reaches ${stage.bottom}, past the fold at ${fold.top}"
            p.panel == null || p.panel.top < fold.bottom -> "the panel ${p.panel} is not below the fold at ${fold.bottom}"
            p.composer!!.top < fold.bottom -> "the message box ${p.composer} is not below the fold at ${fold.bottom}"
            else -> null
        }
    }

    /** In every pose the parts that show never overlap, stay inside the room above the keyboard, and the message box stands on it. */
    @Test
    fun theShownPartsNeverOverlapAndStayAboveTheKeyboard() = walk { case, p ->
        val foot = case.room.height - case.keyboard
        val parts = visible(p)
        parts.firstOrNull { (_, r) -> r.left < 0f || r.top < 0f || r.right > case.room.width || r.bottom > foot }?.let { (name, r) ->
            return@walk "the $name $r leaves the room ${case.room.width} by $foot"
        }
        for (i in parts.indices) for (j in i + 1 until parts.size) {
            if (overlaps(parts[i].second, parts[j].second)) return@walk "the ${parts[i].first} ${parts[i].second} overlaps the ${parts[j].first} ${parts[j].second}"
        }
        val box = p.composer?.takeIf { !p.homeWaits && case.room.height > case.keyboard }
        if (box != null && box.bottom != foot) "the message box ends at ${box.bottom}, not on the keyboard at $foot" else null
    }

    /** No shown part crosses a fold the layout heeds while the panel shares the window, so no card or text sits in the hinge. */
    @Test
    fun noShownPartCrossesAHeededFold() = walk { case, p ->
        if (!case.choices.split || p.folded || p.maximized) return@walk null
        val heeded = case.room.folds.map { it.bounds }.filter { fold ->
            when (p.pages) {
                is Pages.Beside -> (p.pages as Pages.Beside).reachesFold && fold.left == (p.pages as Pages.Beside).sidebar
                is Pages.PanelBelow, is Pages.Typing -> fold.runsAcross
                else -> false
            }
        }
        for (fold in heeded) for ((name, r) in visible(p)) {
            // The divider is the line between the pages; the message box rides the keyboard while Home types and grows
            // upward with a tall draft, as the iPhone's does.
            if (name == "divider" || (name == "message box" && p.pages is Pages.Typing)) continue
            if (overlaps(r, fold) || (fold.width == 0f && r.left < fold.left && r.right > fold.left && r.top < fold.bottom && r.bottom > fold.top) ||
                (fold.height == 0f && r.top < fold.top && r.bottom > fold.top && r.left < fold.right && r.right > fold.left)) {
                return@walk "the $name $r crosses the fold $fold"
            }
        }
        null
    }

    /**
     * One layout places every pose: Home's stage always keeps a place, shown or waiting, and so does the message box unless the
     * card is maximized, so a fold, a turn or a resize moves them and never makes them again. Maximize needs a panel beside Home.
     */
    @Test
    fun homeKeepsItsPlaceInEveryPose() = walk { case, p ->
        when {
            p.stage == null -> "Home's stage has no place"
            !p.maximized && p.composer == null -> "the message box has no place"
            p.maximized && p.pages is Pages.Column -> "a card maximized with no panel beside Home"
            p.maximized != (case.choices.maximized && PhonePages.maximized(p.pages, case.choices)) -> "maximize is ${p.maximized} for ${case.choices}"
            else -> null
        }
    }

    @Test
    fun aTabletsBookOpenAndFoldAcrossPlaceAsTypedHere() {
        // The foldable's inner screen open like a book: 841 by 701 with its fold a line at 420.5.
        val book = Room(841f, 701f, 841f, 637f, listOf(PhoneFold(PageRect(420.5f, 0f, 420.5f, 637f), halfOpened = false)))
        val open = PhonePages.place(book, Choices(), 0f) { 56f }
        assertEquals(Pages.Beside(420.5f, 421.5f, reachesFold = true), open.pages)
        assertEquals(PageRect(0f, 581f, 420.5f, 637f), open.composer)
        // Half folded upright: 673 by 841, the fold across at 356.
        val half = Room(673f, 841f, 673f, 777f, listOf(PhoneFold(PageRect(0f, 356f, 673f, 356f), halfOpened = true)))
        val below = PhonePages.place(half, Choices(), 0f) { 56f }
        assertEquals(PageRect(0f, 0f, 673f, 356f), below.stage)
        assertEquals(PageRect(0f, 721f, 673f, 777f), below.composer)
    }
}
