package io.github.ninte86hl.hugminn

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The user's own designs for Rune's media (Rune Creator, Michel 17.12.): per system any number of templates, one of
 * them in use. A template is an own base picture (a cut-out cartridge or disc) or Hugminn's drawn medium, with layers
 * on it – own pictures (maker or system logos, seals …), texts, areas, and the places where Rune puts the game's
 * picture, its logo and the region. Everything is kept in Hugminn's own storage; nothing is shipped with Hugminn.
 */
object RuneTemplates {
    /** One layer; x, y, w, h are fractions of the medium. [under]: drawn below the base (it shows through its window). */
    class Layer(
        var type: String, // img, text, rect, art, logo, region
        var x: Float, var y: Float, var w: Float, var h: Float,
        var rot: Float = 0f, var color: Int = 0xFFFFFFFF.toInt(), var text: String = "", var file: String = "",
        var crop: Boolean = false, var round: Boolean = false, var under: Boolean = false,
    ) {
        fun json() = JSONObject().put("t", type).put("x", x.toDouble()).put("y", y.toDouble()).put("w", w.toDouble()).put("h", h.toDouble())
            .put("rot", rot.toDouble()).put("color", color).put("text", text).put("file", file).put("crop", crop).put("round", round).put("under", under)
        fun copy() = Layer(type, x, y, w, h, rot, color, text, file, crop, round, under)
        companion object {
            fun of(o: JSONObject) = Layer(o.optString("t"), o.optDouble("x").toFloat(), o.optDouble("y").toFloat(), o.optDouble("w").toFloat(), o.optDouble("h").toFloat(),
                o.optDouble("rot", 0.0).toFloat(), o.optInt("color", -1), o.optString("text"), o.optString("file"), o.optBoolean("crop"), o.optBoolean("round"), o.optBoolean("under"))
        }
    }

    class Template(var name: String, var base: String = "", var raster: Boolean = true, val layers: MutableList<Layer> = mutableListOf()) {
        fun json() = JSONObject().put("name", name).put("base", base).put("raster", raster).put("layers", JSONArray().also { a -> layers.forEach { a.put(it.json()) } })
        companion object {
            fun of(o: JSONObject) = Template(o.optString("name"), o.optString("base"), o.optBoolean("raster", true),
                o.optJSONArray("layers")?.let { a -> MutableList(a.length()) { Layer.of(a.getJSONObject(it)) } } ?: mutableListOf())
        }
    }

    /** All templates of one system and which is in use (-1: Hugminn's own). */
    class Set(var active: Int = -1, val list: MutableList<Template> = mutableListOf())

    private fun dir(ctx: Context) = File(ctx.filesDir, "rune").also { it.mkdirs() }
    fun assets(ctx: Context) = File(dir(ctx), "assets").also { it.mkdirs() }
    private fun file(ctx: Context, key: String) = File(dir(ctx), "$key.json")

    fun load(ctx: Context, key: String): Set = runCatching {
        val o = JSONObject(file(ctx, key).readText())
        val a = o.optJSONArray("list") ?: JSONArray()
        Set(o.optInt("active", -1), MutableList(a.length()) { Template.of(a.getJSONObject(it)) })
    }.getOrElse { Set() }

    fun save(ctx: Context, key: String, s: Set) {
        file(ctx, key).writeText(JSONObject().put("active", s.active).put("list", JSONArray().also { a -> s.list.forEach { a.put(it.json()) } }).toString())
        cache.remove(key)
    }

    private val cache = HashMap<String, Template?>()
    /** The template in use for a system, or null (Hugminn's own medium). */
    fun active(ctx: Context, key: String): Template? = cache.getOrPut(key) { load(ctx, key).let { s -> s.list.getOrNull(s.active) } }

    private val bitmaps = android.util.LruCache<String, Bitmap>(24)
    fun bitmap(ctx: Context, name: String): Bitmap? {
        if (name.isEmpty()) return null
        bitmaps.get(name)?.let { return it }
        val f = File(assets(ctx), name)
        if (!f.exists()) return null
        val b = runCatching {
            if (name.endsWith(".svg")) svg(f) else BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
        }.getOrNull() ?: return null
        bitmaps.put(name, b)
        return b
    }

    /** Plain SVGs are not read by Android itself; they are turned into a picture through a WebView-free path: not supported yet. */
    private fun svg(f: File): Bitmap? = null

    /** Copies a picked picture into Hugminn's storage; its new name, or null. */
    fun importAsset(ctx: Context, uri: android.net.Uri): String? = runCatching {
        val type = ctx.contentResolver.getType(uri) ?: ""
        val ext = if (type.contains("svg")) "svg" else "png"
        val name = "a" + System.currentTimeMillis().toString(36) + "." + ext
        val out = File(assets(ctx), name)
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            if (ext == "png") {
                // re-encoded as PNG (JPEG, WebP … too), at most 1600 px wide
                val b = BitmapFactory.decodeStream(inp) ?: return null
                val s = minOf(1f, 1600f / maxOf(b.width, b.height))
                val bb = if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
                out.outputStream().use { bb.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } else out.outputStream().use { inp.copyTo(it) }
        } ?: return null
        name
    }.getOrNull()

    /**
     * The window of a cut-out picture: the see-through part enclosed by the picture (not the outside around it),
     * as fractions (l, t, r, b); null if there is none. Measured on a small copy.
     */
    fun window(b: Bitmap): FloatArray? {
        val s = minOf(1f, 200f / maxOf(b.width, b.height))
        val sm = Bitmap.createScaledBitmap(b, maxOf(4, (b.width * s).toInt()), maxOf(4, (b.height * s).toInt()), false)
        val w = sm.width; val h = sm.height
        val px = IntArray(w * h); sm.getPixels(px, 0, w, 0, 0, w, h)
        val clear = BooleanArray(w * h) { android.graphics.Color.alpha(px[it]) < 40 }
        val outside = BooleanArray(w * h)
        // the outside starts at the corners only: a window may reach the edge (an NES cart's label recess does)
        val stack = ArrayDeque<Int>()
        stack += 0; stack += w - 1; stack += (h - 1) * w; stack += h * w - 1
        while (stack.isNotEmpty()) {
            val i = stack.removeLast()
            if (i < 0 || i >= w * h || outside[i] || !clear[i]) continue
            outside[i] = true
            val x = i % w
            if (x > 0) stack += i - 1; if (x < w - 1) stack += i + 1
            stack += i - w; stack += i + w
        }
        var l = w; var t = h; var r = -1; var bt = -1; var n = 0
        for (i in 0 until w * h) if (clear[i] && !outside[i]) { val x = i % w; val y = i / w; n++; if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > bt) bt = y }
        if (n < w * h / 50) return null
        return floatArrayOf(l.toFloat() / w, t.toFloat() / h, (r + 1f) / w, (bt + 1f) / h)
    }
}
