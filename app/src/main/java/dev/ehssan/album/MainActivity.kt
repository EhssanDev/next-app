package dev.ehssan.album

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.max

class MainActivity : Activity() {

    private lateinit var album: Album
    private lateinit var painter: Painter
    private lateinit var book: BookView
    private lateinit var toolbar: LinearLayout
    private val pickCode = 7

    private val barColor = Color.rgb(30, 26, 23)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = barColor
        window.navigationBarColor = barColor

        album = Album.load(this)
        painter = Painter(this)
        book = BookView(this, album, painter)
        book.onState = { refreshToolbar() }
        book.onChanged = { album.save(this) }
        book.onEditText = { showTextDialog(it) }

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(barColor)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(barColor)
            addView(book, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                toolbar,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(root)
        refreshToolbar()
    }

    override fun onPause() {
        super.onPause()
        album.save(this)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (book.sel != null) book.deselect() else super.onBackPressed()
    }

    // ---------- helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun chip(label: String, fg: Int, bg: Int, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(fg)
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = rounded(bg, 12)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnClickListener { if (!book.busy) onClick() }
        }

    private fun chipParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }

    // ---------- toolbar ----------

    private fun refreshToolbar() {
        toolbar.removeAllViews()
        val chipBg = Color.rgb(58, 47, 39)
        val chipFg = Color.rgb(241, 231, 207)
        val item = book.sel

        if (book.index == 0) {
            val hint = TextView(this).apply {
                text = "افتح الدفتر لتبدأ"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(170, 158, 134))
                setPadding(0, dp(14), 0, dp(14))
            }
            toolbar.addView(hint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        } else if (item != null) {
            if (item.type == Item.TEXT) {
                toolbar.addView(chip("تعديل", chipFg, chipBg) { showTextDialog(item) }, chipParams())
            }
            toolbar.addView(
                chip("حذف", Color.rgb(255, 140, 140), Color.rgb(70, 38, 38)) { book.deleteSelected() },
                chipParams()
            )
            toolbar.addView(
                chip("تم", Color.WHITE, Color.rgb(79, 124, 255)) { book.deselect() },
                chipParams()
            )
        } else {
            toolbar.addView(chip("＋ نص", chipFg, chipBg) { showTextDialog(null) }, chipParams())
            toolbar.addView(chip("＋ صور", chipFg, chipBg) { pickPhotos() }, chipParams())
            toolbar.addView(chip("＋ صفحة", chipFg, chipBg) { book.newPage() }, chipParams())
            val label = TextView(this).apply {
                text = "${book.index} / ${album.pages.size}"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(170, 158, 134))
            }
            toolbar.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.9f))
            toolbar.addView(chip("⋯", chipFg, chipBg) { showMore() }, LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.6f
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
    }

    // ---------- text ----------

    private fun showTextDialog(existing: Item?) {
        var font = existing?.font ?: 0
        var color = existing?.color ?: Painter.INK[0]
        if (existing != null && color == 0) color = Painter.INK[0]

        val input = EditText(this).apply {
            setText(existing?.text ?: "")
            hint = "اكتب هنا…"
            textSize = 20f
            minLines = 2
            maxLines = 6
            gravity = Gravity.TOP
            typeface = painter.typeface(font)
            setTextColor(color)
        }

        val fontChips = ArrayList<TextView>()
        val colorViews = ArrayList<View>()

        fun refreshSelection() {
            for ((i, v) in fontChips.withIndex()) {
                v.background = rounded(
                    if (i == font) Color.rgb(255, 224, 160) else Color.rgb(236, 232, 224), 10
                )
            }
            for ((i, v) in colorViews.withIndex()) {
                val d = GradientDrawable()
                d.shape = GradientDrawable.OVAL
                d.setColor(Painter.INK[i])
                if (Painter.INK[i] == color) d.setStroke(dp(3), Color.rgb(255, 193, 7))
                v.background = d
            }
        }

        val fontRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        for (i in 0 until Painter.FONT_COUNT) {
            val t = TextView(this).apply {
                text = "Aa"
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(40, 40, 40))
                typeface = painter.typeface(i)
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    font = i
                    input.typeface = painter.typeface(i)
                    refreshSelection()
                }
            }
            fontChips.add(t)
            fontRow.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
        }

        val colorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        for (i in Painter.INK.indices) {
            val v = View(this).apply {
                setOnClickListener {
                    color = Painter.INK[i]
                    input.setTextColor(color)
                    refreshSelection()
                }
            }
            colorViews.add(v)
            colorRow.addView(v, LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            })
        }
        refreshSelection()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(fontRow)
            addView(colorRow)
        }

        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(if (existing == null) "نص جديد" else "تعديل النص")
            .setView(box)
            .setPositiveButton("حفظ") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) {
                    if (existing == null) book.addText(t, font, color)
                    else book.updateText(existing, t, font, color)
                }
            }
            .setNegativeButton("إلغاء", null)
            .create()
        dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dlg.show()
    }

    // ---------- more ----------

    private fun showMore() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setItems(arrayOf("حذف هذه الصفحة")) { _, _ ->
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setMessage("حذف هذه الصفحة بكل ما فيها؟")
                    .setPositiveButton("حذف") { _, _ -> book.deletePage() }
                    .setNegativeButton("إلغاء", null)
                    .show()
            }
            .show()
    }

    // ---------- photos ----------

    @Suppress("DEPRECATION")
    private fun pickPhotos() {
        val i = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(i, pickCode)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pickCode || resultCode != RESULT_OK || data == null) return

        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
        } else {
            val u = data.data
            if (u != null) uris.add(u)
        }
        if (uris.isEmpty()) return

        thread {
            val files = ArrayList<String>()
            for (u in uris) {
                val name = importPhoto(u)
                if (name != null) files.add(name)
            }
            runOnUiThread {
                if (files.isEmpty()) toast("تعذر فتح الصور") else book.addPhotos(files)
            }
        }
    }

    /** Copies a picked photo into the app (max 1600 px, rotated upright) and returns its file name. */
    private fun importPhoto(uri: Uri): String? {
        try {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (max(o.outWidth, o.outHeight) / (s * 2) >= 1600) s *= 2
            val o2 = BitmapFactory.Options().apply { inSampleSize = s }
            var bm = contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, o2)
            } ?: return null

            val rot = contentResolver.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                    6 -> 90f
                    3 -> 180f
                    8 -> 270f
                    else -> 0f
                }
            } ?: 0f

            val m = Matrix()
            if (rot != 0f) m.postRotate(rot)
            val longest = max(bm.width, bm.height)
            if (longest > 1600) {
                val k = 1600f / longest
                m.postScale(k, k)
            }
            if (!m.isIdentity) {
                bm = Bitmap.createBitmap(bm, 0, 0, bm.width, bm.height, m, true)
            }

            val dir = File(filesDir, "images")
            dir.mkdirs()
            val name = UUID.randomUUID().toString() + ".jpg"
            FileOutputStream(File(dir, name)).use { bm.compress(Bitmap.CompressFormat.JPEG, 88, it) }
            return name
        } catch (e: Exception) {
            return null
        }
    }
}
