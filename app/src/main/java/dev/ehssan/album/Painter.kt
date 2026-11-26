package dev.ehssan.album

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Draws the cover, the paper, and every item. All sizes are derived from the page width. */
class Painter(private val ctx: Context) {

    val density: Float = ctx.resources.displayMetrics.density

    companion object {
        val INK = intArrayOf(
            Color.rgb(27, 42, 73),
            Color.rgb(26, 26, 26),
            Color.rgb(90, 52, 32),
            Color.rgb(155, 34, 38),
            Color.rgb(45, 106, 79),
            Color.rgb(106, 76, 147)
        )
        const val FONT_COUNT = 5
        val PAPER = Color.rgb(246, 239, 221)
        private val GOLD = Color.rgb(226, 194, 117)
    }

    private fun dp(v: Float) = v * density

    // ---------- textures ----------

    private fun makeTile(base: Int, size: Int, amp: Float, seed: Int): Bitmap {
        val bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rnd = java.util.Random(seed.toLong())
        val px = IntArray(size * size)
        val br = Color.red(base)
        val bg = Color.green(base)
        val bb = Color.blue(base)
        for (i in px.indices) {
            val n = (rnd.nextGaussian() * amp).toInt()
            px[i] = Color.rgb(
                (br + n).coerceIn(0, 255),
                (bg + n).coerceIn(0, 255),
                (bb + n).coerceIn(0, 255)
            )
        }
        bm.setPixels(px, 0, size, 0, 0, size, size)
        return bm
    }

