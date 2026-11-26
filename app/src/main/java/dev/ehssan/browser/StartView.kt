package dev.ehssan.browser

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class StartView(
    ctx: Context,
    private val onOpen: (String) -> Unit,
    private val onSearch: () -> Unit
) : ScrollView(ctx) {

    private val col = LinearLayout(ctx)
    private val density = ctx.resources.displayMetrics.density

    private fun dp(v: Int) = (v * density).toInt()

    private val palette = intArrayOf(
        Color.rgb(79, 124, 255), Color.rgb(236, 91, 120), Color.rgb(52, 190, 140),
        Color.rgb(245, 166, 35), Color.rgb(155, 110, 255), Color.rgb(32, 178, 210)
    )

    private val defaults = listOf(
        "Google" to "https://www.google.com",
        "YouTube" to "https://www.youtube.com",
        "Wikipedia" to "https://www.wikipedia.org",
        "GitHub" to "https://github.com",
        "Reddit" to "https://www.reddit.com",
        "Maps" to "https://maps.google.com",
        "X" to "https://x.com",
        "Gmail" to "https://mail.google.com"
    )

    init {
        setBackgroundColor(Color.rgb(18, 20, 26))
        isFillViewport = true
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(20), dp(36), dp(20), dp(24))
        addView(col, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun round(color: Int, r: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(r).toFloat()
        return g
    }

    private fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    fun refresh(vault: Boolean) {
        col.removeAllViews()
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val accent = if (vault) Color.rgb(155, 110, 255) else Color.rgb(79, 124, 255)
        val accent2 = if (vault) Color.rgb(110, 70, 220) else Color.rgb(52, 190, 140)

        // logo
        val logo = FrameLayout(context)
        val g = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(accent, accent2))
        g.shape = GradientDrawable.OVAL
        logo.background = g
        val ic = IconView(context, if (vault) Ic.LOCK else Ic.SHIELD, Color.WHITE)
        ic.iconDp = 40
        ic.filled = false
        logo.addView(ic, FrameLayout.LayoutParams(dp(84), dp(84)))
        col.addView(logo, lp(dp(84), dp(84)))

        val title = TextView(context)
        title.text = if (vault) "الخزنة" else "Kiosks"
        title.textSize = 30f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(Color.WHITE)
        title.gravity = Gravity.CENTER
        col.addView(title, lp(wrap, wrap).also { it.topMargin = dp(14) })

        val sub = TextView(context)
        sub.text = if (vault) "تصفّح مخفي · لا يُسجَّل في السجل" else "تصفّح خفيف · خاص · بلا إعلانات"
        sub.textSize = 13f
        sub.setTextColor(Color.rgb(154, 163, 178))
        sub.gravity = Gravity.CENTER
        col.addView(sub, lp(wrap, wrap).also { it.topMargin = dp(4) })

        // search pill
        val pill = LinearLayout(context)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.background = round(Color.rgb(38, 43, 54), 28)
        pill.setPadding(dp(18), 0, dp(18), 0)
        val si = IconView(context, Ic.SEARCH, Color.rgb(154, 163, 178))
        si.iconDp = 22
        pill.addView(si, lp(dp(26), dp(26)))
        val hint = TextView(context)
        hint.text = "ابحث في Google أو اكتب عنواناً"
        hint.textSize = 15f
        hint.setTextColor(Color.rgb(154, 163, 178))
        hint.setPadding(dp(12), 0, 0, 0)
        pill.addView(hint, lp(0, wrap, 1f))
        pill.setOnClickListener { onSearch() }
        col.addView(pill, lp(match, dp(54)).also { it.topMargin = dp(28) })

        // stats
        if (!vault) {
            val card = LinearLayout(context)
            card.orientation = LinearLayout.HORIZONTAL
            card.gravity = Gravity.CENTER_VERTICAL
            card.background = round(Color.rgb(30, 34, 44), 18)
            card.setPadding(dp(16), dp(14), dp(16), dp(14))
            val sh = IconView(context, Ic.SHIELD, Color.rgb(52, 211, 153))
            sh.iconDp = 28
            sh.filled = AdBlock.enabled
            card.addView(sh, lp(dp(36), dp(36)))
            val texts = LinearLayout(context)
            texts.orientation = LinearLayout.VERTICAL
            texts.setPadding(dp(12), 0, 0, 0)
            val big = TextView(context)
            val small = TextView(context)
            if (AdBlock.enabled) {
                big.text = "%,d".format(AdBlock.totalBlocked)
                small.text = "إعلان ومتتبّع تم حظره"
            } else {
                big.text = "الحظر متوقف"
                small.text = "فعّله من الإعلانات في الإعدادات"
            }
            big.textSize = 20f
            big.typeface = Typeface.DEFAULT_BOLD
            big.setTextColor(Color.WHITE)
            small.textSize = 12f
            small.setTextColor(Color.rgb(154, 163, 178))
            texts.addView(big)
            texts.addView(small)
            card.addView(texts, lp(0, wrap, 1f))
            col.addView(card, lp(match, wrap).also { it.topMargin = dp(16) })
        }

        // shortcuts
        val items = ArrayList<Pair<String, String>>()
        if (!vault) {
            for (b in Bookmarks.all(context).take(8)) {
                items.add((if (b.title.isNotEmpty()) b.title else b.url) to b.url)
            }
        }
        for (d in defaults) {
            if (items.size >= 8) break
            if (items.none { it.second == d.second }) items.add(d)
        }

        val label = TextView(context)
        label.text = "الوصول السريع"
        label.textSize = 13f
        label.typeface = Typeface.DEFAULT_BOLD
        label.setTextColor(Color.rgb(154, 163, 178))
        label.gravity = Gravity.START
        col.addView(label, lp(match, wrap).also { it.topMargin = dp(24); it.bottomMargin = dp(10) })

        var row: LinearLayout? = null
        for ((i, item) in items.withIndex()) {
            if (i % 4 == 0) {
                row = LinearLayout(context)
                row.orientation = LinearLayout.HORIZONTAL
                col.addView(row, lp(match, wrap).also { p -> p.bottomMargin = dp(10) })
            }
            row?.addView(tile(item.first, item.second), lp(0, wrap, 1f))
        }
        val rem = (4 - items.size % 4) % 4
        for (k in 0 until rem) row?.addView(View(context), lp(0, dp(1), 1f))
    }

    private fun tile(name: String, url: String): View {
        val t = LinearLayout(context)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER_HORIZONTAL
        val letter = TextView(context)
        val first = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        letter.text = first
        letter.textSize = 22f
        letter.typeface = Typeface.DEFAULT_BOLD
        letter.setTextColor(Color.WHITE)
        letter.gravity = Gravity.CENTER
        letter.background = round(palette[Math.abs(name.hashCode()) % palette.size], 18)
        t.addView(letter, lp(dp(56), dp(56)))
        val tv = TextView(context)
        tv.text = name
        tv.textSize = 11f
        tv.setTextColor(Color.rgb(220, 224, 232))
        tv.maxLines = 1
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.gravity = Gravity.CENTER
        tv.setPadding(dp(2), dp(6), dp(2), 0)
        t.addView(tv, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        t.setOnClickListener { onOpen(url) }
        return t
    }
}
