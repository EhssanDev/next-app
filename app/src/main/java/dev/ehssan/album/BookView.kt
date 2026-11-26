package dev.ehssan.album

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * The open book. Page 0 is the cover, pages 1..n are album pages.
 * A page is turned by bending it around a vertical cylinder (page curl) using a bitmap mesh.
 */
class BookView(
    context: Context,
    val album: Album,
    private val painter: Painter
) : View(context) {

    companion object {
        const val N = 48
        private val PI_F = Math.PI.toFloat()
        private val HALF_PI_F = (Math.PI / 2).toFloat()
    }

    var index = 0
        private set
    var sel: Item? = null
        private set

    var onState: (() -> Unit)? = null
    var onChanged: (() -> Unit)? = null
    var onEditText: ((Item) -> Unit)? = null

    val busy: Boolean get() = animating || flipping

    // ---------- layout ----------

    private var pw = 0
    private var ph = 0
    private var padL = 0f
    private var padT = 0f
    private val deskPaint = Paint()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        padL = painter.density * 12f
        padT = painter.density * 12f
        pw = (w - 2 * padL).toInt()
        ph = (h - 2 * padT).toInt()
        deskPaint.shader = RadialGradient(
            w / 2f, h / 2f, max(w, h) * 0.75f,
            Color.rgb(52, 41, 33), Color.rgb(24, 19, 16), Shader.TileMode.CLAMP
        )
    }

    // ---------- drawing ----------

    private val meshPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val backPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint()
    private val vertsF = FloatArray((N + 1) * 4)
    private val vertsB = FloatArray((N + 1) * 4)

    private fun curPage(): Page? =
        if (index in 1..album.pages.size) album.pages[index - 1] else null

    private fun drawIndex(c: Canvas, idx: Int, selected: Item?) {
        val w = pw.toFloat()
        val h = ph.toFloat()
        if (idx <= 0) {
            painter.drawCover(c, w, h)
        } else if (idx <= album.pages.size) {
            painter.drawPage(c, w, h, album.pages[idx - 1], idx, selected)
        }
    }

    private fun snapshot(idx: Int): Bitmap {
        val bm = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        drawIndex(Canvas(bm), idx, null)
        return bm
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(deskPaint)
        if (pw <= 0 || ph <= 0) return
        canvas.save()
        canvas.translate(padL, padT)
        drawBookBase(canvas)
        if (flipping) drawCurl(canvas) else drawFlat(canvas)
        canvas.restore()
    }

    private fun drawBookBase(c: Canvas) {
        val w = pw.toFloat()
        val h = ph.toFloat()
        val d = painter.density
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        shadow.color = Color.rgb(20, 16, 13)
        shadow.setShadowLayer(d * 14f, 0f, d * 6f, Color.argb(190, 0, 0, 0))
        c.drawRect(0f, 0f, w, h, shadow)

        // the block of pages behind the current one
        val layers = min(3, album.pages.size - index)
        val stack = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        line.style = Paint.Style.STROKE
        line.strokeWidth = d * 0.8f
        line.color = Color.rgb(196, 184, 156)
        for (k in layers downTo 1) {
            val o = k * d * 1.7f
            stack.color = Color.rgb(233, 225, 204)
            c.drawRect(0f, 0f, w + o, h + o, stack)
            c.drawRect(0f, 0f, w + o, h + o, line)
        }
    }

    private fun drawFlat(c: Canvas) {
        c.save()
        c.clipRect(0f, 0f, pw.toFloat(), ph.toFloat())
        drawIndex(c, index, sel)
        c.restore()
    }

    // ---------- page curl ----------

    private var flipping = false
    private var animating = false
    private var flipDir = 1
    private var p = 0f
    private var flipBmp: Bitmap? = null
    private var underBmp: Bitmap? = null

    private fun curlRadius() = pw * 0.11f
    private fun pMin() = -(PI_F * curlRadius()) - 4f

    private fun startFlip(dir: Int): Boolean {
        if (pw <= 0) return false
        if (dir > 0 && index >= album.pages.size) return false
        if (dir < 0 && index <= 0) return false
        flipDir = dir
        val flipIdx = if (dir > 0) index else index - 1
        val underIdx = if (dir > 0) index + 1 else index
        flipBmp = snapshot(flipIdx)
        underBmp = snapshot(underIdx)
        flipping = true
        p = if (dir > 0) pw.toFloat() else pMin()
        if (sel != null) {
            sel = null
        }
        return true
    }

    private fun drawCurl(c: Canvas) {
        val under = underBmp ?: return
        val top = flipBmp ?: return
        val w = pw.toFloat()
        val h = ph.toFloat()
        val r = curlRadius()
        val pp = p.coerceIn(pMin(), w)

        c.save()
        c.clipRect(0f, 0f, w, h)
        c.drawBitmap(under, 0f, 0f, null)

        var minBack = Float.MAX_VALUE
        var hasBack = false
        var maxFront = pp
        for (i in 0..N) {
            val x = w * i / N
            val s = x - pp
            val xm: Float
            val th: Float
            if (s <= 0f) {
                xm = x
                th = 0f
            } else if (s <= PI_F * r) {
                th = s / r
                xm = pp + r * sin(th)
            } else {
                th = PI_F
                xm = pp - (s - PI_F * r)
            }
            val xf = if (th <= HALF_PI_F) xm else pp + r
            val xb = if (th >= HALF_PI_F) xm else pp + r
            if (th <= HALF_PI_F && xm > maxFront) maxFront = xm
            if (th >= HALF_PI_F) {
                hasBack = true
                if (xm < minBack) minBack = xm
            }
            vertsF[i * 2] = xf
            vertsF[i * 2 + 1] = 0f
            vertsF[(N + 1 + i) * 2] = xf
            vertsF[(N + 1 + i) * 2 + 1] = h
            vertsB[i * 2] = xb
            vertsB[i * 2 + 1] = 0f
            vertsB[(N + 1 + i) * 2] = xb
            vertsB[(N + 1 + i) * 2 + 1] = h
        }

        // shadow the curling page throws on the page underneath
        if (maxFront < w) {
            shadePaint.shader = LinearGradient(
                maxFront, 0f, maxFront + w * 0.30f, 0f,
                Color.argb(95, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP
            )
            c.drawRect(maxFront, 0f, w, h, shadePaint)
        }

        // front side of the page
        c.drawBitmapMesh(top, N, 1, vertsF, 0, null, 0, meshPaint)
        if (maxFront > pp + 1f) {
            shadePaint.shader = LinearGradient(
                pp, 0f, maxFront, 0f,
                intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(40, 255, 255, 255), Color.argb(95, 0, 0, 0)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            c.drawRect(pp, 0f, maxFront, h, shadePaint)
        }

        // back side of the page: paper colour with the front faintly showing through
        if (hasBack) {
            backPaint.colorFilter = PorterDuffColorFilter(
                Color.argb(214, 246, 239, 221), PorterDuff.Mode.SRC_ATOP
            )
            c.drawBitmapMesh(top, N, 1, vertsB, 0, null, 0, backPaint)

            c.save()
            c.clipRect(minBack, 0f, pp + r, h)
            shadePaint.shader = LinearGradient(
                pp, 0f, pp + r, 0f,
                intArrayOf(Color.argb(10, 0, 0, 0), Color.argb(35, 255, 255, 255), Color.argb(110, 0, 0, 0)),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
            c.drawRect(max(minBack, pp), 0f, pp + r, h, shadePaint)
            if (minBack < pp) {
                shadePaint.shader = LinearGradient(
                    minBack, 0f, pp, 0f,
                    intArrayOf(Color.argb(14, 0, 0, 0), Color.argb(22, 0, 0, 0), Color.argb(70, 0, 0, 0)),
                    floatArrayOf(0f, 0.85f, 1f), Shader.TileMode.CLAMP
                )
                c.drawRect(minBack, 0f, pp, h, shadePaint)
            }
            c.restore()
        }
        shadePaint.shader = null
        c.restore()
    }

    private fun finishFlip(complete: Boolean, fixedMs: Long = -1L) {
        val w = pw.toFloat()
        val target = if (flipDir > 0) {
            if (complete) pMin() else w
        } else {
            if (complete) w else pMin()
        }
        animating = true
        val a = ValueAnimator.ofFloat(p, target)
        val ms = if (fixedMs > 0) fixedMs
        else (abs(target - p) / w * 520f).toLong().coerceIn(160L, 700L)
        a.duration = ms
        a.interpolator = DecelerateInterpolator(1.3f)
        a.addUpdateListener {
            p = it.animatedValue as Float
            invalidate()
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                endFlip(complete)
            }
        })
        a.start()
    }

    private fun endFlip(complete: Boolean) {
        if (complete) index += flipDir
        flipping = false
        animating = false
        flipBmp?.recycle()
        underBmp?.recycle()
        flipBmp = null
        underBmp = null
        sel = null
        onState?.invoke()
        invalidate()
    }

    // ---------- touch ----------

    private var mode = 0 // 0 none, 1 drag item, 2 maybe flip, 3 flipping, 4 pinch, 5 cover
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var selAtDown: Item? = null
    private var vt: VelocityTracker? = null
    private var pinchD = 1f
    private var pinchA = 0f
    private var pinchMx = 0f
    private var pinchMy = 0f

    private fun hitItem(x: Float, y: Float): Item? {
        val page = curPage() ?: return null
        for (i in page.items.indices.reversed()) {
            val item = page.items[i]
            if (painter.hit(item, pw.toFloat(), ph.toFloat(), x, y)) return item
        }
        return null
    }

    private fun pDist(e: MotionEvent) = hypot(e.getX(1) - e.getX(0), e.getY(1) - e.getY(0))
    private fun pAngle(e: MotionEvent) = Math.toDegrees(
        atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())
    ).toFloat()

    private fun updateFlipFromFinger(x: Float) {
        val w = pw.toFloat()
        p = if (flipDir > 0) (w - 2.3f * (downX - x)).coerceIn(pMin(), w)
        else (pMin() + 2.3f * (x - downX)).coerceIn(pMin(), w)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (animating || pw <= 0) return true
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                vt?.recycle()
                vt = VelocityTracker.obtain()
                vt?.addMovement(e)
                downX = e.x
                downY = e.y
                lastX = e.x
                lastY = e.y
                moved = false
                selAtDown = sel
                if (index == 0) {
                    mode = 5
                } else {
                    val hit = hitItem(e.x - padL, e.y - padT)
                    if (hit != null) {
                        if (sel !== hit) {
                            sel = hit
                            onState?.invoke()
                        }
                        val page = curPage()
                        if (page != null) {
                            page.items.remove(hit)
                            page.items.add(hit)
                        }
                        mode = 1
                        invalidate()
                    } else {
                        mode = 2
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                if (mode != 3 && sel != null && e.pointerCount == 2 && index > 0) {
                    mode = 4
                    pinchD = max(1f, pDist(e))
                    pinchA = pAngle(e)
                    pinchMx = (e.getX(0) + e.getX(1)) / 2f
                    pinchMy = (e.getY(0) + e.getY(1)) / 2f
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(e.x - downX, e.y - downY) > slop) moved = true
                when (mode) {
                    1 -> {
                        val item = sel
                        if (item != null && moved) {
                            item.cx = (item.cx + (e.x - lastX) / pw).coerceIn(0f, 1f)
                            item.cy = (item.cy + (e.y - lastY) / ph).coerceIn(0f, 1f)
                            invalidate()
                        }
                        lastX = e.x
                        lastY = e.y
                    }

                    2 -> {
                        val dx = e.x - downX
                        if (abs(dx) > slop && abs(dx) > abs(e.y - downY)) {
                            if (startFlip(if (dx < 0) 1 else -1)) {
                                mode = 3
                                updateFlipFromFinger(e.x)
                                onState?.invoke()
                                invalidate()
                            } else {
                                mode = 0
                            }
                        }
                    }

                    3 -> {
                        updateFlipFromFinger(e.x)
                        invalidate()
                    }

                    4 -> {
                        val item = sel
                        if (item != null && e.pointerCount >= 2) {
                            val d = max(1f, pDist(e))
                            val a = pAngle(e)
                            val mx = (e.getX(0) + e.getX(1)) / 2f
                            val my = (e.getY(0) + e.getY(1)) / 2f
                            item.scale = (item.scale * d / pinchD).coerceIn(0.2f, 4f)
                            var da = a - pinchA
                            while (da > 180f) da -= 360f
                            while (da < -180f) da += 360f
                            item.rot += da
                            item.cx = (item.cx + (mx - pinchMx) / pw).coerceIn(0f, 1f)
                            item.cy = (item.cy + (my - pinchMy) / ph).coerceIn(0f, 1f)
                            pinchD = d
                            pinchA = a
                            pinchMx = mx
                            pinchMy = my
                            invalidate()
                        }
                    }

                    5 -> {
                        if (e.x - downX < -slop && abs(e.x - downX) > abs(e.y - downY)) {
                            if (startFlip(1)) {
                                mode = 3
                                updateFlipFromFinger(e.x)
                                invalidate()
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == 4) {
                    val rest = if (e.actionIndex == 0) 1 else 0
                    lastX = e.getX(rest)
                    lastY = e.getY(rest)
                    moved = true
                    mode = 1
                    onChanged?.invoke()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL
                when (mode) {
                    3 -> {
                        val w = pw.toFloat()
                        val complete = if (cancelled) false
                        else if (flipDir > 0) {
                            if (vx > 900f) false else if (vx < -900f) true else p < w * 0.58f
                        } else {
                            if (vx < -900f) false else if (vx > 900f) true else p > w * 0.2f
                        }
                        finishFlip(complete)
                    }

                    5 -> {
                        if (!moved && !cancelled && startFlip(1)) {
                            finishFlip(true, 750L)
                        }
                    }

                    2 -> {
                        if (!moved && sel != null) {
                            sel = null
                            onState?.invoke()
                            invalidate()
                        }
                    }

                    1 -> {
                        val item = sel
                        if (moved) {
                            onChanged?.invoke()
                        } else if (item != null && item === selAtDown && item.type == Item.TEXT) {
                            onEditText?.invoke(item)
                        }
                    }

                    4 -> onChanged?.invoke()
                }
                mode = 0
                vt?.recycle()
                vt = null
            }
        }
        return true
    }

    // ---------- actions used by the activity ----------

    fun deselect() {
        if (sel != null) {
            sel = null
            onState?.invoke()
            invalidate()
        }
    }

    fun addText(text: String, font: Int, color: Int) {
        val page = curPage() ?: return
        val item = Item(
            Item.TEXT,
            0.5f, 0.42f + Random.nextFloat() * 0.1f,
            Random.nextFloat() * 8f - 4f, 1f, text, font, color
        )
        page.items.add(item)
        sel = item
        onChanged?.invoke()
        onState?.invoke()
        invalidate()
    }

    fun updateText(item: Item, text: String, font: Int, color: Int) {
        item.text = text
        item.font = font
        item.color = color
        onChanged?.invoke()
        invalidate()
    }

    fun addPhotos(files: List<String>) {
        val page = curPage() ?: return
        var last: Item? = null
        for ((k, f) in files.withIndex()) {
            val item = Item(
                Item.PHOTO,
                (0.5f + ((k % 3) - 1) * 0.05f).coerceIn(0.2f, 0.8f),
                (0.38f + (k % 4) * 0.04f).coerceIn(0.2f, 0.8f),
                Random.nextFloat() * 12f - 6f, 1f, "", 0, 0, f
            )
            page.items.add(item)
            last = item
        }
        sel = last
        onChanged?.invoke()
        onState?.invoke()
        invalidate()
    }

    fun deleteSelected() {
        val item = sel ?: return
        val page = curPage() ?: return
        page.items.remove(item)
        sel = null
        if (item.type == Item.PHOTO && !album.isFileUsed(item.file)) painter.forgetPhoto(item.file)
        onChanged?.invoke()
        onState?.invoke()
        invalidate()
    }

    fun newPage() {
        if (busy || index < 1) return
        album.pages.add(index, Page())
        onChanged?.invoke()
        if (startFlip(1)) {
            onState?.invoke()
            finishFlip(true, 650L)
        }
    }

    fun deletePage() {
        if (busy || index < 1) return
        val page = curPage() ?: return
        for (item in page.items.toList()) {
            if (item.type == Item.PHOTO) {
                page.items.remove(item)
                if (!album.isFileUsed(item.file)) painter.forgetPhoto(item.file)
            }
        }
        if (album.pages.size == 1) {
            page.items.clear()
        } else {
            album.pages.removeAt(index - 1)
            if (index > album.pages.size) index = album.pages.size
        }
        sel = null
        onChanged?.invoke()
        onState?.invoke()
        invalidate()
    }
}
