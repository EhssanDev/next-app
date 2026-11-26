package dev.ehssan.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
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
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.net.URLEncoder

class Tab(val id: Long, var url: String, var title: String, var hidden: Boolean) {
    var web: WebView? = null
    var skipLoad = false
    var desktop = false
    var progress = 100
}

class MainActivity : Activity() {

    companion object {
        const val HOME = "https://www.google.com"
        const val FILE_CODE = 11
    }

    // ---------- state ----------

    private val tabs = ArrayList<Tab>()
    private var current: Tab? = null
    private var locked = true
    private var skipLock = false
    private var pendingUrl: String? = null
    private var switcherVault = false
    private var idCounter = 0L

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var customView: View? = null
    private var customCb: WebChromeClient.CustomViewCallback? = null

    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { saveTabsNow() }

    private val defaultUA: String by lazy { WebSettings.getDefaultUserAgent(this) }
    private val desktopUA: String by lazy {
        defaultUA.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
    }

    // ---------- views ----------

    private lateinit var address: EditText
    private lateinit var reloadBtn: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var webBox: FrameLayout
    private lateinit var topBar: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var backBtn: TextView
    private lateinit var fwdBtn: TextView
    private lateinit var tabsBtn: TextView
    private lateinit var switcher: FrameLayout
    private lateinit var fullBox: FrameLayout
    private lateinit var lock: LockView

    private val barNormal = Color.rgb(24, 27, 34)
    private val barVault = Color.rgb(35, 26, 61)
    private val textMain = Color.rgb(237, 239, 244)
    private val textSub = Color.rgb(154, 163, 178)
    private val accent = Color.rgb(79, 124, 255)

