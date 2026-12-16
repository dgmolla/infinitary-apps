package com.getinfinitary.app

import kotlin.math.max
import kotlin.math.min

/**
 * A rectangle in dp. Folds, the layout's room and every part it places use one space: the workspace's content, the area
 * under the bar and the lines beneath it.
 */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    /** A fold that runs down the window, as an open book's does; a fold with no width or height still has its line. */
    val runsDown: Boolean get() = height > width
    val runsAcross: Boolean get() = width > height
}

/** One fold Jetpack WindowManager reports, in the content's space: its line or hinge, and whether it is half folded. */
data class PhoneFold(val bounds: PageRect, val halfOpened: Boolean)

/**
 * The tablet's and the foldable's layout, the iPhone's `PhoneLayout.Pages` and `PhonePagesLayout` (docs/ios.md, "Native shell
 * and component ownership"). Pure, so the bounded check in `PhonePagesTest` walks every pose and size the app can meet.
 * The window's room decides, never the kind of device: a phone, a tablet and a foldable meet the same rules.
 */
object PhonePages {
    /** The sidebar's share of a wide window, as the Android app has always drawn it. */
    const val SIDEBAR = 380f
    /** The stage's gutters either side of a card. */
    const val GUTTER = 16f
    /** The widest a card reads at, as the card row has always kept it: the Mac's 560 column. */
    const val CARD_WIDTH = 560f
    /** The narrowest page a fold may leave on either side for the sidebar to reach it: a compact phone's column. */
    const val FOLD_PAGE = 320f
    /** The line between the sidebar and the stage. */
    const val DIVIDER = 1f

    /** Where Home's parts stand. */
    sealed interface Pages {
        /** One column with the strip: a phone, a closed foldable, an upright tablet and split screen. */
        data object Column : Pages
        /** The sidebar beside Home: a tablet on its side and a foldable open like a book. `stage` is where Home starts. */
        data class Beside(val sidebar: Float, val stage: Float, val reachesFold: Boolean) : Pages
        /** A fold across the window, open on its side or half folded: the card above it, the panel and message box below. */
        data class PanelBelow(val fold: PageRect) : Pages
        /** Typing on Home at a fold across the window: the card above the fold, the message box over the keyboard. */
        data class Typing(val fold: PageRect) : Pages
        /** A panel's own field types at a fold across the window: the panel takes the page above it, Home waits hidden. */
        data class PanelTyping(val fold: PageRect) : Pages
    }

    /** What the window says: its size in dp, the content's height without the keyboard, and the folds in the content's space. */
    data class Room(val windowWidth: Float, val windowHeight: Float, val width: Float, val height: Float, val folds: List<PhoneFold>) {
        /**
         * The room read from its trailing edge, for a right-to-left language: the layout places the sidebar from the
         * leading edge and Compose mirrors each part back, so a fold off the middle still meets the sidebar's edge.
         */
        fun mirrored(): Room = copy(folds = folds.map { fold ->
            fold.copy(bounds = fold.bounds.copy(left = width - fold.bounds.right, right = width - fold.bounds.left))
        })
    }

    /** The layout's own choices and state. */
    data class Choices(
        val split: Boolean = true,
        /** The person's Fold panels or Show panels; null has the layout decide. */
        val panelsShown: Boolean? = null,
        val maximized: Boolean = false,
        val cardShown: Boolean = false,
        /** A task's record shows in the panel's place, which keeps the panel shown. */
        val recordShown: Boolean = false,
        /** The keyboard is up for Home: the message box, a card's reply or a text box in a card. */
        val typing: Boolean = false,
        /** The keyboard is up for a panel's own field: Tasks' search, a record's steer box or a panel's page. */
        val panelTyping: Boolean = false,
    )

    /** The sidebar stands beside Home where the window is regular both ways and wider than tall. */
    fun wide(width: Float, height: Float): Boolean = PhoneLayout.wide(width.toInt(), height.toInt())

    /** The folds the layout heeds: all while Split at the fold is on, none while it is off. */
    fun heeded(folds: List<PhoneFold>, split: Boolean): List<PhoneFold> = if (split) folds else emptyList()

    /**
     * Where the page left of a fold running down the window ends, when the fold leaves each page a phone's column; the
     * sidebar then reaches it, so it fills the page left of the fold and Home the page right of it. A fold nearer an edge
     * would leave one page too narrow for either, so the layout keeps the sidebar's own share there.
     */
    fun foldPage(width: Float, folds: List<PhoneFold>): PhoneFold? =
        folds.filter { it.bounds.runsDown && it.bounds.left >= FOLD_PAGE && width - it.bounds.right >= FOLD_PAGE }.minByOrNull { it.bounds.left }

