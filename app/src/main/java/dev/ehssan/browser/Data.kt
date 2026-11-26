package dev.ehssan.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Prefs {
    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("kb_settings", Context.MODE_PRIVATE)

    fun bool(ctx: Context, k: String, def: Boolean) = sp(ctx).getBoolean(k, def)
    fun setBool(ctx: Context, k: String, v: Boolean) = sp(ctx).edit().putBoolean(k, v).apply()
    fun str(ctx: Context, k: String, def: String) = sp(ctx).getString(k, def) ?: def
    fun setStr(ctx: Context, k: String, v: String) = sp(ctx).edit().putString(k, v).apply()
    fun int(ctx: Context, k: String, def: Int) = sp(ctx).getInt(k, def)
    fun setInt(ctx: Context, k: String, v: Int) = sp(ctx).edit().putInt(k, v).apply()
    fun long(ctx: Context, k: String, def: Long) = sp(ctx).getLong(k, def)
    fun setLong(ctx: Context, k: String, v: Long) = sp(ctx).edit().putLong(k, v).apply()
}

class Entry(val url: String, val title: String, val time: Long)

open class EntryStore(private val key: String, private val cap: Int) {
    private var cache: ArrayList<Entry>? = null

    fun all(ctx: Context): ArrayList<Entry> {
        cache?.let { return it }
        val l = ArrayList<Entry>()
        try {
            val a = JSONArray(Prefs.str(ctx, key, "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                l.add(Entry(o.getString("u"), o.optString("t"), o.optLong("d")))
            }
        } catch (e: Exception) {
            // start empty
        }
        cache = l
        return l
    }

    private fun save(ctx: Context) {
        val a = JSONArray()
        for (e in all(ctx)) {
            val o = JSONObject()
            o.put("u", e.url)
            o.put("t", e.title)
            o.put("d", e.time)
            a.put(o)
        }
        Prefs.setStr(ctx, key, a.toString())
    }

    fun has(ctx: Context, url: String) = all(ctx).any { it.url == url }

    fun add(ctx: Context, e: Entry) {
        val l = all(ctx)
        l.removeAll { it.url == e.url }
        l.add(0, e)
        while (l.size > cap) l.removeAt(l.size - 1)
        save(ctx)
    }

    fun remove(ctx: Context, url: String) {
        all(ctx).removeAll { it.url == url }
        save(ctx)
    }

    fun clear(ctx: Context) {
        all(ctx).clear()
        save(ctx)
    }
}

object Bookmarks : EntryStore("bookmarks", 500) {
    /** @return true if the page is bookmarked after the call. */
    fun toggle(ctx: Context, url: String, title: String): Boolean {
        return if (has(ctx, url)) {
            remove(ctx, url)
            false
        } else {
            add(ctx, Entry(url, title, System.currentTimeMillis()))
            true
        }
    }
}

object History : EntryStore("history", 400)
