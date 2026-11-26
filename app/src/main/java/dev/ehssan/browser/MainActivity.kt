package dev.ehssan.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import java.net.URLEncoder

class Tab(val id: Long, var url: String, var title: String, var hidden: Boolean) {
    var web: WebView? = null
    var skipLoad = false
    var desktop = false
    var progress = 100
    var start = false
    var thumb: Bitmap? = null
    @Volatile var host = ""
    @Volatile var blocked = 0
}

class MainActivity : Activity() {

    companion object {
        const val BLANK = "about:blank"
        const val FILE_CODE = 11
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    // ---------- state ----------

    private val tabs = ArrayList<Tab>()
    private var current: Tab? = null
    private var locked = true
    private var skipLock = false
    private var pendingUrl: String? = null
    private var switcherVault = false
    private var idCounter = 0L
    private var suppress = false
    private var libTab = 0
    private var darkPages = false
    private var zoom = 100

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null
    private var openSheet: Dialog? = null
    private var panelRebuild: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveTabsNow() }
    private val badgeRunnable = Runnable { if (current != null) updateBars() }

    private val defaultUA: String by lazy { WebSettings.getDefaultUserAgent(this) }
    private val desktopUA: String by lazy {
        defaultUA.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
    }

    // ---------- views ----------

    private lateinit var address: EditText
    private lateinit var siteBtn: IconView
    private lateinit var badge: TextView
    private lateinit var reloadBtn: IconView
    private lateinit var pill: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var webBox: FrameLayout
    private lateinit var startView: StartView
    private lateinit var suggestBox: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var backBtn: IconView
    private lateinit var fwdBtn: IconView
    private lateinit var tabsBtn: IconView
    private lateinit var switcher: FrameLayout
    private lateinit var panel: FrameLayout
    private lateinit var fullBox: FrameLayout
    private lateinit var lock: LockView

    private val barNormal = Color.rgb(24, 27, 34)
    private val barVault = Color.rgb(35, 26, 61)
    private val chipColor = Color.rgb(38, 43, 54)
    private val vaultPill = Color.rgb(54, 41, 88)
    private val cardColor = Color.rgb(30, 34, 44)
    private val textMain = Color.rgb(237, 239, 244)
    private val textSub = Color.rgb(154, 163, 178)
    private val accent = Color.rgb(79, 124, 255)
    private val green = Color.rgb(52, 211, 153)
    private val palette = intArrayOf(
        Color.rgb(79, 124, 255), Color.rgb(236, 91, 120), Color.rgb(52, 190, 140),
        Color.rgb(245, 166, 35), Color.rgb(155, 110, 255), Color.rgb(32, 178, 210)
    )