    // ---------- helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val d = GradientDrawable()
        d.setColor(color)
        d.cornerRadius = dp(radiusDp).toFloat()
        return d
    }

    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)

    private fun nextId(): Long {
        idCounter++
        return System.currentTimeMillis() * 10 + idCounter % 10
    }

    private fun host(url: String): String {
        val h = try {
            Uri.parse(url).host
        } catch (e: Exception) {
            null
        }
        return h ?: url
    }

    private fun resolve(input: String): String {
        val t = input.trim()
        if (t.isEmpty()) return HOME
        if (t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:")) return t
        val looksLikeHost = !t.contains(' ') && (t.contains('.') || t.startsWith("localhost"))
        if (looksLikeHost) return "https://$t"
        return "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun glyph(text: String, sizeSp: Float, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = sizeSp
        t.gravity = Gravity.CENTER
        t.setTextColor(textMain)
        t.setOnClickListener { onClick() }
        return t
    }

    private fun smallChip(label: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label
        t.textSize = 15f
        t.typeface = Typeface.DEFAULT_BOLD
        t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE)
        t.background = rounded(Color.argb(60, 255, 255, 255), 10)
        t.setPadding(dp(14), dp(8), dp(14), dp(8))
        t.setOnClickListener { onClick() }
        return t
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = barNormal
        window.navigationBarColor = barNormal

        buildUi()

        val (recs, curId) = Store.load(this)
        for (r in recs) tabs.add(Tab(r.id, r.url, r.title, r.hidden))
        if (tabs.none { !it.hidden }) tabs.add(Tab(nextId(), HOME, "Google", false))
        val start = tabs.firstOrNull { it.id == curId && !it.hidden } ?: tabs.first { !it.hidden }
        select(start)

        pendingUrl = intent?.dataString
        showLock(false)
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

    // ---------- UI ----------

    private fun buildUi() {
        // top bar
        address = EditText(this)
        address.setSingleLine(true)
        address.textSize = 15f
        address.setTextColor(textMain)
        address.setHintTextColor(textSub)
        address.hint = "ابحث في Google أو اكتب عنواناً"
        address.background = rounded(Color.rgb(38, 43, 54), 20)
        address.setPadding(dp(16), 0, dp(16), 0)
        address.imeOptions = EditorInfo.IME_ACTION_GO
        address.inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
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
                address.setText(current?.url ?: "")
                address.post { address.selectAll() }
            } else {
                updateAddress()
            }
        }

        reloadBtn = glyph("⟳", 22f) {
            val t = current
            val w = t?.web
            if (t != null && w != null) {
                if (t.progress in 1..99) w.stopLoading() else w.reload()
            }
        }

        topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(10), dp(8), dp(4), dp(8))
        topBar.addView(address, lp(0, dp(42)).also { it.weight = 1f })
        topBar.addView(reloadBtn, lp(dp(46), dp(42)))

        // progress
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.max = 100
        progressBar.progressTintList = ColorStateList.valueOf(accent)
        progressBar.visibility = View.GONE

        // page area
        webBox = FrameLayout(this)
        webBox.setBackgroundColor(Color.WHITE)
        webBox.isFocusableInTouchMode = true

        // bottom bar
        backBtn = glyph("‹", 32f) { current?.web?.let { if (it.canGoBack()) it.goBack() } }
        fwdBtn = glyph("›", 32f) { current?.web?.let { if (it.canGoForward()) it.goForward() } }
        val homeBtn = glyph("⌂", 24f) { current?.web?.loadUrl(HOME) }
        tabsBtn = TextView(this)
        tabsBtn.gravity = Gravity.CENTER
        tabsBtn.textSize = 14f
        tabsBtn.typeface = Typeface.DEFAULT_BOLD
        tabsBtn.setTextColor(textMain)
        val box = GradientDrawable()
        box.setColor(Color.TRANSPARENT)
        box.setStroke(dp(2), textMain)
        box.cornerRadius = dp(6).toFloat()
        tabsBtn.background = box
        tabsBtn.setOnClickListener { showSwitcher(false) }
        tabsBtn.setOnLongClickListener {
            lock.showUnlock("افتح الخزنة", true, true, { showSwitcher(true) }, null, true)
            true
        }
        val menuBtn = glyph("⋮", 26f) { showMenu() }

        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.HORIZONTAL
        bottomBar.gravity = Gravity.CENTER_VERTICAL
        val bp = { LinearLayout.LayoutParams(0, dp(52), 1f) }
        bottomBar.addView(backBtn, bp())
        bottomBar.addView(fwdBtn, bp())
        bottomBar.addView(homeBtn, bp())
        val tp = LinearLayout.LayoutParams(0, dp(52), 1f)
        val tabsHolder = FrameLayout(this)
        tabsHolder.addView(tabsBtn, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
        tabsHolder.setOnClickListener { showSwitcher(false) }
        tabsHolder.setOnLongClickListener {
            lock.showUnlock("افتح الخزنة", true, true, { showSwitcher(true) }, null, true)
            true
        }
        bottomBar.addView(tabsHolder, tp)
        bottomBar.addView(menuBtn, bp())

        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.addView(topBar, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        content.addView(progressBar, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)))
        content.addView(webBox, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0).also { it.weight = 1f })
        content.addView(bottomBar, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        switcher = FrameLayout(this)
        switcher.visibility = View.GONE
        switcher.isClickable = true

        fullBox = FrameLayout(this)
        fullBox.setBackgroundColor(Color.BLACK)
        fullBox.visibility = View.GONE

        lock = LockView(this)

        val root = FrameLayout(this)
        val match = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        )
        root.addView(content, match)
        root.addView(switcher, FrameLayout.LayoutParams(match))
        root.addView(fullBox, FrameLayout.LayoutParams(match))
        root.addView(lock, FrameLayout.LayoutParams(match))
        setContentView(root)
    }

    private fun updateAddress() {
        if (address.hasFocus()) return
        val t = current ?: return
        address.setText(if (t.url == "about:blank") "" else host(t.url))
    }

    private fun updateBars() {
        val t = current ?: return
        val w = t.web
        val bg = if (t.hidden) barVault else barNormal
        topBar.setBackgroundColor(bg)
        bottomBar.setBackgroundColor(bg)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        updateAddress()
        backBtn.alpha = if (w != null && w.canGoBack()) 1f else 0.35f
        fwdBtn.alpha = if (w != null && w.canGoForward()) 1f else 0.35f
        tabsBtn.text = tabs.count { !it.hidden }.toString()
        reloadBtn.text = if (t.progress in 1..99) "✕" else "⟳"
        if (t.progress in 1..99) {
            progressBar.visibility = View.VISIBLE
            progressBar.progress = t.progress
        } else {
            progressBar.visibility = View.GONE
        }
    }

    private fun loadInput(text: String) {
        current?.web?.loadUrl(resolve(text))
        address.clearFocus()
        webBox.requestFocus()
        hideKeyboard()
    }

    // ---------- tabs ----------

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
        s.cacheMode = if (tab.hidden) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
        s.userAgentString = if (tab.desktop) desktopUA else defaultUA

        w.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url != null) tab.url = url
                tab.progress = 5
                if (tab === current) updateBars()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url != null) tab.url = url
                tab.title = view?.title ?: tab.url
                tab.progress = 100
                if (tab === current) updateBars()
                saveTabs()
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
                fileChooserParams: WebChromeClient.FileChooserParams?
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
            override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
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

    private fun select(tab: Tab) {
        val old = current
        if (old != null) {
            val ow = old.web
            if (ow != null) {
                webBox.removeView(ow)
                ow.onPause()
            }
        }
        current = tab
        val w = ensureWeb(tab)
        (w.parent as? ViewGroup)?.removeView(w)
        webBox.addView(w, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        w.onResume()
        address.clearFocus()
        updateBars()
        saveTabs()
    }

    private fun newTab(url: String?, hidden: Boolean): Tab {
        val t = Tab(nextId(), url ?: "about:blank", "", hidden)
        t.skipLoad = (url == null)
        tabs.add(t)
        select(t)
        return t
    }

    private fun closeTab(tab: Tab) {
        val wasCurrent = tab === current
        val idx = tabs.indexOf(tab)
        tabs.remove(tab)
        val w = tab.web
        if (w != null) {
            (w.parent as? ViewGroup)?.removeView(w)
            w.destroy()
        }
        tab.web = null
        if (wasCurrent) {
            current = null
            var next = tabs.getOrNull(idx)
            if (next == null || next.hidden != tab.hidden) {
                next = tabs.lastOrNull { it.hidden == tab.hidden }
            }
            if (next == null) next = tabs.firstOrNull { !it.hidden }
            if (next == null) {
                next = Tab(nextId(), HOME, "Google", false)
                tabs.add(next)
            }
            select(next)
        }
        saveTabs()
        updateBars()
        if (switcher.visibility == View.VISIBLE) buildSwitcher()
    }

    private fun hideCurrent() {
        val t = current ?: return
        if (t.hidden) return
        t.hidden = true
        t.web?.settings?.cacheMode = WebSettings.LOAD_NO_CACHE
        var next = tabs.firstOrNull { !it.hidden }
        if (next == null) {
            next = Tab(nextId(), HOME, "Google", false)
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
        val recs = tabs.filter { it.url != "about:blank" }
            .map { TabRec(it.id, it.url, it.title, it.hidden) }
        val cur = current
        Store.save(this, recs, if (cur != null && !cur.hidden) cur.id else 0L)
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
        hideSwitcher()
        val c = current
        if (c != null && c.hidden) {
            var n = tabs.firstOrNull { !it.hidden }
            if (n == null) {
                n = Tab(nextId(), HOME, "Google", false)
                tabs.add(n)
            }
            select(n)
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

    // ---------- switcher (tabs / vault) ----------

    private fun showSwitcher(vault: Boolean) {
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
        val title = TextView(this)
        title.text = (if (vault) "الخزنة" else "التابات") + " · " + list.size
        title.textSize = 20f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(Color.WHITE)
        header.addView(title, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.weight = 1f })
        val plus = smallChip("＋") {
            newTab(HOME, vault)
            hideSwitcher()
        }
        header.addView(plus)
        val done = smallChip("تم") { hideSwitcher() }
        val dp2 = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dp2.marginStart = dp(8)
        header.addView(done, dp2)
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
            val cp = lp(0, ViewGroup.LayoutParams.WRAP_CONTENT)
            cp.weight = 1f
            cp.setMargins(dp(4), dp(4), dp(4), dp(4))
            row?.addView(tabCard(t, vault), cp)
        }
        if (list.size % 2 == 1) {
            val filler = View(this)
            val fp = lp(0, dp(1))
            fp.weight = 1f
            row?.addView(filler, fp)
        }
        scroll.addView(grid)
        col.addView(scroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0).also { it.weight = 1f })

        switcher.addView(col, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
    }

    private fun tabCard(t: Tab, vault: Boolean): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(if (vault) Color.rgb(43, 33, 71) else Color.rgb(35, 39, 51))
        bg.cornerRadius = dp(14).toFloat()
        if (t === current) bg.setStroke(dp(2), accent)
        card.background = bg
        card.setPadding(dp(12), dp(12), dp(12), dp(8))
        card.setOnClickListener {
            select(t)
            hideSwitcher()
        }

        val name = TextView(this)
        name.text = if (t.title.isNotEmpty()) t.title else host(t.url)
        name.textSize = 14f
        name.typeface = Typeface.DEFAULT_BOLD
        name.setTextColor(Color.WHITE)
        name.maxLines = 2
        name.ellipsize = TextUtils.TruncateAt.END
        name.minLines = 2
        card.addView(name)

        val sub = TextView(this)
        sub.text = host(t.url)
        sub.textSize = 12f
        sub.setTextColor(textSub)
        sub.maxLines = 1
        sub.ellipsize = TextUtils.TruncateAt.END
        sub.setPadding(0, dp(2), 0, dp(6))
        card.addView(sub)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.gravity = Gravity.END
        if (vault) {
            val back = smallChip("↩") { unhide(t) }
            val bp = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            bp.marginEnd = dp(6)
            actions.addView(back, bp)
        }
        actions.addView(smallChip("✕") { closeTab(t) })
        card.addView(actions)
        return card
    }

    // ---------- menu ----------

    private fun showMenu() {
        val t = current ?: return
        val items = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        fun add(label: String, a: () -> Unit) {
            items.add(label)
            acts.add(a)
        }
        add("تاب جديد") { newTab(HOME, t.hidden) }
        if (!t.hidden) add("إخفاء هذا التاب (الخزنة)") { hideCurrent() }
        else add("إرجاع التاب للتابات العادية") { unhide(t) }
        add(if (t.desktop) "عرض الجوال" else "عرض سطح المكتب") { toggleDesktop(t) }
        add("مشاركة الرابط") {
            val i = Intent(Intent.ACTION_SEND)
            i.type = "text/plain"
            i.putExtra(Intent.EXTRA_TEXT, t.url)
            skipLock = true
            startActivity(Intent.createChooser(i, "مشاركة"))
        }
        add("تغيير رمز القفل") { changePin() }
        add("إغلاق هذا التاب") { closeTab(t) }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setItems(items.toTypedArray()) { _, i -> acts[i]() }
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
        if (switcher.visibility == View.VISIBLE) {
            hideSwitcher()
            return
        }
        if (address.hasFocus()) {
            address.clearFocus()
            webBox.requestFocus()
            hideKeyboard()
            return
        }
        val w = current?.web
        if (w != null && w.canGoBack()) w.goBack() else moveTaskToBack(true)
    }
}
