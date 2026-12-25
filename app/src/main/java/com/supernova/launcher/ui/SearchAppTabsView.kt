package com.supernova.launcher.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.isVisible
import com.supernova.launcher.R
import kotlin.math.abs

// The empty WINDOW search card's apps (#590): a strip of the Frequent,
// Recent and New/Updated tabs, the picked one underlined, over two rows of
// the picked tab's apps. A tap on a tab or a sideways swipe over the rows
// picks another, as in the reference launcher. The rows are a page that
// follows the finger, the next tab's page alongside it, as a pager's, and
// the line under the tabs goes as far toward the next tab as its page has
// come in; let go far or fast enough and the next page slides the rest of
// the way in, else both spring back. The rows keep their height when a tab has fewer apps, so
// the card doesn't jump between tabs.
class SearchAppTabsView(context: Context) : LinearLayout(context) {

    // A tab picked by a tap or a swipe.
    var onPick: (SearchAppTab) -> Unit = {}

    // How long a slide takes, from its base length (the Animations speed);
    // null with animations off, when a tab just swaps in.
    var slideDuration: ((Long) -> Long)? = null

    private val tabs = SearchAppTab.entries
    private val labels: List<TextView>
    private val strip = LinearLayout(context).apply { orientation = HORIZONTAL }
    // The one line under the tabs, a tab wide, in a row as wide as the strip.
    private val line = TabLine(context)
    private val lineRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        weightSum = SearchAppTab.entries.size.toFloat()
    }
    // The picked tab's page, and the one a swipe or tap brings in beside it.
    private val front = TabPage(context)
    private val peek = TabPage(context)
    private var selected = SearchAppTab.RECENT
    // A tab's apps, as the last bind gave them, and how its cells look.
    private var entries: (SearchAppTab) -> List<FrequentAppsRowView.Entry> = { emptyList() }
    private var look: TabPage.Look? = null
    // The tab a slide is taking the card to, until its bind arrives, and
    // whether a slide (to it, or a spring back) is running.
    private var pending: SearchAppTab? = null
    private var sliding = false
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity * FLING_FACTOR
    private var downX = 0f
    private var downY = 0f
    private var swiping = false
    // Where the drag took hold, and where the page was then, so it moves
    // on from under the finger rather than jumping.
    private var dragStartX = 0f
    private var dragBase = 0f
    private var velocity: VelocityTracker? = null

    init {
        orientation = VERTICAL
        val built = tabs.map { tab ->
            tabCell(tab) { if (tab != selected && pending == null && !swiping) go(tab) }
        }
        labels = built.map { it.first }
        built.forEach { (_, cell) -> strip.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)) }
        addView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        lineRow.addView(line, LayoutParams(0, dp(UNDERLINE_DP), 1f))
        addView(lineRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // Its width is known only once laid out.
        line.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncLine() }
        // The pages share one place; the one beside is clipped off the card.
        val deck = FrameLayout(context)
        peek.visibility = INVISIBLE
        listOf(front, peek).forEach {
            deck.addView(it, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(deck, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // entries: a tab's apps, up to two rows of `columns`; asked for only
    // when that tab shows.
    @Suppress("LongParameterList")
    fun bind(
        tab: SearchAppTab,
        entries: (SearchAppTab) -> List<FrequentAppsRowView.Entry>,
        columns: Int,
        textColor: Int,
        accent: Int,
        sidePaddingDp: Int,
        look: FrequentAppsRowView.CellLook?
    ) {
        selected = tab
        this.entries = entries
        val shown = TabPage.Look(columns, textColor, sidePaddingDp, look)
        this.look = shown
        val side = dp(sidePaddingDp)
        strip.setPadding(side, 0, side, 0)
        lineRow.setPadding(side, 0, side, 0)
        line.setBackgroundColor(accent)
        tabs.forEachIndexed { index, each ->
            val on = each == tab
            labels[index].setTextColor(if (on) textColor else (DIM_ALPHA shl ALPHA_SHIFT) or (textColor and RGB))
            labels[index].isSelected = on
        }
        front.fill(entries(tab), shown)
        // A bind mid-drag, or one for another tab while a slide is under
        // way, leaves the pages where they are; any other puts the picked
        // tab's page in place and the other away.
        if (!swiping && !(sliding && pending != tab)) {
            pending = null
            sliding = false
            listOf(front, peek).forEach { it.animate().cancel() }
            front.translationX = 0f
            peek.translationX = 0f
            peek.visibility = INVISIBLE
            peek.tab = null
        }
        syncLine()
    }

    // The line under the picked tab, as far toward the tab coming in as
    // that tab's page has come.
    private fun syncLine() {
        val coming = peek.tab.takeIf { peek.isVisible }
        val progress = if (width == 0) 0f else (abs(front.translationX) / width).coerceAtMost(1f)
        line.follow(selected.ordinal, coming?.ordinal, progress)
    }

    // Both pages at `x`, the picked tab's offset: the one beside, if any,
    // a width off to the side it comes in from.
    private fun place(x: Float, beside: SearchAppTab?) {
        front.translationX = x
        if (beside == null || width == 0) {
            peek.visibility = INVISIBLE
            syncLine()
            return
        }
        if (peek.tab != beside) look?.let { peek.fill(entries(beside), it) }
        peek.tab = beside
        peek.visibility = VISIBLE
        val fromRight = beside.ordinal > selected.ordinal
        peek.translationX = x + if (fromRight) width else -width
        syncLine()
    }

    // The pages slide to `x` from where they are, then `done`; at once with
    // animations off.
    private fun slideTo(x: Float, baseMs: Long, done: () -> Unit) {
        val duration = slideDuration
        val shift = x - front.translationX
        listOf(front, peek).forEach { it.animate().cancel() }
        if (duration == null || width == 0) {
            done()
            return
        }
        sliding = true
        var left = 2
        listOf(front, peek).forEach { page ->
            page.animate().translationX(page.translationX + shift)
                .setDuration(duration(baseMs))
                .setInterpolator(Motion.OUT)
                .setUpdateListener { syncLine() }
                .withEndAction {
                    if (--left == 0) {
                        sliding = false
                        done()
                    }
                }
                .start()
        }
    }

    // The next tab's page slides in over the rest of the way, the picked
    // one out the other side; the pick follows, and its bind settles them.
    private fun go(to: SearchAppTab) {
        if (front.translationX == 0f) place(0f, to)
        pending = to
        val exitTo = if (to.ordinal > selected.ordinal) -width.toFloat() else width.toFloat()
        slideTo(exitTo, SLIDE_MS) { onPick(to) }
    }

    // A sideways drag over the rows is the swipe to the next tab; the cells
    // under it get a cancel instead of a tap.
    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                swiping = false
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
                velocity?.addMovement(ev)
            }
            MotionEvent.ACTION_MOVE -> if (!swiping) takeSwipe(ev)
        }
        return swiping
    }

    // A move far enough sideways, and more sideways than down, is a swipe;
    // not while a tab change is sliding in.
    private fun takeSwipe(ev: MotionEvent) {
        velocity?.addMovement(ev)
        val dx = abs(ev.x - downX)
        if (pending != null || dx <= slop || dx <= abs(ev.y - downY)) return
        swiping = true
        dragStartX = ev.x
        // A spring back still running is taken where it is.
        listOf(front, peek).forEach { it.animate().cancel() }
        sliding = false
        dragBase = front.translationX
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    // Down on blank space is kept too, so a swipe can start there.
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) velocity?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> if (swiping) {
                val x = dragBase + ev.x - dragStartX
                val next = selected.besideFor(x)
                // Past the first or last tab, only a short stretch that
                // tells there is nothing further.
                place(if (next != null) x else x * EDGE_RESISTANCE, next)
            } else {
                takeSwipe(ev)
            }
            MotionEvent.ACTION_UP -> if (swiping) release(dragBase + ev.x - dragStartX) else performClick()
            // A cancel is a drag let go short.
            MotionEvent.ACTION_CANCEL -> if (swiping) release(0f)
        }
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            swiping = false
            velocity?.recycle()
            velocity = null
        }
        return true
    }

    // Let go: far enough, or a fling the same way, changes the tab; else
    // both pages spring back where they were.
    private fun release(x: Float) {
        val next = selected.besideFor(x)
        val vx = velocity?.run {
            computeCurrentVelocity(VELOCITY_UNITS)
            xVelocity
        } ?: 0f
        val far = abs(x) > width * COMMIT_FRACTION
        val flung = abs(vx) > minFling && (vx < 0) == (x < 0)
        if (next != null && (far || flung)) {
            go(next)
            return
        }
        slideTo(0f, SPRING_BACK_MS) {
            place(0f, null)
            peek.tab = null
        }
    }

    // A tap on blank space: nothing of its own, but accessibility hears it.
    override fun performClick(): Boolean = super.performClick()

    private companion object {
        // A third of the width dragged changes the tab.
        const val COMMIT_FRACTION = 1f / 3f
        // Past the first or last tab the rows move a quarter of the drag.
        const val EDGE_RESISTANCE = 0.25f
        // A fling a few times the system minimum changes the tab short of
        // the third.
        const val FLING_FACTOR = 4
        const val VELOCITY_UNITS = 1000
        // A whole page's slide; one let go partway takes the same time.
        const val SLIDE_MS = 220L
        const val SPRING_BACK_MS = 180L
        // The tabs not picked, a step back from the picked one.
        const val DIM_ALPHA = 0x99
        const val RGB = 0xFFFFFF
        const val ALPHA_SHIFT = 24
    }
}