    /** A window regular both ways, as a tablet's or an open foldable's is in any pose. */
    fun regular(room: Room): Boolean = room.windowWidth >= PhoneLayout.REGULAR_WIDTH && room.windowHeight >= PhoneLayout.REGULAR_HEIGHT

    /** The fold across a regular window, inside the content's height; none elsewhere. */
    fun across(room: Room, folds: List<PhoneFold>): PageRect? {
        if (!regular(room)) return null
        return folds.map { it.bounds }.filter { it.runsAcross && it.top > 0 && it.bottom < room.height }.minByOrNull { it.top }
    }

    /**
     * A fold across a regular window puts the card above it and the panel below, whatever the window's shape: a book-style
     * foldable on its side or half folded like a laptop. Else a regular window wider than tall, or one whose fold runs down
     * it leaving each page a phone's column, as an open foldable's does even where its inner screen is taller than wide, shows the
     * sidebar beside Home. Every other window is one column.
     */
    fun pages(room: Room, choices: Choices): Pages {
        val folds = heeded(room.folds, choices.split)
        val fold = across(room, folds)
        val page = foldPage(room.width, folds)
        if (fold == null && (wide(room.windowWidth, room.windowHeight) || (regular(room) && page != null))) {
            // A fold reported as a line has no width, so the stage starts past the divider drawn on it.
            return if (page != null) Pages.Beside(page.bounds.left, max(page.bounds.right, page.bounds.left + DIVIDER), reachesFold = true)
            else Pages.Beside(min(SIDEBAR, room.width), min(SIDEBAR, room.width) + DIVIDER, reachesFold = false)
        }
        if (fold == null) return Pages.Column
        return when {
            choices.typing -> Pages.Typing(fold)
            choices.panelTyping -> Pages.PanelTyping(fold)
            else -> Pages.PanelBelow(fold)
        }
    }

    /** Whether a panel can share the window with Home in these pages. */
    fun sidebar(pages: Pages): Boolean = pages !is Pages.Column

    /**
     * Whether the panel folds away: the person's choice where they made one; else, with a card up, a flat foldable whose fold
     * the layout heeds folds it, and a tablet folds it only when the stage beside it cannot fit the card. Half folded, the
     * panel keeps its page, as the iPhone Duo's does. With no card, while a record shows in its place or while a panel's
     * field types, it shows.
     */
    fun panelsFolded(pages: Pages, room: Room, choices: Choices): Boolean {
        if (!choices.cardShown || choices.recordShown || pages is Pages.PanelTyping || pages is Pages.Typing || pages is Pages.Column) return false
        choices.panelsShown?.let { return !it }
        val heeded = heeded(room.folds, choices.split)
        val heeds = heeded.isNotEmpty() && heeded.none { it.halfOpened }
        return when (pages) {
            is Pages.Beside -> heeds || room.width - pages.stage - 2 * GUTTER < CARD_WIDTH
            else -> heeds
        }
    }

    /** Fold panels or Show panels shows where a panel shares the window and a card is up, and the card is not maximized. */
    fun panelsButton(pages: Pages, choices: Choices): Boolean =
        (pages is Pages.Beside || pages is Pages.PanelBelow) && choices.cardShown && !maximized(pages, choices)

    /**
     * Maximize card, as on the Mac: the card takes the window wherever a panel shares it with Home, while a card shows and
     * the choice is on. A record in the panel's place, or Home waiting while a panel's field types, keeps the split.
     */
    fun maximized(pages: Pages, choices: Choices): Boolean =
        choices.maximized && choices.cardShown && !choices.recordShown && pages !is Pages.Column && pages !is Pages.PanelTyping

    /** Open like a book with the panel shown, the message box sits at the foot of the sidebar's page. */
    fun composerUnderPanel(pages: Pages, folded: Boolean): Boolean = pages is Pages.Beside && pages.reachesFold && !folded

    /** Whether a task's record opens in the panel's place: everywhere a panel shares the window. */
    fun recordInPlace(pages: Pages): Boolean = sidebar(pages)

    /** What Home's column keeps clear of folds running down it: the wider side of each fold within `width` from `x`. */
    fun keepOff(folds: List<PhoneFold>, x: Float, width: Float): Pair<Float, Float> {
        var leading = 0f
        var trailing = 0f
        for (fold in folds) {
            val box = fold.bounds
            if (!box.runsDown || box.right <= x || box.left >= x + width) continue
            val left = box.left - x
            val right = box.right - x
            if (width - right >= left) leading = max(leading, right) else trailing = max(trailing, width - left)
        }
        return leading to trailing
    }

