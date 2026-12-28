package com.supernova.launcher.ui.settings.preview

import android.content.Context
import android.graphics.Outline
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.supernova.launcher.data.LauncherPrefs
import com.supernova.launcher.ui.SearchWindowAnimation
import com.supernova.launcher.ui.SearchWindowMotion
import com.supernova.launcher.ui.SearchWindowPose
import com.supernova.launcher.ui.theme.Styles
import com.supernova.launcher.ui.theme.SurfaceId

// The Window animation picker's preview: a mini home page with the camera
// hole at its top, where the search window opens in the chosen style, stays
// a moment and closes, on a loop. It draws the window's own poses
// (SearchWindowMotion.pose) at the window's durations under the Animation
// speed pref, in the window's colours. Built in code, never from a layout.
@android.annotation.SuppressLint("ViewConstructor")
class SearchWindowPreviewView(
    context: Context,
    prefs: LauncherPrefs,
    icons: List<Drawable>,
    columns: Int
) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val home = MotionPreviewParts.page(context, icons, columns)
    private val scrim = View(context).apply { setBackgroundColor(BACKDROP) }
    private val pill = View(context)
    // Two rows of apps, in another order than the home page's, so the card
    // reads as a list of its own.
    private val rows = MotionPreviewParts.page(context, icons.reversed().take(columns * ROWS), columns).apply {
        val pad = (CARD_PAD_DP * density).toInt()
        setPadding(pad, pad, pad, 0)
    }
    private val card: FrameLayout
    private val hole = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(HOLE)
        }
    }
    private val corner = CARD_CORNER_DP * density
    private val speed = prefs.animationSpeed.factor
    private var animation = SearchWindowAnimation.RISE
    private var pose: SearchWindowPose? = null
    private val clock = PreviewClock(this, ::onFrame)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val styles = Styles.resolve(context, prefs)
        val look = styles.of(SurfaceId.SEARCH_WINDOW)
        val bar = styles.of(SurfaceId.SEARCH_BAR)
        pill.background = GradientDrawable().apply {
            cornerRadius = PILL_HEIGHT_DP * density / 2
            setColor(bar.surface)
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val side = (CARD_PAD_DP * density).toInt()
            addView(
                pill,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (PILL_HEIGHT_DP * density).toInt())
                    .apply { setMargins(side, side, side, 0) }
            )
            addView(rows, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        card = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = corner
                setColor(look.surface)
            }
            elevation = CARD_ELEVATION_DP * density
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val clip = pose?.clip
                    if (clip == null) {
                        outline.setRoundRect(0, 0, view.width, view.height, corner)
                    } else {
                        outline.setRoundRect(
                            clip.left.toInt(), clip.top.toInt(), clip.right.toInt(), clip.bottom.toInt(),
                            pose?.corner ?: corner
                        )
                    }
                }
            }
            clipToOutline = true
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(home, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val side = (CARD_SIDE_DP * density).toInt()
        addView(
            card,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(side, (CARD_TOP_DP * density).toInt(), side, 0)
            }
        )
        // The camera stays above everything, as the real one does.
        val dot = (HOLE_DP * density).toInt()
        addView(
            hole,
            LayoutParams(dot, dot, android.view.Gravity.CENTER_HORIZONTAL).apply {
                topMargin = (HOLE_TOP_DP * density).toInt()
            }
        )
        hole.elevation = card.elevation + 1f
        draw(0f, opening = true)
    }

    fun show(animation: SearchWindowAnimation) {
        this.animation = animation
        replay()
    }

    fun replay() {
        draw(0f, opening = true)
        if (isAttachedToWindow) clock.restart()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        clock.restart()
    }

    override fun onDetachedFromWindow() {
        clock.stop()
        super.onDetachedFromWindow()
    }

    private fun onFrame(elapsed: Long) {
        val opening = scaled(SearchWindowMotion.openMs(animation))
        val closing = scaled(SearchWindowMotion.closeMs(animation))
        val closeAt = IDLE_MS + opening + HOLD_MS
        val t = elapsed % (closeAt + closing + PAUSE_MS)
        when {
            t < IDLE_MS -> draw(0f, opening = true)
            t < IDLE_MS + opening -> draw(SearchWindowMotion.eased(animation, (t - IDLE_MS) / opening.toFloat()), true)
            t < closeAt -> draw(1f, opening = false)
            t < closeAt + closing ->
                draw(1f - SearchWindowMotion.eased(animation, (t - closeAt) / closing.toFloat()), opening = false)
            else -> draw(0f, opening = true)
        }
    }

    private fun scaled(baseMs: Long): Long = (baseMs * speed).toLong().coerceAtLeast(1L)

    // The picture at progress p, as the window draws it: the rise and drop
    // travel at the preview's scale, and the hole is where it sits over the
    // card.
    private fun draw(p: Float, opening: Boolean) {
        val shiftDp = if (opening) SearchWindowMotion.OPEN_SHIFT_DP else SearchWindowMotion.CLOSE_SHIFT_DP
        val holeRect = if (card.width > 0) {
            RectF(
                hole.left - card.left.toFloat(), hole.top - card.top.toFloat(),
                hole.right - card.left.toFloat(), hole.bottom - card.top.toFloat()
            )
        } else {
            null
        }
        val now = SearchWindowMotion.pose(
            animation, p, card.width.toFloat(), card.height.toFloat(), corner, shiftDp * density * SHIFT_SCALE,
            holeRect
        )
        pose = now
        card.visibility = if (p > 0f) VISIBLE else INVISIBLE
        card.alpha = now.alpha
        card.translationY = now.shiftY
        card.scaleX = now.scale
        card.scaleY = now.scale
        card.invalidateOutline()
        pill.alpha = now.contentAlpha
        rows.alpha = now.contentAlpha
        scrim.alpha = p
    }

    private companion object {
        const val IDLE_MS = 700L
        const val HOLD_MS = 1000L
        const val PAUSE_MS = 300L
        const val ROWS = 2
        const val CARD_SIDE_DP = 10f
        const val CARD_TOP_DP = 26f
        const val CARD_PAD_DP = 8f
        const val CARD_CORNER_DP = 16f
        const val CARD_ELEVATION_DP = 6f
        const val PILL_HEIGHT_DP = 24f
        const val HOLE_DP = 10f
        const val HOLE_TOP_DP = 7f
        // The mini home is about half a phone's height: the card travels
        // in step with it.
        const val SHIFT_SCALE = 0.6f
        const val BACKDROP = 0x66000000
        const val HOLE = 0xFF000000.toInt()
    }
}
