package com.supernova.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Outline
import android.graphics.RectF
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import com.supernova.launcher.data.LauncherPrefs
import com.supernova.launcher.data.SettingEnumSerializer
import kotlin.math.abs
import kotlin.math.min

// How the floating search window arrives (searchWindowAnimation pref).
// RISE is the fade and short rise the window has always had; FROM_CAMERA
// grows it out of the camera hole at the top of the screen, and plays RISE
// on a phone without one there.
@kotlinx.serialization.Serializable(with = SearchWindowAnimation.Names::class)
enum class SearchWindowAnimation {
    RISE,
    FROM_CAMERA,
    ZOOM,
    DROP;

    // Its name in the store and in a backup, read back leniently.
    object Names : SettingEnumSerializer<SearchWindowAnimation>("SearchWindowAnimation", entries, RISE)
}

// The card at one moment of its open (p 1) or close (p 0): what the window
// and the picker's preview both draw. clip, with FROM_CAMERA, is the part of
// the card that shows, in its own coordinates, rounded by corner.
class SearchWindowPose(
    val alpha: Float,
    val shiftY: Float,
    val scale: Float,
    val clip: RectF?,
    val corner: Float,
    val contentAlpha: Float
)

object SearchWindowMotion {

    const val OPEN_MS = 160L
    const val CLOSE_MS = 140L
    // Long enough to read the card growing out of the hole, short enough
    // not to hold up typing; the keyboard comes up on its own meanwhile.
    const val CAMERA_OPEN_MS = 300L
    const val CAMERA_CLOSE_MS = 240L
    const val OPEN_SHIFT_DP = 24f
    const val CLOSE_SHIFT_DP = 16f
    const val ZOOM_FROM = 0.92f
    // From the camera, on an even clock: the dot shows at once and drops
    // from the hole, widens into a pill, then opens down into the card,
    // each stage eased and overlapping the next so nothing stops between
    // them. The card's own contents wait for the last third, so no
    // squashed rows show in a small shape.
    private const val DOT_IN = 0.05f
    private const val DROP_END = 0.35f
    private const val WIDEN_FROM = 0.15f
    private const val WIDEN_END = 0.6f
    private const val OPEN_FROM = 0.45f
    private const val CONTENT_FROM = 0.67f

    fun openMs(animation: SearchWindowAnimation): Long =
        if (animation == SearchWindowAnimation.FROM_CAMERA) CAMERA_OPEN_MS else OPEN_MS

    fun closeMs(animation: SearchWindowAnimation): Long =
        if (animation == SearchWindowAnimation.FROM_CAMERA) CAMERA_CLOSE_MS else CLOSE_MS

    // The card at progress p, eased: 0 gone, 1 in place. shift: how far
    // RISE and DROP travel (they open from further than they close to). hole:
    // the camera hole in the card's own coordinates, unshifted; without one,
    // FROM_CAMERA plays as RISE.
    @Suppress("LongParameterList")
    fun pose(
        animation: SearchWindowAnimation,
        p: Float,
        width: Float,
        height: Float,
        corner: Float,
        shift: Float,
        hole: RectF?
    ): SearchWindowPose = when {
        animation == SearchWindowAnimation.FROM_CAMERA && hole != null && width > 0f && height > 0f ->
            fromCamera(p, width, height, corner, hole)
        animation == SearchWindowAnimation.ZOOM ->
            SearchWindowPose(p, 0f, ZOOM_FROM + (1f - ZOOM_FROM) * p, null, corner, 1f)
        animation == SearchWindowAnimation.DROP ->
            SearchWindowPose(p, -(1f - p) * shift, 1f, null, corner, 1f)
        else -> SearchWindowPose(p, (1f - p) * shift, 1f, null, corner, 1f)
    }

    // A dot the size of the hole, sitting on it, that widens and lengthens
    // into the card as the card comes down into place.
    private fun fromCamera(p: Float, width: Float, height: Float, corner: Float, hole: RectF): SearchWindowPose {
        val size = min(hole.width(), hole.height()).coerceAtMost(min(width, height))
        val left = (hole.centerX() - size / 2).coerceIn(0f, width - size)
        val drop = stage(p, 0f, DROP_END)
        val widen = stage(p, WIDEN_FROM, WIDEN_END)
        val open = stage(p, OPEN_FROM, 1f)
        val clip = RectF(lerp(left, 0f, widen), 0f, lerp(left + size, width, widen), lerp(size, height, open))
        val start = hole.centerY() - size / 2
        return SearchWindowPose(
            alpha = (p / DOT_IN).coerceIn(0f, 1f),
            shiftY = start * (1f - drop),
            scale = 1f,
            clip = clip,
            corner = lerp(size / 2, corner, open),
            contentAlpha = stage(p, CONTENT_FROM, 1f)
        )
    }

    // A stage's own eased progress, 0 before `from` and 1 after `to`.
    private fun stage(p: Float, from: Float, to: Float): Float =
        Motion.MOVE.getInterpolation(((p - from) / (to - from)).coerceIn(0f, 1f))

    // Progress at time t (0 to 1) of a run: FROM_CAMERA keeps an even clock
    // and eases each of its stages itself; the others ease the whole run.
    fun eased(animation: SearchWindowAnimation, t: Float): Float =
        if (animation == SearchWindowAnimation.FROM_CAMERA) t else Motion.OUT.getInterpolation(t)

