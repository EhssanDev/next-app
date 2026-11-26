package dev.ehssan.album

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One thing placed on a page: a piece of text or a photo. Positions are fractions of the page. */
class Item(
    var type: Int,
    var cx: Float,
    var cy: Float,
    var rot: Float = 0f,
    var scale: Float = 1f,
    var text: String = "",
    var font: Int = 0,
    var color: Int = 0,
    var file: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type)
        put("cx", cx.toDouble())
        put("cy", cy.toDouble())
        put("rot", rot.toDouble())
        put("scale", scale.toDouble())
        put("text", text)
        put("font", font)
        put("color", color)
        put("file", file)
    }

    companion object {
        const val TEXT = 0
        const val PHOTO = 1

        fun fromJson(o: JSONObject): Item = Item(
            o.optInt("type"),
            o.optDouble("cx", 0.5).toFloat(),
            o.optDouble("cy", 0.5).toFloat(),
            o.optDouble("rot", 0.0).toFloat(),
            o.optDouble("scale", 1.0).toFloat(),
            o.optString("text"),
            o.optInt("font"),
            o.optInt("color"),
            o.optString("file")
        )
    }
}

class Page(val items: MutableList<Item> = mutableListOf())

class Album(val pages: MutableList<Page>) {

    fun isFileUsed(name: String): Boolean =
        pages.any { page -> page.items.any { it.type == Item.PHOTO && it.file == name } }

    fun save(ctx: Context) {
        try {
            val pagesJson = JSONArray()
            for (page in pages) {
                val itemsJson = JSONArray()
                for (item in page.items) itemsJson.put(item.toJson())
                pagesJson.put(JSONObject().put("items", itemsJson))
            }
            val root = JSONObject().put("pages", pagesJson)
            val tmp = File(ctx.filesDir, "album.json.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(File(ctx.filesDir, "album.json"))
        } catch (e: Exception) {
            // best effort
        }
    }

    companion object {
        fun load(ctx: Context): Album {
            try {
                val f = File(ctx.filesDir, "album.json")
                if (f.exists()) {
                    val root = JSONObject(f.readText())
                    val arr = root.getJSONArray("pages")
                    val pages = mutableListOf<Page>()
                    for (i in 0 until arr.length()) {
                        val items = mutableListOf<Item>()
                        val ia = arr.getJSONObject(i).getJSONArray("items")
                        for (j in 0 until ia.length()) items.add(Item.fromJson(ia.getJSONObject(j)))
                        pages.add(Page(items))
                    }
                    if (pages.isNotEmpty()) return Album(pages)
                }
            } catch (e: Exception) {
                // fall through to a fresh album
            }
            return Album(mutableListOf(Page()))
        }
    }
}