// One tab's two rows of apps, a page the swipe moves.
private class TabPage(context: Context) : LinearLayout(context) {

    // How the cells look, as the card's bind gave it.
    class Look(
        val columns: Int,
        val textColor: Int,
        val sidePaddingDp: Int,
        val cell: FrequentAppsRowView.CellLook?
    )

    // The tab whose apps this page shows, when it is the one beside.
    var tab: SearchAppTab? = null

    private val rows = List(SearchAppTabs.ROWS) { FrequentAppsRowView(context) }

    init {
        orientation = VERTICAL
        rows.forEach { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }
    }

    fun fill(apps: List<FrequentAppsRowView.Entry>, look: Look) {
        val cut = apps.chunked(look.columns.coerceAtLeast(1))
        rows.forEachIndexed { index, row ->
            val entries = cut.getOrNull(index).orEmpty()
            // Keep the height of an empty row across tab changes.
            val shown = entries.ifEmpty { listOf(FrequentAppsRowView.Entry(" ", null) {}) }
            row.bindLabeled(shown, look.textColor, look.columns, look.sidePaddingDp, look.cell)
            row.visibility = if (entries.isEmpty()) INVISIBLE else VISIBLE
        }
        // 16dp from one row's names to the next row's icons (each cell
        // keeps 6dp of its own above and below), and 22dp under the last
        // row's names with the window's own foot (WINDOW_FOOT_DP, 8dp). A
        // lone row's room above stays above the pair.
        rows.first().let { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, it.dp(ROW_GAP_DP)) }
        rows.last().let { it.setPadding(it.paddingLeft, 0, it.paddingRight, it.dp(ROWS_BOTTOM_DP)) }
    }
}