    private fun lerp(from: Float, to: Float, p: Float) = from + (to - from) * p

    // The camera hole at the top of the screen in `card`'s coordinates, as
    // laid out with no shift: the cutout's own outline where Android gives
    // it (12 and later), else its bounding box. Null for no cutout, or one
    // that isn't over the card (a corner one, or the side in landscape).
    fun holeIn(card: View): RectF? {
        val cutout = card.rootWindowInsets?.displayCutout
        val parent = card.parent as? View
        if (cutout == null || parent == null) return null
        val at = IntArray(2)
        parent.getLocationInWindow(at)
        val left = at[0] + card.left.toFloat()
        val top = at[1] + card.top.toFloat()
        val shapes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            cutout.cutoutPath?.let { path -> listOf(RectF().also { path.computeBounds(it, true) }) }
        } else {
            null
        }
        val holes = shapes ?: cutout.boundingRects.map(::RectF)
        return holes
            .filter { it.top < top && it.centerX() > left && it.centerX() < left + card.width }
            .filter { it.width() < card.width / 2f }
            .minByOrNull { abs(it.centerX() - (left + card.width / 2f)) }
            ?.let { RectF(it.left - left, it.top - top, it.right - left, it.bottom - top) }
    }

    // Whether this phone has a camera hole FROM_CAMERA can grow out of: one
    // at the top of the screen, short of its width (Android 10 and later).
    fun hasTopHole(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val top = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            ?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.cutout?.boundingRectTop
        val width = context.resources.displayMetrics.widthPixels
        return top != null && !top.isEmpty && top.width() < width / 2
    }
}

// Plays the floating window's open and close: the card, its contents (which
// FROM_CAMERA holds back) and the dim behind it. Progress runs from where
// it is, so a close caught by an open turns back without a jump.
class SearchWindowAnimator(
    private val card: View,
    private val contents: () -> List<View>,
    private val backdrop: View?,
    private val cornerPx: Float
) {
    private var progress = 0f
    private var running: ValueAnimator? = null
    private var animation = SearchWindowAnimation.RISE
    private var shift = 0f
    private var hole: RectF? = null
    private val clipOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val pose = poseNow()
            val clip = pose.clip
            if (clip == null) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
            } else {
                outline.setRoundRect(
                    clip.left.toInt(), clip.top.toInt(), clip.right.toInt(), clip.bottom.toInt(), pose.corner
                )
            }
        }
    }

    fun open(animation: SearchWindowAnimation, prefs: LauncherPrefs) {
        this.animation = animation
        shift = card.context.resources.displayMetrics.density * SearchWindowMotion.OPEN_SHIFT_DP
        hole = null
        run(prefs, to = 1f, SearchWindowMotion.openMs(animation)) {}
    }

    fun close(prefs: LauncherPrefs, done: () -> Unit) {
        shift = card.context.resources.displayMetrics.density * SearchWindowMotion.CLOSE_SHIFT_DP
        run(prefs, to = 0f, SearchWindowMotion.closeMs(animation), done)
    }

    private fun run(prefs: LauncherPrefs, to: Float, baseMs: Long, done: () -> Unit) {
        running?.cancel()
        running = null
        val from = progress
        if (!Animations.enabled(prefs) || from == to) {
            draw(to)
            finish(to)
            done()
            return
        }
        // Drawn where it starts now, not a frame later: a card just made
        // visible would otherwise show whole for that frame.
        draw(from)
        // A part way back takes its part of the time.
        val duration = (Animations.duration(prefs, baseMs) * abs(to - from)).toLong()
        running = ValueAnimator.ofFloat(from, to).apply {
            this.duration = duration
            // FROM_CAMERA eases its own stages (SearchWindowMotion.eased).
            interpolator = if (animation == SearchWindowAnimation.FROM_CAMERA) {
                android.view.animation.LinearInterpolator()
            } else {
                Motion.OUT
            }
            addUpdateListener { draw(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (cancelled) return
                    running = null
                    finish(to)
                    done()
                }
            })
            start()
        }
    }

    private fun poseNow(): SearchWindowPose {
        // The hole is found once the card is laid out, then kept for the run.
        if (animation == SearchWindowAnimation.FROM_CAMERA && hole == null && card.height > 0) {
            hole = SearchWindowMotion.holeIn(card)
        }
        return SearchWindowMotion.pose(
            animation, progress, card.width.toFloat(), card.height.toFloat(), cornerPx, shift, hole
        )
    }

    private fun draw(p: Float) {
        progress = p
        val pose = poseNow()
        card.alpha = pose.alpha
        card.translationY = pose.shiftY
        card.scaleX = pose.scale
        card.scaleY = pose.scale
        val clipped = pose.clip != null
        if (clipped && card.outlineProvider !== clipOutline) card.outlineProvider = clipOutline
        if (clipped) card.invalidateOutline()
        contents().forEach { it.alpha = pose.contentAlpha }
        backdrop?.alpha = p
    }

    // At rest, the card wears its own background's outline again.
    private fun finish(p: Float) {
        progress = p
        if (card.outlineProvider === clipOutline) card.outlineProvider = ViewOutlineProvider.BACKGROUND
        if (p == 1f) {
            card.alpha = 1f
            card.translationY = 0f
            card.scaleX = 1f
            card.scaleY = 1f
            contents().forEach { it.alpha = 1f }
        }
    }
}
