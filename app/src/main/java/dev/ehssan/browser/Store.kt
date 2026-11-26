package dev.ehssan.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class TabRec(val id: Long, val url: String, val title: String, val hidden: Boolean)

/** Saves open tabs. The hidden (vault) tabs are encrypted with the Keystore key. */
object Store {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tabs", Context.MODE_PRIVATE)

    fun save(ctx: Context, recs: List<TabRec>, currentId: Long) {
        val normal = JSONArray()
        val hidden = JSONArray()
        for (r in recs) {
            val o = JSONObject().put("id", r.id).put("url", r.url).put("title", r.title)
            if (r.hidden) hidden.put(o) else normal.put(o)
        }
        var hiddenBlob = ""
        if (hidden.length() > 0) {
            try {
                hiddenBlob = Crypto.encrypt(hidden.toString())
            } catch (e: Exception) {
                hiddenBlob = "" // never fall back to storing hidden tabs unencrypted
            }
        }
        prefs(ctx).edit()
            .putString("normal", normal.toString())
            .putString("hidden", hiddenBlob)
            .putLong("current", currentId)
            .apply()
    }

    fun load(ctx: Context): Pair<List<TabRec>, Long> {
        val p = prefs(ctx)
        val out = ArrayList<TabRec>()
        try {
            val arr = JSONArray(p.getString("normal", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(TabRec(o.getLong("id"), o.getString("url"), o.optString("title"), false))
            }
        } catch (e: Exception) {
            // ignore a damaged list
        }
        try {
            val blob = p.getString("hidden", "") ?: ""
            if (blob.isNotEmpty()) {
                val arr = JSONArray(Crypto.decrypt(blob))
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(TabRec(o.getLong("id"), o.getString("url"), o.optString("title"), true))
                }
            }
        } catch (e: Exception) {
            // hidden tabs that cannot be decrypted are dropped
        }
        return Pair(out, p.getLong("current", 0L))
    }
}
