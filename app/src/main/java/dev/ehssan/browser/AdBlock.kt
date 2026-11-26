package dev.ehssan.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object AdBlock {
    @Volatile var enabled = true
    @Volatile var hideCookies = true
    @Volatile private var hosts: Set<String> = emptySet()
    @Volatile private var allow: Set<String> = HashSet()
    @Volatile var listCount = 0
    @Volatile var totalBlocked = 0L

    private const val HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        hosts = HashSet(BUILTIN)
        listCount = BUILTIN.size
        enabled = Prefs.bool(app, "adblock", true)
        hideCookies = Prefs.bool(app, "hidecookies", true)
        totalBlocked = Prefs.long(app, "ab_total", 0L)
        allow = Prefs.str(app, "ab_allow", "").split('\n').filter { it.isNotBlank() }.toHashSet()
        Thread { loadFile(app) }.start()
    }

    fun persist(ctx: Context) {
        Prefs.setLong(ctx, "ab_total", totalBlocked)
    }

    private fun loadFile(app: Context): Int {
        val f = File(app.filesDir, "hosts.txt")
        if (!f.exists()) return hosts.size
        val set = HashSet<String>(BUILTIN)
        try {
            f.forEachLine { line ->
                val t = line.trim()
                if (t.isNotEmpty() && t[0] != '#') {
                    val parts = t.split(' ', '\t').filter { it.isNotEmpty() }
                    if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) {
                        val h = parts[1].lowercase()
                        if (h != "localhost" && h.contains('.') && h != "0.0.0.0") set.add(h)
                    }
                }
            }
        } catch (e: Exception) {
            return hosts.size
        }
        hosts = set
        listCount = set.size
        return set.size
    }

    fun isBlocked(host: String?): Boolean {
        if (host == null) return false
        var h = host.lowercase()
        val set = hosts
        while (h.contains('.')) {
            if (set.contains(h)) return true
            h = h.substring(h.indexOf('.') + 1)
        }
        return false
    }

    fun isAllowed(host: String): Boolean = allow.contains(host)

    fun setAllowed(ctx: Context, host: String, value: Boolean) {
        val n = HashSet(allow)
        if (value) n.add(host) else n.remove(host)
        allow = n
        Prefs.setStr(ctx, "ab_allow", n.joinToString("\n"))
    }

    fun updatedAt(ctx: Context) = Prefs.long(ctx, "ab_updated", 0L)

    /** Downloads a community hosts list in the background; [done] gets the entry count or -1. */
    fun update(ctx: Context, done: (Int) -> Unit) {
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            var result = -1
            try {
                val conn = URL(HOSTS_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                val tmp = File(app.filesDir, "hosts.tmp")
                conn.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                if (tmp.length() > 100000) {
                    val f = File(app.filesDir, "hosts.txt")
                    f.delete()
                    tmp.renameTo(f)
                    result = loadFile(app)
                    Prefs.setLong(app, "ab_updated", System.currentTimeMillis())
                } else {
                    tmp.delete()
                }
            } catch (e: Exception) {
                result = -1
            }
            main.post { done(result) }
        }.start()
    }

    private const val AD_CSS =
        "ins.adsbygoogle,.adsbygoogle,[id^=\"google_ads\"],[id^=\"div-gpt-ad\"],[id*=\"gpt-ad-\"]," +
        "iframe[src*=\"doubleclick.net\"],iframe[src*=\"googlesyndication.com\"],iframe[id^=\"google_ads_iframe\"]," +
        ".ad-container,.ad-banner,.ad-slot,.ad-wrapper,.adbox,.advert,.advertisement," +
        "[class*=\"advertisement\"],[id*=\"advertisement\"],[aria-label=\"Advertisement\"],[aria-label=\"Ads\"]," +
        "[data-ad-slot],[data-ad-unit],[data-google-query-id],a[href*=\"doubleclick.net/\"]," +
        "a[href*=\"googleadservices.com/\"],.taboola,[id^=\"taboola\"],[class*=\"taboola\"]," +
        ".OUTBRAIN,[id^=\"outbrain\"],.sticky-ad,.ad-sticky,[class*=\"adsbox\"]"

    private const val COOKIE_SEL =
        "#onetrust-banner-sdk,#onetrust-consent-sdk,#CybotCookiebotDialog,#CybotCookiebotDialogBodyUnderlay," +
        ".cc-window,.cc-banner,#cookie-law-info-bar,.cookie-banner,.cookie-notice,#cookie-banner," +
        "#cookieBanner,[id*=\"cookie-consent\"],[class*=\"cookie-consent\"],[id*=\"cookie-banner\"]," +
        "[class*=\"cookie-banner\"],[id^=\"sp_message_container\"],.fc-consent-root,#didomi-host," +
        ".truste_overlay,.qc-cmp2-container"

    private const val YT_JS = """
if(location.hostname.indexOf('youtube.com')>-1 && !window.__kbYt){
 window.__kbYt=1;
 setInterval(function(){
  var pl=document.querySelector('.html5-video-player');
  var v=document.querySelector('video.html5-main-video')||document.querySelector('video');
  if(pl&&v){
   if(pl.classList.contains('ad-showing')){
    if(!window.__kbAd){window.__kbAd=1;window.__kbMuted=v.muted;}
    try{v.muted=true;v.playbackRate=16;if(isFinite(v.duration)&&v.duration>0){v.currentTime=v.duration;}}catch(e){}
   }else if(window.__kbAd){
    window.__kbAd=0;
    try{v.muted=window.__kbMuted;v.playbackRate=1;}catch(e){}
   }
  }
  var b=document.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytp-ad-skip-button-container button');
  if(b){b.click();}
  var o=document.querySelector('.ytp-ad-overlay-close-button');
  if(o){o.click();}
 },300);
 var y=document.createElement('style');
 y.textContent='ytd-ad-slot-renderer,ytd-in-feed-ad-layout-renderer,ytd-promoted-sparkles-web-renderer,ytd-display-ad-renderer,ytd-banner-promo-renderer,#masthead-ad,#player-ads,.ytp-ad-overlay-container,ytd-companion-slot-renderer,ytd-action-companion-ad-renderer{display:none !important}';
 document.documentElement.appendChild(y);
}
"""

    fun script(ads: Boolean, cookies: Boolean): String {
        val head = "var ADS=$ads,COOKIES=$cookies;var AD_CSS=\"${AD_CSS.replace("\"", "\\\"")}\";" +
            "var CK=\"${COOKIE_SEL.replace("\"", "\\\"")}\";"
        val body = """
(function(){
try{
 if(ADS){
  var s=document.getElementById('__kb_ads');
  if(!s){s=document.createElement('style');s.id='__kb_ads';(document.head||document.documentElement).appendChild(s);}
  s.textContent=AD_CSS+'{display:none !important;}';
  $YT_JS
 }
 if(COOKIES){
  var s2=document.getElementById('__kb_ck');
  if(!s2){s2=document.createElement('style');s2.id='__kb_ck';(document.head||document.documentElement).appendChild(s2);}
  s2.textContent=CK+'{display:none !important;}';
  if(document.querySelector(CK)){
   setTimeout(function(){
    document.documentElement.style.setProperty('overflow','auto','important');
    if(document.body){document.body.style.setProperty('overflow','auto','important');}
   },300);
  }
 }
}catch(e){}
})();
"""
        return head + body
    }

    private val BUILTIN: List<String> = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com",
        "googletagservices.com", "adservice.google.com", "pagead2.googlesyndication.com", "2mdn.net",
        "adnxs.com", "adsrvr.org", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
        "scorecardresearch.com", "quantserve.com", "quantcount.com", "moatads.com", "amazon-adsystem.com",
        "rubiconproject.com", "pubmatic.com", "openx.net", "casalemedia.com", "advertising.com",
        "adform.net", "smartadserver.com", "yieldmo.com", "33across.com", "bidswitch.net",
        "sharethrough.com", "teads.tv", "mgid.com", "revcontent.com", "popads.net", "popcash.net",
        "propellerads.com", "exoclick.com", "exosrv.com", "trafficjunky.com", "juicyads.com",
        "adsterra.com", "hilltopads.net", "clickadu.com", "onclickads.com", "adcash.com", "adskeeper.com",
        "zedo.com", "adroll.com", "turn.com", "mathtag.com", "bluekai.com", "demdex.net", "krxd.net",
        "agkn.com", "rlcdn.com", "tapad.com", "lijit.com", "sovrn.com", "indexww.com", "contextweb.com",
        "gumgum.com", "media.net", "adtech.com", "adtechus.com", "serving-sys.com", "eyeota.net",
        "id5-sync.com", "liadm.com", "permutive.com", "chartbeat.com", "chartbeat.net", "hotjar.com",
        "mouseflow.com", "crazyegg.com", "fullstory.com", "luckyorange.com", "inspectlet.com",
        "mixpanel.com", "segment.io", "segment.com", "amplitude.com", "heapanalytics.com",
        "optimizely.com", "newrelic.com", "nr-data.net", "bugsnag.com", "sentry-cdn.com",
        "mc.yandex.ru", "an.yandex.ru", "ads.yahoo.com", "analytics.yahoo.com", "adtago.s3.amazonaws.com",
        "ads.twitter.com", "static.ads-twitter.com", "analytics.twitter.com", "ads.linkedin.com",
        "analytics.tiktok.com", "ads.tiktok.com", "ads.pinterest.com", "ads.reddit.com",
        "adcolony.com", "applovin.com", "unityads.unity3d.com", "inmobi.com", "mopub.com", "vungle.com",
        "chartboost.com", "ironsrc.com", "startapp.com", "tapjoy.com", "smaato.net", "admob.com",
        "flurry.com", "adjust.com", "appsflyer.com", "kochava.com", "branch.io", "singular.net",
        "outbrainimg.com", "zemanta.com", "yandexadexchange.net", "adservice.com", "adsafeprotected.com",
        "doubleverify.com", "imrworldwide.com", "comscore.com", "bounceexchange.com", "trc.taboola.com",
        "tracking.klaviyo.com", "track.hubspot.com", "hs-analytics.net", "pardot.com", "marketo.net",
        "pagead.l.doubleclick.net", "ad.doubleclick.net", "stats.g.doubleclick.net", "securepubads.g.doubleclick.net",
        "betrad.com", "evidon.com", "adblade.com", "content.ad", "plista.com", "ligatus.com", "nativeroll.tv",
        "richaudience.com", "improvedigital.com", "triplelift.com", "connatix.com", "primis.tech",
        "springserve.com", "spotxchange.com", "spotx.tv", "freewheel.tv", "adition.com", "weborama.com"
    )
}