// The tab a drag to x heads for: left brings the next, right the one before.
private fun SearchAppTab.besideFor(x: Float): SearchAppTab? =
    if (x == 0f) null else SearchAppTab.entries.getOrNull(ordinal + if (x < 0) 1 else -1)

// Between the rows, on top of their cells' 6dp each: 16dp in all.
private const val ROW_GAP_DP = 4
// Under the last row, with its cells' 6dp and the window's 8dp: 22dp,
// so the pair takes the height it did before the gap between them grew.
private const val ROWS_BOTTOM_DP = 8
private const val LABEL_SP = 14f
private const val LABEL_PAD_DP = 14
private const val UNDERLINE_DP = 3

// The line under the tabs: one tab wide, it moves between them.
private class TabLine(context: Context) : View(context) {
    // At tab `from`, `progress` of the way to tab `to` (none: stays).
    fun follow(from: Int, to: Int?, progress: Float) {
        translationX = width * (from + ((to ?: from) - from) * progress)
    }
}

// A tab: its label, in a cell that picks it.
private fun View.tabCell(tab: SearchAppTab, onClick: () -> Unit): Pair<TextView, LinearLayout> {
    val label = FadingTextView(context).apply {
        setText(
            when (tab) {
                SearchAppTab.FREQUENT -> R.string.search_tab_frequent
                SearchAppTab.RECENT -> R.string.search_tab_recent
                SearchAppTab.NEW_UPDATED -> R.string.search_tab_new_updated
            }
        )
        isAllCaps = true
        typeface = Typeface.DEFAULT_BOLD
        setTextSize(TypedValue.COMPLEX_UNIT_SP, LABEL_SP)
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(0, dp(LABEL_PAD_DP), 0, dp(LABEL_PAD_DP))
    }
    val cell = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        if (ripple.resourceId != 0) background = AppCompatResources.getDrawable(context, ripple.resourceId)
        setOnClickListener { onClick() }
        addView(label, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
    return Pair(label, cell)
}