    private val paperPaint = Paint().apply {
        shader = BitmapShader(makeTile(PAPER, 160, 3f, 11), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
    private val leatherPaint = Paint().apply {
        shader = BitmapShader(
            makeTile(Color.rgb(98, 58, 36), 200, 8f, 5),
            Shader.TileMode.REPEAT, Shader.TileMode.REPEAT
        )
    }

    // ---------- fonts ----------

    fun typeface(font: Int): Typeface = when (font) {
        0 -> Typeface.create("cursive", Typeface.NORMAL)
        1 -> Typeface.create("casual", Typeface.NORMAL)
        2 -> Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        3 -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
        else -> Typeface.create("sans-serif-light", Typeface.NORMAL)
    }

    // ---------- photos ----------

    private val photos = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    private fun photo(name: String): Bitmap? {
        val cached = photos.get(name)
        if (cached != null) return cached
        val f = File(File(ctx.filesDir, "images"), name)
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 1000 && o.outHeight / (s * 2) >= 1000) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        val bm = BitmapFactory.decodeFile(f.path, o2) ?: return null
        photos.put(name, bm)
        return bm
    }

    fun forgetPhoto(name: String) {
        photos.remove(name)
        try {
            File(File(ctx.filesDir, "images"), name).delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---------- geometry ----------

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)

    private fun textLayout(item: Item, w: Float): StaticLayout {
        textPaint.typeface = typeface(item.font)
        textPaint.textSize = w * 0.065f
        textPaint.color = item.color
        val maxW = (w * 0.72f).toInt()
        val desired = Layout.getDesiredWidth(item.text, textPaint)
        val width = min(maxW, Math.ceil(desired.toDouble()).toInt() + 2).coerceAtLeast(8)
        return StaticLayout.Builder.obtain(item.text, 0, item.text.length, textPaint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
    }

    /** returns [bw, bh, border, bottomBorder] of a photo frame */
    private fun photoGeom(bm: Bitmap, w: Float): FloatArray {
        var bw = w * 0.56f
        var bh = bw * bm.height / bm.width
        if (bh > w) {
            bh = w
            bw = bh * bm.width / bm.height
        }
        return floatArrayOf(bw, bh, bw * 0.045f, bw * 0.13f)
    }

    /** unscaled item size in pixels (width, height) */
    fun itemSize(item: Item, w: Float): Pair<Float, Float> {
        if (item.type == Item.PHOTO) {
            val bm = photo(item.file) ?: return Pair(w * 0.4f, w * 0.4f)
            val g = photoGeom(bm, w)
            return Pair(g[0] + 2 * g[2], g[1] + g[2] + g[3])
        }
        val l = textLayout(item, w)
        val pad = dp(6f)
        return Pair(l.width + pad * 2, l.height + pad * 2)
    }

    fun hit(item: Item, w: Float, h: Float, px: Float, py: Float): Boolean {
        val (iw, ih) = itemSize(item, w)
        val dx = px - item.cx * w
        val dy = py - item.cy * h
        val a = Math.toRadians(-item.rot.toDouble())
        val lx = ((dx * cos(a) - dy * sin(a)) / item.scale).toFloat()
        val ly = ((dx * sin(a) + dy * cos(a)) / item.scale).toFloat()
        val slop = dp(10f) / item.scale
        return abs(lx) <= iw / 2 + slop && abs(ly) <= ih / 2 + slop
    }

    // ---------- items ----------

    fun drawItem(c: Canvas, w: Float, h: Float, item: Item, selected: Boolean) {
        c.save()
        c.translate(item.cx * w, item.cy * h)
        c.rotate(item.rot)
        c.scale(item.scale, item.scale)
        val (iw, ih) = itemSize(item, w)
        if (item.type == Item.PHOTO) drawPhoto(c, item, w, iw, ih) else drawText(c, item, w)
        if (selected) drawSelection(c, iw, ih, item.scale)
        c.restore()
    }

    private fun drawText(c: Canvas, item: Item, w: Float) {
        val l = textLayout(item, w)
        c.save()
        c.translate(-l.width / 2f, -l.height / 2f)
        l.draw(c)
        c.restore()
    }

    private fun drawPhoto(c: Canvas, item: Item, w: Float, iw: Float, ih: Float) {
        val bm = photo(item.file)
        val frame = RectF(-iw / 2, -ih / 2, iw / 2, ih / 2)
        if (bm == null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.rgb(200, 196, 188)
            c.drawRect(frame, p)
            return
        }
        val g = photoGeom(bm, w)
        val bw = g[0]
        val bh = g[1]
        val b = g[2]

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
        shadow.color = Color.WHITE
        shadow.setShadowLayer(dp(7f), dp(1.5f), dp(3f), Color.argb(95, 0, 0, 0))
        c.drawRect(frame, shadow)

        val dst = RectF(-iw / 2 + b, -ih / 2 + b, iw / 2 - b, -ih / 2 + b + bh)
        val bp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(bm, null, dst, bp)

        val line = Paint(Paint.ANTI_ALIAS_FLAG)
        line.style = Paint.Style.STROKE
        line.strokeWidth = dp(0.8f)
        line.color = Color.argb(60, 0, 0, 0)
        c.drawRect(dst, line)

        // a piece of tape holding the photo
        val tilt = ((item.file.hashCode() and 0xFF) % 13 - 6).toFloat()
        val tape = Paint(Paint.ANTI_ALIAS_FLAG)
        tape.color = Color.argb(185, 230, 215, 166)
        c.save()
        c.translate(0f, -ih / 2 + b * 0.4f)
        c.rotate(tilt)
        c.drawRect(-bw * 0.13f, -bw * 0.035f, bw * 0.13f, bw * 0.035f, tape)
        c.restore()
    }

    private fun drawSelection(c: Canvas, iw: Float, ih: Float, scale: Float) {
        val sc = if (scale < 0.05f) 0.05f else scale
        val accent = Color.rgb(79, 124, 255)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG)
        sp.style = Paint.Style.STROKE
        sp.color = accent
        sp.strokeWidth = dp(1.8f) / sc
        sp.pathEffect = DashPathEffect(floatArrayOf(dp(7f) / sc, dp(5f) / sc), 0f)
        val m = dp(4f) / sc
        val r = RectF(-iw / 2 - m, -ih / 2 - m, iw / 2 + m, ih / 2 + m)
        c.drawRect(r, sp)

        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        fill.color = Color.WHITE
        val ring = Paint(Paint.ANTI_ALIAS_FLAG)
        ring.style = Paint.Style.STROKE
        ring.color = accent
        ring.strokeWidth = dp(1.8f) / sc
        val hr = dp(5f) / sc
        val xs = floatArrayOf(r.left, r.right)
        val ys = floatArrayOf(r.top, r.bottom)
        for (x in xs) for (y in ys) {
            c.drawCircle(x, y, hr, fill)
            c.drawCircle(x, y, hr, ring)
        }
    }

    // ---------- paper ----------

    fun drawPage(c: Canvas, w: Float, h: Float, page: Page, number: Int, selected: Item?) {
        c.drawRect(0f, 0f, w, h, paperPaint)

        val gutter = Paint()
        gutter.shader = LinearGradient(
            0f, 0f, w * 0.09f, 0f,
            Color.argb(85, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w * 0.09f, h, gutter)

        val edge = Paint()
        edge.shader = LinearGradient(
            w - dp(5f), 0f, w, 0f,
            Color.argb(0, 0, 0, 0), Color.argb(40, 0, 0, 0), Shader.TileMode.CLAMP
        )
        c.drawRect(w - dp(5f), 0f, w, h, edge)

        val np = Paint(Paint.ANTI_ALIAS_FLAG)
        np.color = Color.rgb(150, 136, 104)
        np.textSize = w * 0.034f
        np.textAlign = Paint.Align.CENTER
        np.typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        c.drawText(number.toString(), w / 2f, h - dp(16f), np)

        for (item in page.items) drawItem(c, w, h, item, item === selected)
    }

    // ---------- cover ----------

    fun drawCover(c: Canvas, w: Float, h: Float) {
        c.drawRect(0f, 0f, w, h, leatherPaint)

        // light from the top, darker toward the bottom
        val shade = Paint()
        shade.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(Color.argb(30, 255, 255, 255), Color.argb(0, 0, 0, 0), Color.argb(80, 0, 0, 0)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, shade)

        // spine
        val spine = Paint()
        spine.shader = LinearGradient(
            0f, 0f, w * 0.095f, 0f,
            intArrayOf(Color.argb(120, 0, 0, 0), Color.argb(40, 0, 0, 0), Color.argb(0, 0, 0, 0)),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w * 0.095f, h, spine)
        val ridge = Paint()
        ridge.strokeWidth = dp(2f)
        ridge.color = Color.argb(70, 0, 0, 0)
        c.drawLine(w * 0.095f, 0f, w * 0.095f, h, ridge)
        ridge.color = Color.argb(50, 255, 255, 255)
        c.drawLine(w * 0.095f + dp(2f), 0f, w * 0.095f + dp(2f), h, ridge)
        ridge.color = Color.argb(60, 0, 0, 0)
        ridge.strokeWidth = dp(1.5f)
        c.drawLine(w * 0.05f, 0f, w * 0.05f, h, ridge)

        // stitched border
        val st = Paint(Paint.ANTI_ALIAS_FLAG)
        st.style = Paint.Style.STROKE
        st.strokeWidth = dp(1.6f)
        st.color = Color.rgb(214, 180, 122)
        st.pathEffect = DashPathEffect(floatArrayOf(dp(7f), dp(5f)), 0f)
        c.drawRoundRect(
            RectF(w * 0.14f, dp(18f), w - dp(18f), h - dp(18f)),
            dp(6f), dp(6f), st
        )

        // gold frame in the middle
        val cx = w * 0.57f
        val fw = w * 0.56f
        val fh = h * 0.22f
        val cy = h * 0.36f
        val gold = Paint(Paint.ANTI_ALIAS_FLAG)
        gold.style = Paint.Style.STROKE
        gold.color = GOLD
        gold.strokeWidth = dp(2.2f)
        c.drawRect(RectF(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2), gold)
        gold.strokeWidth = dp(1f)
        c.drawRect(RectF(cx - fw / 2 + dp(7f), cy - fh / 2 + dp(7f), cx + fw / 2 - dp(7f), cy + fh / 2 - dp(7f)), gold)

        // title
        val title = Paint(Paint.ANTI_ALIAS_FLAG)
        title.color = GOLD
        title.textAlign = Paint.Align.CENTER
        title.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        title.textSize = w * 0.125f
        title.setShadowLayer(dp(1.5f), dp(1f), dp(1.5f), Color.argb(170, 0, 0, 0))
        c.drawText("Album", cx, cy + title.textSize * 0.2f, title)

        val sub = Paint(Paint.ANTI_ALIAS_FLAG)
        sub.color = GOLD
        sub.textAlign = Paint.Align.CENTER
        sub.typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
        sub.textSize = w * 0.042f
        sub.setShadowLayer(dp(1f), dp(0.5f), dp(1f), Color.argb(150, 0, 0, 0))
        c.drawText("memories", cx, cy + fh * 0.33f, sub)

        // small ornament under the frame
        val orn = Paint(Paint.ANTI_ALIAS_FLAG)
        orn.color = GOLD
        orn.strokeWidth = dp(1.2f)
        val oy = cy + fh / 2 + dp(26f)
        c.drawLine(cx - fw * 0.32f, oy, cx - dp(10f), oy, orn)
        c.drawLine(cx + dp(10f), oy, cx + fw * 0.32f, oy, orn)
        c.save()
        c.translate(cx, oy)
        c.rotate(45f)
        c.drawRect(-dp(4f), -dp(4f), dp(4f), dp(4f), orn)
        c.restore()

        // hint
        val hint = Paint(Paint.ANTI_ALIAS_FLAG)
        hint.color = Color.argb(190, 226, 194, 117)
        hint.textAlign = Paint.Align.CENTER
        hint.textSize = w * 0.034f
        c.drawText("اضغط أو اسحب لفتح الدفتر", cx, h - dp(44f), hint)
    }
}