    /** Where each part stands; a part with no frame waits, mounted and hidden, so its state stays. */
    data class Placement(
        val pages: Pages,
        val panel: PageRect?,
        val divider: PageRect?,
        val stage: PageRect?,
        val composer: PageRect?,
        /** Home's card and message box wait hidden under the keyboard while a panel's field types. */
        val homeWaits: Boolean,
        /** The panel waits hidden under the keyboard while Home types at a fold across the window. */
        val panelWaits: Boolean,
        val folded: Boolean,
        val maximized: Boolean,
        /** The widest the card row reads at: the Mac's column, or the stage's width when maximized. */
        val cardWidth: Float,
    )

    /**
     * Places the panel, the stage and the message box in the content's `width` by `height`, the keyboard's `keyboard` dp
     * taken from its foot, for a message box `composer(width)` tall. Every pose goes through here, so a turn or a fold moves
     * the parts without making them again.
     */
    fun place(room: Room, choices: Choices, keyboard: Float, pages: Pages = pages(room, choices), composer: (Float) -> Float): Placement {
        val folded = panelsFolded(pages, room, choices)
        val maximized = maximized(pages, choices)
        val width = room.width
        val height = max(0f, room.height - keyboard)
        val folds = if (folded) emptyList() else heeded(room.folds, choices.split)
        fun column(x: Float, top: Float, w: Float, h: Float): Pair<PageRect, PageRect> {
            val (lead, trail) = keepOff(folds, x, w)
            val from = x + lead
            val span = max(0f, w - lead - trail)
            val foot = min(composer(span), h)
            val stageWidth = if (folded) min(span, CARD_WIDTH + 2 * GUTTER) else span
            val stageLeft = from + (span - stageWidth) / 2
            return PageRect(stageLeft, top, stageLeft + stageWidth, top + h - foot) to PageRect(from, top + h - foot, from + span, top + h)
        }
        var panel: PageRect? = null
        var divider: PageRect? = null
        var stage: PageRect
        var box: PageRect
        var waits = false
        when {
            pages is Pages.Column || (folded && pages !is Pages.Typing && pages !is Pages.PanelTyping) -> {
                val (s, c) = column(0f, 0f, width, height)
                stage = s; box = c
            }
            pages is Pages.Beside && composerUnderPanel(pages, folded) -> {
                val foot = min(composer(pages.sidebar), height)
                panel = PageRect(0f, 0f, pages.sidebar, height - foot)
                box = PageRect(0f, height - foot, pages.sidebar, height)
                divider = PageRect(pages.sidebar, 0f, pages.sidebar + DIVIDER, height)
                stage = PageRect(pages.stage, 0f, width, height)
            }
            pages is Pages.Beside -> {
                panel = PageRect(0f, 0f, pages.sidebar, height)
                divider = PageRect(pages.sidebar, 0f, pages.sidebar + DIVIDER, height)
                val (s, c) = column(pages.stage, 0f, max(0f, width - pages.stage), height)
                stage = s; box = c
            }
            pages is Pages.PanelBelow -> {
                val foot = min(composer(width), max(0f, height - pages.fold.bottom))
                stage = PageRect(0f, 0f, width, min(pages.fold.top, height))
                panel = PageRect(0f, min(pages.fold.bottom, height), width, max(min(pages.fold.bottom, height), height - foot))
                box = PageRect(0f, height - foot, width, height)
            }
            pages is Pages.Typing -> {
                // The message box rides over the keyboard and grows upward with its draft; the card keeps the page above
                // the fold, ending where the box begins once a tall draft reaches it. The panel waits under the keyboard at
                // its own page's size, so none of it shows between the fold and the keyboard.
                val foot = min(composer(width), height)
                box = PageRect(0f, height - foot, width, height)
                stage = PageRect(0f, 0f, width, max(0f, min(pages.fold.top, height - foot)))
                panel = PageRect(0f, pages.fold.bottom, width, max(pages.fold.bottom, room.height))
            }
            else -> {
                val fold = (pages as Pages.PanelTyping).fold
                // The panel takes the page above the fold, no taller than the room above the keyboard; Home waits on the
                // page below at its own size, hidden, so the card keeps its shape for when it comes back.
                panel = PageRect(0f, 0f, width, min(fold.top, height))
                val (s, c) = column(0f, fold.bottom, width, fold.top)
                stage = s; box = c
                waits = true
            }
        }
        if (maximized) {
            stage = PageRect(0f, 0f, width, height)
            return Placement(pages, panel = null, divider = null, stage = stage, composer = null, homeWaits = false, panelWaits = false, folded = folded,
                maximized = true, cardWidth = max(0f, width - 2 * GUTTER))
        }
        if (folded && pages !is Pages.Typing && pages !is Pages.PanelTyping) { panel = null; divider = null }
        return Placement(pages, panel, divider, stage, box, waits, panelWaits = pages is Pages.Typing, folded, maximized = false, cardWidth = CARD_WIDTH)
    }
}