    // ---------- helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(radiusDp).toFloat()
        return d
    }

    private fun lin(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)

    private fun ripple(v: View) {
        val mask = GradientDrawable()
        mask.setColor(Color.WHITE)
        mask.cornerRadius = dp(14).toFloat()
        v.background = RippleDrawable(ColorStateList.valueOf(Color.argb(50, 255, 255, 255)), null, mask)
    }

    private fun icon(kind: Int, sizeDp: Int = 24, tint: Int = textMain, onClick: (() -> Unit)? = null): IconView {
        val v = IconView(this, kind, tint)
        v.iconDp = sizeDp
        if (onClick != null) {
            v.setOnClickListener { onClick() }
            ripple(v)
        }
        return v
    }

    private fun nextId(): Long {
        idCounter++
        return System.currentTimeMillis() * 10 + idCounter % 10
    }

    private fun hostOf(url: String): String {
        val h = try {
            Uri.parse(url).host
        } catch (e: Exception) {
            null
        }
        return (h ?: url).removePrefix("www.")
    }

    private fun tint(s: String) = palette[Math.abs(s.hashCode()) % palette.size]

    private fun engineUrl(q: String): String {
        val e = URLEncoder.encode(q, "UTF-8")
        return when (Prefs.str(this, "engine", "google")) {
            "ddg" -> "https://duckduckgo.com/?q=$e"
            "bing" -> "https://www.bing.com/search?q=$e"
            else -> "https://www.google.com/search?q=$e"
        }
    }

    private fun engineName() = when (Prefs.str(this, "engine", "google")) {
        "ddg" -> "DuckDuckGo"
        "bing" -> "Bing"
        else -> "Google"
    }

    private fun resolve(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return "https://www.google.com"
        if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:")) return t
        val looksLikeHost = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost"))
        if (looksLikeHost) return "https://$t"
        return engineUrl(t)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun showKeyboard(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun chip(label: String, active: Boolean = false, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = 14f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.background = rounded(if (active) accent else Color.argb(60, 255, 255, 255), 12)
        t.setPadding(dp(14), dp(8), dp(14), dp(8))
        t.setOnClickListener { onClick() }
        return t
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = sizeSp
        t.setTextColor(color)
        if (bold) t.typeface = Typeface.DEFAULT_BOLD
        return t
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = barNormal
        window.navigationBarColor = barNormal

        AdBlock.init(this)
        darkPages = Prefs.bool(this, "darkpages", false)
        zoom = Prefs.int(this, "zoom", 100)

        buildUi()

        val (recs, curId) = Store.load(this)
        for (r in recs) {
            val t = Tab(r.id, r.url, r.title, r.hidden)
            t.host = hostOf(r.url)
            tabs.add(t)
        }
        if (tabs.none { !it.hidden }) tabs.add(blankTab(false))
        val start = tabs.firstOrNull { it.id == curId && !it.hidden } ?: tabs.first { !it.hidden }
        select(start)

        pendingUrl = intent?.dataString
        showLock(false)

        val week = 7L * 24 * 3600 * 1000
        if (AdBlock.enabled && System.currentTimeMillis() - AdBlock.updatedAt(this) > week) {
            AdBlock.update(this) { }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val u = intent.dataString
        if (u != null) {
            if (locked) pendingUrl = u else newTab(u, false)
        }
    }

    override fun onPause() {
        super.onPause()
        saveTabsNow()
        if (!skipLock) lockNow()
    }

    override fun onResume() {
        super.onResume()
        skipLock = false
        if (locked) {
            if (!lock.isShowing) showLock(false)
            lock.maybeAutoBio()
        }
    }

    // ---------- UI construction ----------

    private fun buildUi() {
        siteBtn = icon(Ic.SEARCH, 20, textSub) { showSiteSheet() }

        address = EditText(this)
        address.setSingleLine(true)
        address.textSize = 15f
        address.setTextColor(textMain)
        address.setHintTextColor(textSub)
        address.hint = "ابحث أو اكتب عنواناً"
        address.setBackgroundColor(Color.TRANSPARENT)
        address.setPadding(0, 0, 0, 0)
        address.textDirection = View.TEXT_DIRECTION_LTR
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        address.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER)
            ) {
                loadInput(address.text.toString())
                true
            } else false
        }
        address.setOnFocusChangeListener { _, focused ->
            if (focused) {
                suppress = true
                val t = current
                address.setText(if (t == null || t.start || t.url == BLANK) "" else t.url)
                suppress = false
                address.post { address.selectAll() }
                updateSuggestions("")
            } else {
                suggestBox.visibility = View.GONE
                updateAddress()
            }
        }
        address.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!suppress && address.hasFocus()) updateSuggestions(s?.toString() ?: "")
            }
        })

        badge = label("", 11f, green, true)
        badge.gravity = Gravity.CENTER
        badge.setPadding(dp(6), 0, dp(6), 0)
        badge.visibility = View.GONE
        badge.setOnClickListener { showSiteSheet() }

        reloadBtn = icon(Ic.RELOAD, 20, textMain) { reloadOrStop() }

        pill = LinearLayout(this)
        pill.orientation = LinearLayout.HORIZONTAL
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.background = rounded(chipColor, 22)
        pill.addView(siteBtn, lin(dp(40), dp(44)))
        pill.addView(address, lin(0, dp(44), 1f))
        pill.addView(badge, lin(WRAP, dp(44)))
        pill.addView(reloadBtn, lin(dp(40), dp(44)))

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.layoutDirection = View.LAYOUT_DIRECTION_LTR
        topBar.setPadding(dp(10), dp(8), dp(10), dp(8))
        topBar.addView(pill, lin(0, dp(44), 1f))

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        progressBar.progressTintList = ColorStateList.valueOf(accent)
        progressBar.visibility = View.GONE

        webBox = FrameLayout(this)
        webBox.setBackgroundColor(Color.rgb(18, 20, 26))
        webBox.isFocusableInTouchMode = true

        startView = StartView(this, { url -> loadInput(url) }, { focusAddress() })
        startView.visibility = View.GONE
        webBox.addView(startView, FrameLayout.LayoutParams(MATCH, MATCH))

        suggestBox = LinearLayout(this)
        suggestBox.orientation = LinearLayout.VERTICAL
        val sg = GradientDrawable()
        sg.setColor(Color.rgb(28, 31, 40))
        val sr = dp(18).toFloat()
        sg.cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, sr, sr, sr, sr)
        suggestBox.background = sg
        suggestBox.elevation = dp(8).toFloat()
        suggestBox.visibility = View.GONE
        webBox.addView(suggestBox, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        // find in page bar
        findInput = EditText(this)
        findInput.setSingleLine(true)
        findInput.textSize = 15f
        findInput.setTextColor(textMain)
        findInput.setHintTextColor(textSub)
        findInput.hint = "بحث في الصفحة"
        findInput.setBackgroundColor(Color.TRANSPARENT)
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                val w = current?.web
                if (q.isEmpty()) {
                    w?.clearMatches()
                    findCount.text = ""
                } else {
                    w?.findAllAsync(q)
                }
            }
        })
        findCount = label("", 12f, textSub)
        findBar = LinearLayout(this)
        findBar.orientation = LinearLayout.HORIZONTAL
        findBar.gravity = Gravity.CENTER_VERTICAL
        findBar.setBackgroundColor(Color.rgb(28, 31, 40))
        findBar.setPadding(dp(14), 0, dp(6), 0)
        findBar.visibility = View.GONE
        findBar.addView(findInput, lin(0, dp(48), 1f))
        findBar.addView(findCount, lin(WRAP, WRAP))
        findBar.addView(icon(Ic.UP, 20) { current?.web?.findNext(false) }, lin(dp(42), dp(48)))
        findBar.addView(icon(Ic.DOWN, 20) { current?.web?.findNext(true) }, lin(dp(42), dp(48)))
        findBar.addView(icon(Ic.CLOSE, 20) { closeFind() }, lin(dp(42), dp(48)))

        // bottom bar
        backBtn = icon(Ic.BACK, 26) { goBack() }
        fwdBtn = icon(Ic.FWD, 26) { goForward() }
        val homeBtn = icon(Ic.HOME, 24) { goHome() }
        tabsBtn = icon(Ic.TABS, 26) { showSwitcher(false) }
        tabsBtn.setOnLongClickListener {
            lock.showUnlock("افتح الخزنة", true, true, { showSwitcher(true) }, null, true)
            true
        }
        val menuBtn = icon(Ic.MENU, 24) { showMenu() }

        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.HORIZONTAL
        bottomBar.layoutDirection = View.LAYOUT_DIRECTION_LTR
        bottomBar.gravity = Gravity.CENTER_VERTICAL
        for (b in listOf<View>(backBtn, fwdBtn, homeBtn, tabsBtn, menuBtn)) {
            bottomBar.addView(b, lin(0, dp(54), 1f))
        }

        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.addView(topBar, lin(MATCH, WRAP))
        content.addView(progressBar, lin(MATCH, dp(2)))
        content.addView(webBox, lin(MATCH, 0, 1f))
        content.addView(findBar, lin(MATCH, WRAP))
        content.addView(bottomBar, lin(MATCH, WRAP))

        switcher = FrameLayout(this)
        switcher.visibility = View.GONE
        switcher.isClickable = true

        panel = FrameLayout(this)
        panel.setBackgroundColor(Color.rgb(18, 20, 26))
        panel.visibility = View.GONE
        panel.isClickable = true

        fullBox = FrameLayout(this)
        fullBox.setBackgroundColor(Color.BLACK)
        fullBox.visibility = View.GONE

        lock = LockView(this)

        val root = FrameLayout(this)
        root.addView(content, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(switcher, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(panel, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(fullBox, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(lock, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
    }

    private fun focusAddress() {
        address.requestFocus()
        address.post { showKeyboard(address) }
    }

    private fun updateAddress() {
        if (address.hasFocus()) return
        val t = current ?: return
        suppress = true
        address.setText(if (t.start || t.url == BLANK) "" else hostOf(t.url))
        suppress = false
    }

    private fun updateBars() {
        val t = current ?: return
        val w = t.web
        val vault = t.hidden
        val bg = if (vault) barVault else barNormal
        topBar.setBackgroundColor(bg)
        bottomBar.setBackgroundColor(bg)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        pill.background = rounded(if (vault) vaultPill else chipColor, 22)
        updateAddress()

        val canBack = if (t.start) (t.url != BLANK || tabs.count { it.hidden == t.hidden } > 1)
        else (w != null && w.canGoBack())
        backBtn.alpha = if (canBack) 1f else 0.35f
        fwdBtn.alpha = if (!t.start && w != null && w.canGoForward()) 1f else 0.35f
        tabsBtn.label = tabs.count { !it.hidden }.toString()
        tabsBtn.invalidate()

        val loading = t.progress in 1..99
        reloadBtn.kind = if (loading) Ic.CLOSE else Ic.RELOAD
        reloadBtn.alpha = if (t.start) 0.3f else 1f
        reloadBtn.invalidate()

        if (t.start || t.url == BLANK) {
            siteBtn.kind = Ic.SEARCH
            siteBtn.tint = textSub
        } else {
            siteBtn.kind = Ic.LOCK
            siteBtn.tint = if (t.url.startsWith("https://")) green else Color.rgb(245, 166, 35)
        }
        siteBtn.invalidate()

        if (AdBlock.enabled && t.blocked > 0 && !t.start && !address.hasFocus()) {
            badge.text = t.blocked.toString()
            badge.visibility = View.VISIBLE
        } else {
            badge.visibility = View.GONE
        }

        if (loading) {
            progressBar.visibility = View.VISIBLE
            progressBar.progress = t.progress
        } else {
            progressBar.visibility = View.GONE
        }
        startView.visibility = if (t.start) View.VISIBLE else View.GONE
    }

    // ---------- navigation ----------

    private fun loadInput(text: String) {
        val t = current ?: return
        t.start = false
        val w = ensureWeb(t)
        w.loadUrl(resolve(text))
        address.clearFocus()
        webBox.requestFocus()
        hideKeyboard()
        updateBars()
    }

    private fun reloadOrStop() {
        val t = current ?: return
        if (t.start) return
        val w = t.web ?: return
        if (t.progress in 1..99) {
            w.stopLoading()
            t.progress = 100
            updateBars()
        } else {
            w.reload()
        }
    }

    private fun goHome() {
        val t = current ?: return
        t.start = true
        startView.refresh(t.hidden)
        address.clearFocus()
        hideKeyboard()
        updateBars()
    }

    private fun goBack(): Boolean {
        val t = current ?: return false
        if (t.start) {
            if (t.url != BLANK) {
                t.start = false
                updateBars()
                return true
            }
            if (tabs.count { it.hidden == t.hidden } > 1) {
                closeTab(t)
                return true
            }
            return false
        }
        val w = t.web
        if (w != null && w.canGoBack()) {
            w.goBack()
            return true
        }
        return false
    }

    private fun goForward() {
        val t = current ?: return
        val w = t.web ?: return
        if (!t.start && w.canGoForward()) w.goForward()
    }

    // ---------- suggestions ----------

    private fun suggestRow(kind: Int, title: String, sub: String?, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(14), dp(10), dp(14), dp(10))
        row.layoutDirection = View.LAYOUT_DIRECTION_LTR
        row.addView(icon(kind, 20, textSub), lin(dp(28), dp(28)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, 0, 0)
        val a = label(title, 14f, textMain)
        a.maxLines = 1
        a.ellipsize = TextUtils.TruncateAt.END
        col.addView(a)
        if (sub != null) {
            val b = label(sub, 12f, textSub)
            b.maxLines = 1
            b.ellipsize = TextUtils.TruncateAt.END
            col.addView(b)
        }
        row.addView(col, lin(0, WRAP, 1f))
        row.setOnClickListener { onClick() }
        ripple(row)
        return row
    }

    private fun updateSuggestions(q: String) {
        suggestBox.removeAllViews()
        val t = q.trim()
        if (t.isEmpty() || !address.hasFocus()) {
            suggestBox.visibility = View.GONE
            return
        }
        suggestBox.addView(suggestRow(Ic.SEARCH, t, "بحث " + engineName()) { loadInput(t) })
        val low = t.lowercase()
        val seen = HashSet<String>()
        val rows = ArrayList<Triple<Int, Entry, Boolean>>()
        for (e in Bookmarks.all(this)) {
            if ((e.title.lowercase().contains(low) || e.url.lowercase().contains(low)) && seen.add(e.url)) {
                rows.add(Triple(Ic.STAR, e, true))
            }
        }
        for (e in History.all(this)) {
            if ((e.title.lowercase().contains(low) || e.url.lowercase().contains(low)) && seen.add(e.url)) {
                rows.add(Triple(Ic.CLOCK, e, false))
            }
        }
        for (r in rows.take(5)) {
            val e = r.second
            suggestBox.addView(
                suggestRow(r.first, if (e.title.isNotEmpty()) e.title else hostOf(e.url), e.url) { loadInput(e.url) }
            )
        }
        suggestBox.visibility = View.VISIBLE
    }

    // ---------- find in page ----------

    private fun openFind() {
        val t = current ?: return
        if (t.start) return
        findBar.visibility = View.VISIBLE
        findInput.setText("")
        findInput.requestFocus()
        findInput.post { showKeyboard(findInput) }
    }

    private fun closeFind() {
        if (findBar.visibility != View.VISIBLE) return
        current?.web?.clearMatches()
        findBar.visibility = View.GONE
        findInput.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(findInput.windowToken, 0)
    }

    // ---------- tabs & webviews ----------

    private fun blankTab(hidden: Boolean): Tab {
        val t = Tab(nextId(), BLANK, "", hidden)
        t.skipLoad = true
        t.start = true
        return t
    }

    private fun applyWebSettings(w: WebView, tab: Tab) {
        val s = w.settings
        s.textZoom = zoom
        s.userAgentString = if (tab.desktop) desktopUA else defaultUA
        s.cacheMode = if (tab.hidden) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 33) {
            s.isAlgorithmicDarkeningAllowed = darkPages
        } else {
            s.forceDark = if (darkPages) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, !AdBlock.enabled)
    }

    private fun inject(w: WebView, tab: Tab) {
        val ads = AdBlock.enabled && !AdBlock.isAllowed(tab.host)
        val ck = AdBlock.hideCookies
        if (ads || ck) w.evaluateJavascript(AdBlock.script(ads, ck), null)
    }

    private fun errorPage(desc: String, url: String): String {
        val safe = desc.replace("<", "&lt;").replace(">", "&gt;")
        val u = url.replace("<", "&lt;").replace(">", "&gt;")
        return "<html><head><meta name='viewport' content='width=device-width,initial-scale=1'></head>" +
            "<body style='background:#12141a;color:#edeff4;font-family:sans-serif;text-align:center;padding:64px 24px'>" +
            "<div style='font-size:56px'>&#9888;</div>" +
            "<h2>تعذّر الوصول إلى الصفحة</h2>" +
            "<p style='color:#9aa3b2;word-break:break-all'>$u</p>" +
            "<p style='color:#9aa3b2'>$safe</p>" +
            "<button onclick='location.reload()' style='margin-top:24px;padding:12px 28px;border:0;border-radius:12px;" +
            "background:#4f7cff;color:#fff;font-size:16px'>إعادة المحاولة</button></body></html>"
    }

    private fun configure(w: WebView, tab: Tab) {
        val s = w.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.mediaPlaybackRequiresUserGesture = true
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.safeBrowsingEnabled = true
        s.setGeolocationEnabled(false)
        applyWebSettings(w, tab)

        w.setFindListener { active, total, done ->
            if (done && tab === current) {
                findCount.text = if (total == 0) "0" else "${active + 1}/$total"
            }
        }

        w.setOnLongClickListener {
            val hit = w.hitTestResult
            when (hit.type) {
                WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                    val extra = hit.extra
                    val isImg = hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                    val h = object : Handler(Looper.getMainLooper()) {
                        override fun handleMessage(m: Message) {
                            val u = m.data?.getString("url") ?: extra
                            if (u != null) showLinkSheet(u, tab.hidden, isImg)
                        }
                    }
                    w.requestFocusNodeHref(h.obtainMessage())
                    true
                }
                WebView.HitTestResult.IMAGE_TYPE -> {
                    val u = hit.extra
                    if (u != null && u.startsWith("http")) {
                        showLinkSheet(u, tab.hidden, true)
                        true
                    } else false
                }
                else -> false
            }
        }

        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null && url != BLANK) {
                    tab.url = url
                    tab.host = hostOf(url)
                    tab.start = false
                }
                tab.blocked = 0
                tab.progress = 5
                if (tab === current) updateBars()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                if (view != null) inject(view, tab)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null && url != BLANK) {
                    tab.url = url
                    tab.host = hostOf(url)
                }
                tab.title = view?.title ?: tab.url
                tab.progress = 100
                if (view != null) inject(view, tab)
                if (!tab.hidden && tab.url.startsWith("http")) {
                    History.add(
                        this@MainActivity,
                        Entry(tab.url, if (tab.title.isNotEmpty()) tab.title else tab.host, System.currentTimeMillis())
                    )
                }
                if (tab === current) updateBars()
                saveTabs()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                val r = request ?: return
                if (!r.isForMainFrame || view == null) return
                val d = error?.description?.toString() ?: ""
                val u = r.url.toString()
                view.loadDataWithBaseURL(u, errorPage(d, u), "text/html", "utf-8", u)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val r = request ?: return null
                if (!AdBlock.enabled || r.isForMainFrame) return null
                if (AdBlock.isBlocked(r.url.host) && !AdBlock.isAllowed(tab.host)) {
                    tab.blocked = tab.blocked + 1
                    AdBlock.totalBlocked = AdBlock.totalBlocked + 1
                    handler.removeCallbacks(badgeRunnable)
                    handler.postDelayed(badgeRunnable, 250)
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url ?: return false
                val scheme = u.scheme ?: return false
                if (scheme == "http" || scheme == "https" || scheme == "about" ||
                    scheme == "data" || scheme == "blob" || scheme == "javascript"
                ) return false
                if (scheme == "file" || scheme == "content") return true
                if (tab.hidden) {
                    toast("تم منع فتح تطبيق خارجي من تاب مخفي")
                    return true
                }
                try {
                    val i = if (scheme == "intent") {
                        val x = Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME)
                        x.addCategory(Intent.CATEGORY_BROWSABLE)
                        x.component = null
                        x.selector = null
                        x
                    } else {
                        Intent(Intent.ACTION_VIEW, u)
                    }
                    skipLock = true
                    startActivity(i)
                } catch (e: Exception) {
                    // nothing can open it
                }
                return true
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                tab.progress = newProgress
                if (tab === current) updateBars()
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (title != null) tab.title = title
            }

            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?
            ): Boolean {
                if (!isUserGesture) return false
                val msg = resultMsg ?: return false
                val transport = msg.obj as? WebView.WebViewTransport ?: return false
                val t = newTab(null, tab.hidden)
                transport.webView = t.web
                msg.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                if (filePathCallback == null || fileChooserParams == null) return false
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                return try {
                    skipLock = true
                    @Suppress("DEPRECATION")
                    startActivityForResult(fileChooserParams.createIntent(), FILE_CODE)
                    true
                } catch (e: Exception) {
                    fileCallback = null
                    false
                }
            }

            @Suppress("DEPRECATION")
            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                customView = view
                customCb = callback
                fullBox.addView(view)
                fullBox.visibility = View.VISIBLE
                window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            }

            override fun onHideCustomView() {
                leaveFullscreen()
            }
        }

        w.setDownloadListener { url, ua, cd, mime, _ ->
            if (tab.hidden) {
                toast("التنزيل غير متاح في التابات المخفية")
            } else {
                try {
                    val req = DownloadManager.Request(Uri.parse(url))
                    req.setMimeType(mime)
                    req.addRequestHeader("User-Agent", ua)
                    val cookie = CookieManager.getInstance().getCookie(url)
                    if (cookie != null) req.addRequestHeader("Cookie", cookie)
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    req.setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, cd, mime)
                    )
                    (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    toast("بدأ التنزيل")
                } catch (e: Exception) {
                    toast("تعذر التنزيل")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun leaveFullscreen() {
        val v = customView ?: return
        fullBox.removeView(v)
        fullBox.visibility = View.GONE
        customView = null
        customCb?.onCustomViewHidden()
        customCb = null
        window.decorView.systemUiVisibility = 0
    }

    private fun ensureWeb(tab: Tab): WebView {
        val existing = tab.web
        if (existing != null) return existing
        val w = WebView(this)
        configure(w, tab)
        tab.web = w
        if (!tab.skipLoad) w.loadUrl(tab.url)
        return w
    }

    private fun capture(t: Tab) {
        if (t.hidden || t.start) {
            t.thumb = null
            return
        }
        val w = t.web ?: return
        if (w.width <= 0 || w.height <= 0 || w.parent == null) return
        try {
            val tw = (resources.displayMetrics.widthPixels - dp(40)) / 2
            val th = dp(150)
            val scale = tw.toFloat() / w.width
            val b = Bitmap.createBitmap(tw, th, Bitmap.Config.RGB_565)
            val c = Canvas(b)
            c.drawColor(Color.WHITE)
            c.scale(scale, scale)
            w.draw(c)
            t.thumb = b
        } catch (e: Throwable) {
            // keep old thumbnail
        }
    }

    private fun select(tab: Tab) {
        val old = current
        if (old != null && old !== tab) {
            capture(old)
            val ow = old.web
            if (ow != null) {
                webBox.removeView(ow)
                ow.onPause()
            }
        }
        closeFind()
        current = tab
        val w = ensureWeb(tab)
        (w.parent as? ViewGroup)?.removeView(w)
        webBox.addView(w, 0, FrameLayout.LayoutParams(MATCH, MATCH))
        w.onResume()
        if (tab.start) startView.refresh(tab.hidden)
        address.clearFocus()
        updateBars()
        saveTabs()
    }

    private fun newTab(url: String?, hidden: Boolean): Tab {
        val t: Tab
        if (url != null && url.isEmpty()) {
            t = blankTab(hidden)
        } else {
            t = Tab(nextId(), url ?: BLANK, "", hidden)
            t.skipLoad = (url == null)
            if (url != null) t.host = hostOf(url)
        }
        tabs.add(t)
        select(t)
        return t
    }

    private fun destroyWeb(tab: Tab) {
        val w = tab.web ?: return
        (w.parent as? ViewGroup)?.removeView(w)
        w.destroy()
        tab.web = null
    }

    private fun closeTab(tab: Tab) {
        val wasCurrent = tab === current
        val idx = tabs.indexOf(tab)
        tabs.remove(tab)
        destroyWeb(tab)
        tab.thumb = null
        if (wasCurrent) {
            current = null
            var next = tabs.getOrNull(idx)
            if (next == null || next.hidden != tab.hidden) {
                next = tabs.lastOrNull { it.hidden == tab.hidden }
            }
            if (next == null) next = tabs.firstOrNull { !it.hidden }
            if (next == null) {
                next = blankTab(false)
                tabs.add(next)
            }
            select(next)
        }
        saveTabs()
        updateBars()
        if (switcher.visibility == View.VISIBLE) buildSwitcher()
    }

    private fun closeAllNormal() {
        val normal = tabs.filter { !it.hidden }
        for (t in normal) {
            destroyWeb(t)
            tabs.remove(t)
        }
        val n = blankTab(false)
        tabs.add(n)
        current = null
        select(n)
        buildSwitcher()
    }

    private fun hideCurrent() {
        val t = current ?: return
        if (t.hidden) return
        t.hidden = true
        t.thumb = null
        t.web?.settings?.cacheMode = WebSettings.LOAD_NO_CACHE
        var next = tabs.firstOrNull { !it.hidden }
        if (next == null) {
            next = blankTab(false)
            tabs.add(next)
        }
        select(next)
        toast("انتقل للخزنة")
    }

    private fun unhide(t: Tab) {
        t.hidden = false
        t.web?.settings?.cacheMode = WebSettings.LOAD_DEFAULT
        saveTabs()
        updateBars()
        if (switcher.visibility == View.VISIBLE) buildSwitcher()
    }

    private fun toggleDesktop(t: Tab) {
        t.desktop = !t.desktop
        val w = t.web ?: return
        w.settings.userAgentString = if (t.desktop) desktopUA else defaultUA
        w.reload()
    }

    // ---------- saving ----------

    private fun saveTabs() {
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 600)
    }

    private fun saveTabsNow() {
        handler.removeCallbacks(saveRunnable)
        val recs = tabs.filter { it.url != BLANK }
            .map { TabRec(it.id, it.url, it.title, it.hidden) }
        val cur = current
        Store.save(this, recs, if (cur != null && !cur.hidden) cur.id else 0L)
        AdBlock.persist(this)
    }

    // ---------- lock ----------

    private fun showLock(auto: Boolean) {
        if (!Pin.isSet(this)) {
            lock.showSetup(false, { unlocked() }, null)
        } else {
            lock.showUnlock("افتح المتصفح", true, false, { unlocked() }, null, auto)
        }
    }

    private fun lockNow() {
        if (locked) return
        locked = true
        openSheet?.dismiss()
        closePanel()
        hideSwitcher()
        closeFind()
        address.clearFocus()
        val c = current
        if (c != null && c.hidden) {
            var n = tabs.firstOrNull { !it.hidden }
            if (n == null) {
                n = blankTab(false)
                tabs.add(n)
            }
            select(n)
        }
        // wipe vault pages from memory; they reload when opened again
        for (t in tabs) {
            if (t.hidden) {
                destroyWeb(t)
                t.thumb = null
                t.skipLoad = false
            }
        }
        current?.web?.onPause()
        showLock(false)
    }

    private fun unlocked() {
        locked = false
        current?.web?.onResume()
        updateBars()
        val u = pendingUrl
        if (u != null) {
            pendingUrl = null
            newTab(u, false)
        }
    }

    private fun changePin() {
        lock.showUnlock("الرمز الحالي", false, true, {
            lock.showSetup(true, { toast("تم تغيير الرمز") }, null)
        }, null, false)
    }

    // ---------- tab switcher ----------

    private fun showSwitcher(vault: Boolean) {
        current?.let { capture(it) }
        switcherVault = vault
        buildSwitcher()
        switcher.visibility = View.VISIBLE
    }

    private fun hideSwitcher() {
        switcher.visibility = View.GONE
        switcher.removeAllViews()
    }

    private fun buildSwitcher() {
        switcher.removeAllViews()
        val vault = switcherVault
        val list = tabs.filter { it.hidden == vault }
        switcher.setBackgroundColor(if (vault) Color.rgb(24, 18, 40) else Color.rgb(18, 20, 26))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(16), dp(14), dp(12), dp(10))
        val title = label((if (vault) "الخزنة" else "التابات") + " · " + list.size, 20f, Color.WHITE, true)
        header.addView(title, lin(0, WRAP, 1f))
        if (!vault) {
            val all = chip("إغلاق الكل") { closeAllNormal() }
            header.addView(all, lin(WRAP, WRAP).also { it.marginEnd = dp(8) })
        }
        val plus = chip("＋") {
            newTab("", vault)
            hideSwitcher()
        }
        header.addView(plus, lin(WRAP, WRAP))
        val done = chip("تم", true) { hideSwitcher() }
        header.addView(done, lin(WRAP, WRAP).also { it.marginStart = dp(8) })
        col.addView(header)

        val scroll = ScrollView(this)
        val grid = LinearLayout(this)
        grid.orientation = LinearLayout.VERTICAL
        grid.setPadding(dp(8), dp(4), dp(8), dp(24))
        var row: LinearLayout? = null
        for ((i, t) in list.withIndex()) {
            if (i % 2 == 0) {
                row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                grid.addView(row)
            }
            val cp = lin(0, WRAP, 1f)
            cp.setMargins(dp(4), dp(4), dp(4), dp(4))
            row?.addView(tabCard(t, vault), cp)
        }
        if (list.size % 2 == 1) {
            row?.addView(View(this), lin(0, dp(1), 1f))
        }
        if (list.isEmpty()) {
            val e = label(if (vault) "الخزنة فارغة" else "لا توجد تابات", 15f, textSub)
            e.gravity = Gravity.CENTER
            e.setPadding(0, dp(80), 0, 0)
            grid.addView(e, lin(MATCH, WRAP))
        }
        scroll.addView(grid)
        col.addView(scroll, lin(MATCH, 0, 1f))

        switcher.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun tabCard(t: Tab, vault: Boolean): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(if (vault) Color.rgb(43, 33, 71) else cardColor)
        bg.cornerRadius = dp(16).toFloat()
        if (t === current) bg.setStroke(dp(2), accent)
        card.background = bg
        card.clipToOutline = true
        card.setOnClickListener {
            select(t)
            hideSwitcher()
        }

        val top = FrameLayout(this)
        val thumb = t.thumb
        if (thumb != null && !vault) {
            val iv = ImageView(this)
            iv.setImageBitmap(thumb)
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
            top.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            top.setBackgroundColor(if (vault) Color.rgb(55, 42, 92) else Color.rgb(36, 40, 52))
            val ic = IconView(this, if (vault) Ic.LOCK else Ic.SEARCH, Color.argb(160, 255, 255, 255))
            ic.iconDp = 34
            top.addView(ic, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        val x = icon(Ic.CLOSE, 16, Color.WHITE) { closeTab(t) }
        x.background = rounded(Color.argb(150, 0, 0, 0), 14)
        top.addView(x, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.TOP or Gravity.END).also {
            it.setMargins(dp(6), dp(6), dp(6), dp(6))
        })
        card.addView(top, lin(MATCH, dp(150)))

        val info = LinearLayout(this)
        info.orientation = LinearLayout.VERTICAL
        info.setPadding(dp(12), dp(8), dp(12), dp(10))
        val name = label(
            if (t.start) "تاب جديد" else if (t.title.isNotEmpty()) t.title else hostOf(t.url),
            13f, Color.WHITE, true
        )
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        info.addView(name)
        val sub = label(if (t.start) "" else hostOf(t.url), 11f, textSub)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        info.addView(sub)
        if (vault) {
            val back = chip("إرجاع للتابات العادية") { unhide(t) }
            back.textSize = 11f
            info.addView(back, lin(WRAP, WRAP).also { it.topMargin = dp(8) })
        }
        card.addView(info)
        return card
    }

    // ---------- bottom sheets ----------

    private fun showSheet(build: (Dialog) -> View) {
        openSheet?.dismiss()
        val d = Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
        val wrap = FrameLayout(this)
        val g = GradientDrawable()
        g.setColor(Color.rgb(28, 31, 40))
        val r = dp(24).toFloat()
        g.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        wrap.background = g
        wrap.setPadding(dp(16), dp(10), dp(16), dp(20))
        val inner = LinearLayout(this)
        inner.orientation = LinearLayout.VERTICAL
        val handle = View(this)
        handle.background = rounded(Color.argb(70, 255, 255, 255), 3)
        inner.addView(handle, lin(dp(40), dp(4)).also {
            it.gravity = Gravity.CENTER_HORIZONTAL
            it.bottomMargin = dp(14)
        })
        inner.addView(build(d))
        wrap.addView(inner, FrameLayout.LayoutParams(MATCH, WRAP))
        d.setContentView(wrap)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(MATCH, WRAP)
            w.setGravity(Gravity.BOTTOM)
            w.decorView.setPadding(0, 0, 0, 0)
        }
        d.setOnDismissListener { if (openSheet === d) openSheet = null }
        openSheet = d
        d.show()
    }

    private class MenuItem(val kind: Int, val label: String, val active: Boolean, val action: () -> Unit)

    private fun menuCell(m: MenuItem, d: Dialog): View {
        val cell = LinearLayout(this)
        cell.orientation = LinearLayout.VERTICAL
        cell.gravity = Gravity.CENTER_HORIZONTAL
        cell.setPadding(0, dp(6), 0, dp(10))
        val circle = FrameLayout(this)
        circle.background = rounded(if (m.active) accent else chipColor, 28)
        val ic = IconView(this, m.kind, Color.WHITE)
        ic.iconDp = 24
        ic.filled = m.active && (m.kind == Ic.STAR || m.kind == Ic.MOON)
        circle.addView(ic, FrameLayout.LayoutParams(dp(56), dp(56)))
        cell.addView(circle, lin(dp(56), dp(56)))
        val tv = label(m.label, 11f, Color.rgb(220, 224, 232))
        tv.gravity = Gravity.CENTER
        tv.maxLines = 2
        tv.setPadding(dp(2), dp(6), dp(2), 0)
        cell.addView(tv, lin(MATCH, WRAP))
        cell.setOnClickListener {
            d.dismiss()
            m.action()
        }
        return cell
    }

    private fun showMenu() {
        val t = current ?: return
        val items = ArrayList<MenuItem>()
        items.add(MenuItem(Ic.PLUS, "تاب جديد", false) { newTab("", t.hidden) })
        val canMark = !t.hidden && !t.start && t.url.startsWith("http")
        if (canMark) {
            val marked = Bookmarks.has(this, t.url)
            items.add(MenuItem(Ic.STAR, if (marked) "إزالة من المفضلة" else "إضافة للمفضلة", marked) {
                val title = if (t.title.isNotEmpty()) t.title else t.host
                val now = Bookmarks.toggle(this, t.url, title)
                toast(if (now) "أُضيف للمفضلة" else "أُزيل من المفضلة")
            })
        }
        if (!t.hidden) items.add(MenuItem(Ic.CLOCK, "المفضلة والسجل", false) { openPanel { buildLibrary() } })
        if (!t.start) items.add(MenuItem(Ic.SEARCH, "بحث في الصفحة", false) { openFind() })
        if (!t.hidden) {
            items.add(MenuItem(Ic.LOCK, "إخفاء التاب", false) { hideCurrent() })
        } else {
            items.add(MenuItem(Ic.LOCK, "إرجاع التاب", false) { unhide(t) })
        }
        if (!t.start) {
            items.add(MenuItem(Ic.MONITOR, "سطح المكتب", t.desktop) { toggleDesktop(t) })
            items.add(MenuItem(Ic.MOON, "الوضع الداكن", darkPages) { setDark(!darkPages) })
            items.add(MenuItem(Ic.SHARE, "مشاركة", false) {
                val i = Intent(Intent.ACTION_SEND)
                i.type = "text/plain"
                i.putExtra(Intent.EXTRA_TEXT, t.url)
                skipLock = true
                startActivity(Intent.createChooser(i, "مشاركة"))
            })
            items.add(MenuItem(Ic.COPY, "نسخ الرابط", false) { copyText(t.url) })
            items.add(MenuItem(Ic.PRINT, "حفظ PDF", false) { printPage(t) })
        }
        if (!t.hidden) {
            items.add(MenuItem(Ic.DOWNLOAD, "التنزيلات", false) {
                try {
                    skipLock = true
                    startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                } catch (e: Exception) {
                    skipLock = false
                }
            })
        }
        items.add(MenuItem(Ic.GEAR, "الإعدادات", false) { openPanel { buildSettings() } })

        showSheet { d ->
            val grid = LinearLayout(this)
            grid.orientation = LinearLayout.VERTICAL
            var row: LinearLayout? = null
            for ((i, m) in items.withIndex()) {
                if (i % 4 == 0) {
                    row = LinearLayout(this)
                    row.orientation = LinearLayout.HORIZONTAL
                    grid.addView(row, lin(MATCH, WRAP))
                }
                row?.addView(menuCell(m, d), lin(0, WRAP, 1f))
            }
            val rem = (4 - items.size % 4) % 4
            for (k in 0 until rem) row?.addView(View(this), lin(0, dp(1), 1f))
            grid
        }
    }

    private fun sheetRow(kind: Int, text: String, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(12), dp(8), dp(12))
        row.addView(IconView(this, kind, textMain).also { it.iconDp = 22 }, lin(dp(30), dp(30)))
        val tv = label(text, 15f, textMain)
        tv.setPadding(dp(14), 0, 0, 0)
        row.addView(tv, lin(0, WRAP, 1f))
        row.setOnClickListener { onClick() }
        ripple(row)
        return row
    }

    private fun showLinkSheet(url: String, hidden: Boolean, isImage: Boolean) {
        showSheet { d ->
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            val u = label(url, 12f, textSub)
            u.maxLines = 2
            u.ellipsize = TextUtils.TruncateAt.MIDDLE
            u.setPadding(dp(8), 0, dp(8), dp(8))
            col.addView(u)
            val open = if (isImage) "فتح الصورة في تاب جديد" else "فتح في تاب جديد"
            col.addView(sheetRow(Ic.PLUS, if (hidden) "$open (مخفي)" else open) {
                d.dismiss()
                newTab(url, hidden)
            })
            if (!hidden) {
                col.addView(sheetRow(Ic.LOCK, "فتح في الخزنة") {
                    d.dismiss()
                    newTab(url, true)
                })
            }
            col.addView(sheetRow(Ic.COPY, "نسخ الرابط") {
                d.dismiss()
                copyText(url)
            })
            col.addView(sheetRow(Ic.SHARE, "مشاركة") {
                d.dismiss()
                val i = Intent(Intent.ACTION_SEND)
                i.type = "text/plain"
                i.putExtra(Intent.EXTRA_TEXT, url)
                skipLock = true
                startActivity(Intent.createChooser(i, "مشاركة"))
            })
            col
        }
    }

    private fun showSiteSheet() {
        val t = current ?: return
        if (t.start || t.url == BLANK) {
            focusAddress()
            return
        }
        showSheet { d ->
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            col.addView(label(t.host, 18f, Color.WHITE, true))
            val secure = t.url.startsWith("https://")
            col.addView(
                label(
                    if (secure) "الاتصال مشفّر (HTTPS)" else "الاتصال غير مشفّر",
                    13f, if (secure) green else Color.rgb(245, 166, 35)
                ).also { it.setPadding(0, dp(2), 0, dp(10)) }
            )
            col.addView(
                label("تم حظر ${t.blocked} طلب في هذه الصفحة", 13f, textSub)
                    .also { it.setPadding(0, 0, 0, dp(8)) }
            )
            col.addView(switchRow("حظر الإعلانات في هذا الموقع", null, !AdBlock.isAllowed(t.host)) { on ->
                AdBlock.setAllowed(this, t.host, !on)
                t.web?.reload()
            })
            col.addView(switchRow("عرض سطح المكتب", null, t.desktop) { toggleDesktop(t) })
            col
        }
    }

    private fun copyText(s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("url", s))
        toast("تم النسخ")
    }

    private fun printPage(t: Tab) {
        val w = t.web ?: return
        try {
            skipLock = true
            val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val name = if (t.title.isNotEmpty()) t.title else t.host
            pm.print(name, w.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        } catch (e: Exception) {
            skipLock = false
            toast("تعذر الطباعة")
        }
    }

    private fun setDark(on: Boolean) {
        darkPages = on
        Prefs.setBool(this, "darkpages", on)
        for (t in tabs) t.web?.let { applyWebSettings(it, t) }
        current?.web?.reload()
    }

    // ---------- full-screen panels (library / settings) ----------

    private fun openPanel(rebuild: () -> Unit) {
        panelRebuild = rebuild
        rebuild()
        panel.visibility = View.VISIBLE
    }

    private fun closePanel() {
        panel.visibility = View.GONE
        panel.removeAllViews()
        panelRebuild = null
        if (::startView.isInitialized) {
            val t = current
            if (t != null && t.start) startView.refresh(t.hidden)
        }
    }

    private fun scaffold(title: String, extra: View? = null): LinearLayout {
        panel.removeAllViews()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(dp(16), dp(14), dp(12), dp(10))
        head.addView(label(title, 20f, Color.WHITE, true), lin(0, WRAP, 1f))
        if (extra != null) head.addView(extra, lin(WRAP, WRAP).also { it.marginEnd = dp(8) })
        head.addView(chip("تم", true) { closePanel() }, lin(WRAP, WRAP))
        col.addView(head)
        val sv = ScrollView(this)
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(12), dp(4), dp(12), dp(28))
        sv.addView(body)
        col.addView(sv, lin(MATCH, 0, 1f))
        panel.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        return body
    }

    private fun buildLibrary() {
        val clear = if (libTab == 1) chip("مسح الكل") {
            History.clear(this)
            panelRebuild?.invoke()
        } else null
        val body = scaffold("المكتبة", clear)

        val seg = LinearLayout(this)
        seg.orientation = LinearLayout.HORIZONTAL
        seg.addView(chip("المفضلة", libTab == 0) {
            libTab = 0
            panelRebuild?.invoke()
        })
        seg.addView(chip("السجل", libTab == 1) {
            libTab = 1
            panelRebuild?.invoke()
        }, lin(WRAP, WRAP).also { it.marginStart = dp(8) })
        body.addView(seg, lin(WRAP, WRAP).also { it.bottomMargin = dp(10) })

        val list = if (libTab == 0) Bookmarks.all(this) else History.all(this)
        if (list.isEmpty()) {
            val e = label(if (libTab == 0) "لا توجد مفضلة بعد" else "السجل فارغ", 15f, textSub)
            e.gravity = Gravity.CENTER
            e.setPadding(0, dp(60), 0, 0)
            body.addView(e, lin(MATCH, WRAP))
            return
        }
        for (e in list.take(200)) body.addView(entryRow(e))
    }

    private fun entryRow(e: Entry): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = rounded(cardColor, 14)
        row.setPadding(dp(12), dp(10), dp(6), dp(10))
        val name = if (e.title.isNotEmpty()) e.title else hostOf(e.url)
        val letter = label(name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?", 17f, Color.WHITE, true)
        letter.gravity = Gravity.CENTER
        letter.background = rounded(tint(hostOf(e.url)), 12)
        row.addView(letter, lin(dp(40), dp(40)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12), 0, dp(8), 0)
        val a = label(name, 14f, Color.WHITE, true)
        a.maxLines = 1
        a.ellipsize = TextUtils.TruncateAt.END
        val b = label(e.url, 11f, textSub)
        b.maxLines = 1
        b.ellipsize = TextUtils.TruncateAt.END
        col.addView(a)
        col.addView(b)
        row.addView(col, lin(0, WRAP, 1f))
        row.addView(icon(Ic.CLOSE, 18, textSub) {
            if (libTab == 0) Bookmarks.remove(this, e.url) else History.remove(this, e.url)
            panelRebuild?.invoke()
        }, lin(dp(40), dp(40)))
        row.setOnClickListener {
            closePanel()
            loadInput(e.url)
        }
        val lp = lin(MATCH, WRAP)
        lp.bottomMargin = dp(8)
        row.layoutParams = lp
        return row
    }

    private fun switchRow(title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(8), dp(10), dp(8), dp(10))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.addView(label(title, 15f, textMain))
        if (sub != null) col.addView(label(sub, 12f, textSub))
        row.addView(col, lin(0, WRAP, 1f))
        val sw = Switch(this)
        sw.isChecked = checked
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        row.addView(sw, lin(WRAP, WRAP))
        return row
    }

    private fun settingsCard(vararg rows: View): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = rounded(cardColor, 16)
        card.setPadding(dp(10), dp(4), dp(10), dp(4))
        for (r in rows) card.addView(r, lin(MATCH, WRAP))
        val lp = lin(MATCH, WRAP)
        lp.bottomMargin = dp(14)
        card.layoutParams = lp
        return card
    }

    private fun actionRow(title: String, sub: String?, onClick: () -> Unit): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.VERTICAL
        row.setPadding(dp(8), dp(12), dp(8), dp(12))
        row.addView(label(title, 15f, textMain))
        if (sub != null) row.addView(label(sub, 12f, textSub))
        row.setOnClickListener { onClick() }
        ripple(row)
        return row
    }

    private fun sectionLabel(s: String): View {
        val t = label(s, 13f, textSub, true)
        t.setPadding(dp(6), dp(8), dp(6), dp(8))
        return t
    }

    private fun buildSettings() {
        val body = scaffold("الإعدادات")

        body.addView(sectionLabel("الخصوصية"))
        val updated = AdBlock.updatedAt(this)
        val updText = if (updated == 0L) "القائمة المدمجة فقط" else "آخر تحديث: " +
            android.text.format.DateFormat.format("yyyy-MM-dd", updated)
        body.addView(
            settingsCard(
                switchRow("حظر الإعلانات والمتتبّعات", "يحجب الطلبات وينظّف الصفحات، ويحظر كوكيز الطرف الثالث", AdBlock.enabled) { v ->
                    AdBlock.enabled = v
                    Prefs.setBool(this, "adblock", v)
                    for (t in tabs) t.web?.let { applyWebSettings(it, t) }
                    current?.web?.reload()
                },
                switchRow("إخفاء نوافذ الكوكيز المزعجة", null, AdBlock.hideCookies) { v ->
                    AdBlock.hideCookies = v
                    Prefs.setBool(this, "hidecookies", v)
                },
                actionRow("تحديث قوائم الحظر", "${AdBlock.listCount} نطاق · $updText") {
                    toast("جارٍ التحديث...")
                    AdBlock.update(this) { n ->
                        toast(if (n > 0) "تم التحديث: $n نطاق" else "تعذر التحديث، تحقق من الاتصال")
                        panelRebuild?.invoke()
                    }
                }
            )
        )

        body.addView(sectionLabel("العرض"))
        val zoomRow = LinearLayout(this)
        zoomRow.orientation = LinearLayout.HORIZONTAL
        zoomRow.gravity = Gravity.CENTER_VERTICAL
        zoomRow.setPadding(dp(8), dp(10), dp(8), dp(10))
        zoomRow.addView(label("حجم الخط", 15f, textMain), lin(0, WRAP, 1f))
        zoomRow.addView(chip("−") { setZoom(zoom - 10) })
        val zv = label("$zoom%", 14f, Color.WHITE, true)
        zv.gravity = Gravity.CENTER
        zoomRow.addView(zv, lin(dp(56), WRAP))
        zoomRow.addView(chip("＋") { setZoom(zoom + 10) })
        body.addView(
            settingsCard(
                switchRow("الوضع الداكن للصفحات", "يحوّل ألوان المواقع إلى داكنة", darkPages) { v -> setDark(v) },
                zoomRow,
                actionRow("محرك البحث", engineName()) {
                    val next = when (Prefs.str(this, "engine", "google")) {
                        "google" -> "ddg"
                        "ddg" -> "bing"
                        else -> "google"
                    }
                    Prefs.setStr(this, "engine", next)
                    panelRebuild?.invoke()
                }
            )
        )

        body.addView(sectionLabel("البيانات والأمان"))
        body.addView(
            settingsCard(
                actionRow("مسح السجل", "${History.all(this).size} صفحة") {
                    History.clear(this)
                    toast("تم مسح السجل")
                    panelRebuild?.invoke()
                },
                actionRow("مسح الكوكيز والكاش", "سيتم تسجيل خروجك من المواقع") { confirmClearData() },
                actionRow("تغيير رمز القفل", null) { changePin() }
            )
        )

        val foot = label("Kiosks Browser · الخزنة: اضغط مطوّلاً على زر التابات", 12f, textSub)
        foot.gravity = Gravity.CENTER
        foot.setPadding(0, dp(8), 0, 0)
        body.addView(foot, lin(MATCH, WRAP))
    }

    private fun setZoom(v: Int) {
        zoom = v.coerceIn(70, 200)
        Prefs.setInt(this, "zoom", zoom)
        for (t in tabs) t.web?.settings?.textZoom = zoom
        panelRebuild?.invoke()
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setMessage("سيتم حذف الكوكيز والكاش وبيانات المواقع. متابعة؟")
            .setPositiveButton("مسح") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                WebStorage.getInstance().deleteAllData()
                for (t in tabs) t.web?.clearCache(true)
                toast("تم المسح")
            }
            .setNegativeButton("إلغاء", null)
            .show()
    }

    // ---------- results & back ----------

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CODE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (customView != null) {
            leaveFullscreen()
            return
        }
        if (lock.isShowing) {
            moveTaskToBack(true)
            return
        }
        if (panel.visibility == View.VISIBLE) {
            closePanel()
            return
        }
        if (switcher.visibility == View.VISIBLE) {
            hideSwitcher()
            return
        }
        if (findBar.visibility == View.VISIBLE) {
            closeFind()
            return
        }
        if (address.hasFocus()) {
            address.clearFocus()
            webBox.requestFocus()
            hideKeyboard()
            return
        }
        if (!goBack()) moveTaskToBack(true)
    }
}
