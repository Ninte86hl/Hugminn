package io.github.ninte86hl.hugminn

import android.annotation.SuppressLint
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The app list's carousel and cover flow (like the switcher's): the chosen app big in the middle with its
 * name above, its neighbours smaller at the sides – in cover flow turned and overlapping. D-pad left/right
 * moves, A (or a tap on the middle) opens; a tap on a neighbour or a swipe moves to it.
 */
@SuppressLint("ViewConstructor")
class AppStrip(
    private val svc: HugminnService,
    private val pal: Palette,
    private val flow: Boolean,
    private val icons: List<Drawable?>,
    private val names: List<String>,
    start: Int,
    private val onOpen: (Int) -> Unit,
    private val onMove: () -> Unit,
) : View(svc) {
    var sel = start.coerceIn(0, (icons.size - 1).coerceAtLeast(0))
        private set
    private var pos = sel.toFloat()
    private var anim: android.animation.ValueAnimator? = null
    private val px = svc.prefs.uiStyle == UiStyle.PIXEL
    private val tileFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.tile }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = pal.primary; strokeWidth = svc.dp(3).toFloat() }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.onSurface; textAlign = Paint.Align.CENTER; textSize = svc.resources.displayMetrics.scaledDensity * 17f
        typeface = Look.font(svc, px, true)
    }
    private val camera = Camera()
    private val m = Matrix()

    init { isFocusable = true }

    /** Opens the chosen app (A). */
    fun open() { if (icons.isNotEmpty()) onOpen(sel) }

    fun move(d: Int) {
        if (icons.isEmpty()) return
        val n = (sel + d).coerceIn(0, icons.size - 1)
        if (n == sel) return
        sel = n
        anim?.cancel()
        anim = android.animation.ValueAnimator.ofFloat(pos, sel.toFloat()).apply {
            duration = 180; addUpdateListener { pos = it.animatedValue as Float; invalidate() }; start()
        }
        onMove()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> { move(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { move(1); true }
        else -> super.onKeyDown(keyCode, event)
    }

    private fun size() = (minOf(height * 0.62f, width * 0.32f)).coerceAtLeast(svc.dp(80).toFloat())
    private fun step() = size() * (if (flow) 0.42f else 0.78f)

    override fun onDraw(c: Canvas) {
        if (icons.isEmpty()) return
        val big = size()
        val cx = width / 2f
        val cy = height * 0.56f
        val r = svc.dp(if (px) 6 else 22).toFloat()
        // far ones first, the chosen one last (on top)
        val order = icons.indices.filter { abs(it - pos) < 4.5f }.sortedByDescending { abs(it - pos) }
        for (i in order) {
            val d = i - pos
            val k = (1f - minOf(abs(d), 1f) * 0.38f)
            val s = big * k
            val x = cx + d * step() + (if (flow && abs(d) > 0.5f) Math.signum(d) * big * 0.32f else 0f)
            val rect = RectF(x - s / 2, cy - s / 2, x + s / 2, cy + s / 2)
            c.save()
            if (flow && abs(d) > 0.01f) {
                // cover flow: the neighbours turned towards the middle
                camera.save(); camera.rotateY((-d).coerceIn(-1f, 1f) * 50f); camera.getMatrix(m); camera.restore()
                m.preTranslate(-x, -cy); m.postTranslate(x, cy)
                c.concat(m)
            }
            c.drawRoundRect(rect, r * k, r * k, tileFill)
            val ic = icons[i]
            val inset = s * 0.18f
            ic?.setBounds((rect.left + inset).roundToInt(), (rect.top + inset).roundToInt(), (rect.right - inset).roundToInt(), (rect.bottom - inset).roundToInt())
            ic?.draw(c)
            // the others dimmed, the more the further out
            if (abs(d) > 0.5f) { dim.color = ((minOf(abs(d), 2f) * 60).toInt() shl 24); c.drawRoundRect(rect, r * k, r * k, dim) }
            c.restore()
            if (abs(d) < 0.5f) c.drawRoundRect(RectF(rect).apply { inset(-svc.dp(6).toFloat(), -svc.dp(6).toFloat()) }, r + svc.dp(6), r + svc.dp(6), ring)
        }
        // the chosen app's name above it
        names.getOrNull(sel)?.let { c.drawText(it, cx, cy - big / 2 - svc.dp(18), title) }
    }

    private var downX = 0f
    private var dragged = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; dragged = false; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                if (abs(dx) > step() * 0.6f) { move(if (dx < 0) 1 else -1); downX = e.x; dragged = true }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragged) return true
                val d = ((e.x - width / 2f) / step()).roundToInt()
                if (d == 0) onOpen(sel) else move(d)
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
