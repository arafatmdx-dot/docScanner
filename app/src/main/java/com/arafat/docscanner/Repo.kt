package com.arafat.docscanner

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ---------------------------------------------------------------- models

data class Page(
    val orig: String,          // untouched source image (rotation & signature are baked in)
    val file: String,          // rendered image with filter applied
    val filter: String = "original",
    val ocr: String = ""
)

data class Doc(
    val id: String,
    val name: String,
    val created: Long,
    val modified: Long,
    val pages: List<Page>,
    val folder: String = ""
) {
    val searchText: String get() = name + " " + pages.joinToString(" ") { it.ocr }
}

data class AppSettings(
    val a4: Boolean = true,
    val quality: String = "medium",   // low | medium | high
    val watermark: String = ""
) {
    val maxPx: Int get() = when (quality) { "low" -> 1240; "high" -> 2480; else -> 1754 }
    val jpegQ: Int get() = when (quality) { "low" -> 68; "high" -> 90; else -> 80 }

    fun save(ctx: Context) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean("a4", a4).putString("quality", quality).putString("watermark", watermark)
            .apply()
    }

    companion object {
        fun load(ctx: Context): AppSettings {
            val p = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            return AppSettings(
                p.getBoolean("a4", true),
                p.getString("quality", "medium") ?: "medium",
                p.getString("watermark", "") ?: ""
            )
        }
    }
}

object Filters {
    val all = listOf(
        "original" to "Original",
        "clean" to "Remove Shadow",
        "magic" to "Magic Color",
        "lighten" to "Lighten",
        "gray" to "Grayscale",
        "bw" to "Black & White",
        "bwsoft" to "B&W Soft"
    )

    fun label(id: String) = all.firstOrNull { it.first == id }?.second ?: "Original"

    private fun contrast(c: Float, bright: Float): ColorMatrix {
        val t = (1f - c) * 128f + bright
        return ColorMatrix(
            floatArrayOf(
                c, 0f, 0f, 0f, t,
                0f, c, 0f, 0f, t,
                0f, 0f, c, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    fun matrix(id: String): ColorMatrix? = when (id) {
        "magic" -> ColorMatrix().apply { setSaturation(1.25f); postConcat(contrast(1.35f, 14f)) }
        "lighten" -> contrast(1.1f, 32f)
        "gray" -> ColorMatrix().apply { setSaturation(0f); postConcat(contrast(1.15f, 6f)) }
        "bw" -> ColorMatrix().apply { setSaturation(0f); postConcat(contrast(3.2f, 24f)) }
        "bwsoft" -> ColorMatrix().apply { setSaturation(0f); postConcat(contrast(1.8f, 26f)) }
        else -> null
    }
}

// ---------------------------------------------------------------- image helpers

internal fun uid() = UUID.randomUUID().toString().replace("-", "").take(12)

fun imageSize(f: File): Pair<Int, Int> {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    return o.outWidth to o.outHeight
}

fun decodeScaled(f: File, maxDim: Int): Bitmap {
    val (w, h) = imageSize(f)
    if (w <= 0 || h <= 0) error("Not a readable image")
    var s = 1
    while (max(w, h) / (s * 2) >= maxDim) s *= 2
    val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        ?: error("Could not decode image")
    val big = max(b.width, b.height)
    if (big <= maxDim) return b
    val k = maxDim.toFloat() / big
    val scaled = Bitmap.createScaledBitmap(b, (b.width * k).roundToInt(), (b.height * k).roundToInt(), true)
    if (scaled !== b) b.recycle()
    return scaled
}

internal fun rotateBitmap(b: Bitmap, deg: Float): Bitmap {
    val m = Matrix().apply { postRotate(deg) }
    val r = Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    if (r !== b) b.recycle()
    return r
}

internal fun saveJpeg(b: Bitmap, f: File, q: Int) {
    FileOutputStream(f).use { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
}

fun safeFileName(name: String): String =
    name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").trim().ifEmpty { "document" }

// ---------------------------------------------------------------- repository

class DocRepository(val ctx: Context) {

    internal val root = File(ctx.filesDir, "docs").apply { mkdirs() }
    private val sigFile = File(ctx.filesDir, "signature.png")

    internal fun dir(id: String) = File(root, id)
    fun fileOf(doc: Doc, p: Page) = File(dir(doc.id), p.file)

    fun defaultName(): String =
        "docScan " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date())

    // ---- persistence

    fun list(): List<Doc> =
        (root.listFiles() ?: emptyArray()).mapNotNull { load(it.name) }

    fun load(id: String): Doc? = try {
        val j = JSONObject(File(dir(id), "meta.json").readText())
        val arr = j.getJSONArray("pages")
        val pages = (0 until arr.length()).map {
            val p = arr.getJSONObject(it)
            Page(p.getString("orig"), p.getString("file"), p.optString("filter", "original"), p.optString("ocr", ""))
        }
        Doc(j.getString("id"), j.getString("name"), j.getLong("created"), j.getLong("modified"), pages, j.optString("folder", ""))
    } catch (e: Exception) {
        null
    }

    internal fun save(doc: Doc) {
        val arr = JSONArray()
        doc.pages.forEach {
            arr.put(JSONObject().put("orig", it.orig).put("file", it.file).put("filter", it.filter).put("ocr", it.ocr))
        }
        val j = JSONObject().put("id", doc.id).put("name", doc.name)
            .put("created", doc.created).put("modified", doc.modified).put("pages", arr).put("folder", doc.folder)
        val dir = dir(doc.id).apply { mkdirs() }
        val tmp = File(dir, "meta.tmp")
        tmp.writeText(j.toString())
        tmp.renameTo(File(dir, "meta.json"))
    }

    internal fun update(doc: Doc): Doc = doc.copy(modified = System.currentTimeMillis()).also { save(it) }

    internal fun newDoc(name: String?): Doc {
        val now = System.currentTimeMillis()
        val d = Doc(uid(), name?.takeIf { it.isNotBlank() } ?: defaultName(), now, now, emptyList())
        dir(d.id).mkdirs()
        return d
    }

    // ---- rendering

    internal fun render(dir: File, p: Page): Page {
        val newName = "r_${uid()}.jpg"
        val out = File(dir, newName)
        val m = Filters.matrix(p.filter)
        if (p.filter == "clean") {
            val src = decodeScaled(File(dir, p.orig), 3500)
            val dst = cleanBitmap(src)
            src.recycle()
            saveJpeg(dst, out, 92)
            dst.recycle()
        } else if (m == null) {
            File(dir, p.orig).copyTo(out, overwrite = true)
        } else {
            val src = decodeScaled(File(dir, p.orig), 3500)
            val dst = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            Canvas(dst).drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(m)
            })
            src.recycle()
            saveJpeg(dst, out, 92)
            dst.recycle()
        }
        if (p.file.isNotEmpty()) File(dir, p.file).delete()
        return p.copy(file = newName)
    }

    /** Makes sure the stored original is an upright JPEG no bigger than 3500 px. */
    private fun normalize(f: File) {
        val rot = try { ExifInterface(f.path).rotationDegrees } catch (e: Exception) { 0 }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0) error("Not a readable image")
        if (rot != 0 || o.outMimeType != "image/jpeg" || max(o.outWidth, o.outHeight) > 3500) {
            var b = decodeScaled(f, 3500)
            if (o.outMimeType != "image/jpeg") {     // flatten transparent PNGs on white
                val w = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
                Canvas(w).apply { drawColor(Color.WHITE); drawBitmap(b, 0f, 0f, null) }
                b.recycle(); b = w
            }
            if (rot != 0) b = rotateBitmap(b, rot.toFloat())
            saveJpeg(b, f, 95)
            b.recycle()
        }
    }

    internal fun importImage(dir: File, uri: Uri): Page {
        val name = "o_${uid()}.jpg"
        val f = File(dir, name)
        (ctx.contentResolver.openInputStream(uri) ?: error("Cannot open image")).use { inp ->
            FileOutputStream(f).use { inp.copyTo(it) }
        }
        normalize(f)
        return render(dir, Page(name, ""))
    }

    // ---- public operations (all run off the main thread)

    suspend fun createFromUris(uris: List<Uri>, name: String? = null): Doc = withContext(Dispatchers.IO) {
        val d = newDoc(name)
        val pages = uris.map { importImage(dir(d.id), it) }
        update(d.copy(pages = pages))
    }

    suspend fun addUris(doc: Doc, uris: List<Uri>): Doc = withContext(Dispatchers.IO) {
        val pages = doc.pages + uris.map { importImage(dir(doc.id), it) }
        update(doc.copy(pages = pages))
    }

    fun displayName(uri: Uri): String? = try {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        }
    } catch (e: Exception) { null }

    suspend fun importPdf(uri: Uri): Doc = withContext(Dispatchers.IO) {
        val d = newDoc(displayName(uri))
        val dir = dir(d.id)
        val pages = mutableListOf<Page>()
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open PDF")
        try {
            val r = PdfRenderer(pfd)
            try {
                for (i in 0 until r.pageCount) {
                    val pg = r.openPage(i)
                    try {
                        val k = 2000f / max(pg.width, pg.height)
                        val bmp = Bitmap.createBitmap(
                            (pg.width * k).roundToInt().coerceAtLeast(1),
                            (pg.height * k).roundToInt().coerceAtLeast(1),
                            Bitmap.Config.ARGB_8888
                        )
                        bmp.eraseColor(Color.WHITE)
                        pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val n = "o_${uid()}.jpg"
                        saveJpeg(bmp, File(dir, n), 92)
                        bmp.recycle()
                        pages += render(dir, Page(n, ""))
                    } finally { pg.close() }
                }
            } finally { r.close() }
        } finally { pfd.close() }
        if (pages.isEmpty()) { dir.deleteRecursively(); error("PDF has no pages") }
        update(d.copy(pages = pages))
    }

    suspend fun rename(doc: Doc, name: String): Doc = withContext(Dispatchers.IO) {
        update(doc.copy(name = name.trim().ifEmpty { doc.name }))
    }

    suspend fun delete(doc: Doc) = withContext(Dispatchers.IO) { dir(doc.id).deleteRecursively() }

    suspend fun setFilter(doc: Doc, indices: List<Int>, filter: String): Doc = withContext(Dispatchers.IO) {
        val pages = doc.pages.toMutableList()
        for (i in indices) pages[i] = render(dir(doc.id), pages[i].copy(filter = filter))
        update(doc.copy(pages = pages))
    }

    internal fun replaceOrig(dir: File, p: Page, b: Bitmap): Page {
        val n = "o_${uid()}.jpg"
        saveJpeg(b, File(dir, n), 95)
        File(dir, p.orig).delete()
        return render(dir, p.copy(orig = n))
    }

    suspend fun rotate(doc: Doc, idx: Int, deg: Float = 90f): Doc = withContext(Dispatchers.IO) {
        val dir = dir(doc.id)
        val p = doc.pages[idx]
        val b = rotateBitmap(decodeScaled(File(dir, p.orig), 3500), deg)
        val np = replaceOrig(dir, p, b)
        b.recycle()
        update(doc.copy(pages = doc.pages.toMutableList().also { it[idx] = np }))
    }

    suspend fun deletePage(doc: Doc, idx: Int): Doc = withContext(Dispatchers.IO) {
        val p = doc.pages[idx]
        File(dir(doc.id), p.orig).delete(); File(dir(doc.id), p.file).delete()
        update(doc.copy(pages = doc.pages.toMutableList().also { it.removeAt(idx) }))
    }

    suspend fun movePage(doc: Doc, from: Int, to: Int): Doc = withContext(Dispatchers.IO) {
        if (to !in doc.pages.indices) return@withContext doc
        val l = doc.pages.toMutableList()
        val p = l.removeAt(from); l.add(to, p)
        update(doc.copy(pages = l))
    }

    suspend fun applySignature(doc: Doc, idx: Int, sig: Bitmap, nx: Float, ny: Float, widthFrac: Float): Doc =
        withContext(Dispatchers.IO) {
            val dir = dir(doc.id)
            val p = doc.pages[idx]
            val src = decodeScaled(File(dir, p.orig), 3500)
            val out = src.copy(Bitmap.Config.ARGB_8888, true)
            src.recycle()
            val w = out.width * widthFrac
            val h = w * sig.height / sig.width
            val cx = nx * out.width
            val cy = ny * out.height
            Canvas(out).drawBitmap(sig, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            val np = replaceOrig(dir, p, out)
            out.recycle()
            update(doc.copy(pages = doc.pages.toMutableList().also { it[idx] = np }))
        }

    fun savedSignature(): Bitmap? = if (sigFile.exists()) BitmapFactory.decodeFile(sigFile.path) else null

    fun saveSignature(b: Bitmap) {
        FileOutputStream(sigFile).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    suspend fun ocr(doc: Doc, indices: List<Int>): Doc = withContext(Dispatchers.IO) {
        val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val pages = doc.pages.toMutableList()
        try {
            for (i in indices) {
                val b = decodeScaled(fileOf(doc, pages[i]), 2500)
                val text = rec.process(InputImage.fromBitmap(b, 0)).await().text
                b.recycle()
                pages[i] = pages[i].copy(ocr = text)
            }
        } finally { rec.close() }
        update(doc.copy(pages = pages))
    }

    // ---- PDF (own tiny writer: pages are stored as JPEG, so files stay small)

    suspend fun buildPdf(doc: Doc, s: AppSettings): File = withContext(Dispatchers.IO) {
        val outDir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        outDir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
        val out = File(outDir, safeFileName(doc.name) + ".pdf")
        val w = PdfWriter(out)
        val catalog = w.alloc()
        val pagesId = w.alloc()
        val font = w.alloc()
        val gs = w.alloc()
        w.obj(font, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >>")
        w.obj(gs, "<< /Type /ExtGState /ca 0.16 /CA 0.16 >>")
        val wm = s.watermark.filter { it.code in 32..126 }.trim()
        val kids = mutableListOf<Int>()

        for (p in doc.pages) {
            val bmp = decodeScaled(fileOf(doc, p), s.maxPx)
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, s.jpegQ, bos)
            val iw = bmp.width.toFloat(); val ih = bmp.height.toFloat()
            val iwI = bmp.width; val ihI = bmp.height
            bmp.recycle()

            val pw: Float; val ph: Float
            if (s.a4) {
                if (iw > ih) { pw = 842f; ph = 595f } else { pw = 595f; ph = 842f }
            } else {
                if (iw >= ih) { pw = 842f; ph = 842f * ih / iw } else { pw = 595f; ph = 595f * ih / iw }
            }
            val margin = if (s.a4) 18f else 0f
            val sc = min((pw - 2 * margin) / iw, (ph - 2 * margin) / ih)
            val dw = iw * sc; val dh = ih * sc
            val dx = (pw - dw) / 2; val dy = (ph - dh) / 2

            val img = w.alloc()
            w.stream(img, "/Type /XObject /Subtype /Image /Width $iwI /Height $ihI /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", bos.toByteArray())

            val c = StringBuilder()
            c.append("q ${f(dw)} 0 0 ${f(dh)} ${f(dx)} ${f(dy)} cm /Im0 Do Q\n")
            if (wm.isNotEmpty()) {
                val target = min(pw, ph) * 0.95f
                val size = min(90f, target / (0.62f * wm.length))
                val tw = 0.62f * size * wm.length
                val a = Math.toRadians(35.0)
                val co = cos(a).toFloat(); val si = sin(a).toFloat()
                val tx = pw / 2 - co * tw / 2 + si * size * 0.35f
                val ty = ph / 2 - si * tw / 2 - co * size * 0.35f
                val esc = wm.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                c.append("q /GS0 gs 0.35 0.35 0.35 rg BT /F1 ${f(size)} Tf ${f(co)} ${f(si)} ${f(-si)} ${f(co)} ${f(tx)} ${f(ty)} Tm ($esc) Tj ET Q\n")
            }
            val content = w.alloc()
            w.stream(content, "", c.toString().toByteArray(Charsets.ISO_8859_1))

            val page = w.alloc()
            w.obj(page, "<< /Type /Page /Parent $pagesId 0 R /MediaBox [0 0 ${f(pw)} ${f(ph)}] " +
                    "/Resources << /XObject << /Im0 $img 0 R >> /Font << /F1 $font 0 R >> /ExtGState << /GS0 $gs 0 R >> >> " +
                    "/Contents $content 0 R >>")
            kids += page
        }
        w.obj(pagesId, "<< /Type /Pages /Kids [${kids.joinToString(" ") { "$it 0 R" }}] /Count ${kids.size} >>")
        w.obj(catalog, "<< /Type /Catalog /Pages $pagesId 0 R >>")
        w.finish(catalog)
        out
    }

    private fun f(v: Float) = String.format(Locale.US, "%.3f", v)
}

/** Minimal streaming PDF writer (PDF 1.4). */
class PdfWriter(file: File) {
    private val out = BufferedOutputStream(FileOutputStream(file))
    private var pos = 0L
    private val offsets = HashMap<Int, Long>()
    private var next = 1

    init {
        w("%PDF-1.4\n")
        w(byteArrayOf(0x25, 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), 0x0A))
    }

    fun alloc(): Int = next++

    private fun w(b: ByteArray) { out.write(b); pos += b.size }
    private fun w(s: String) = w(s.toByteArray(Charsets.ISO_8859_1))

    fun obj(id: Int, body: String) {
        offsets[id] = pos
        w("$id 0 obj\n$body\nendobj\n")
    }

    fun stream(id: Int, dict: String, data: ByteArray) {
        offsets[id] = pos
        w("$id 0 obj\n<< $dict /Length ${data.size} >>\nstream\n")
        w(data)
        w("\nendstream\nendobj\n")
    }

    fun finish(root: Int) {
        val xref = pos
        w("xref\n0 $next\n")
        w("0000000000 65535 f \n")
        for (i in 1 until next) w(String.format(Locale.US, "%010d 00000 n \n", offsets[i] ?: 0L))
        w("trailer\n<< /Size $next /Root $root 0 R >>\nstartxref\n$xref\n%%EOF\n")
        out.close()
    }
}

// ---------------------------------------------------------------- saving to phone storage

object Exports {
    fun needsLegacyPermission(ctx: Context) =
        Build.VERSION.SDK_INT < 29 &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED

    /** Copies [src] into Downloads/docScanner (or Pictures/docScanner for images). Returns the folder shown to the user. */
    suspend fun saveToPublic(ctx: Context, src: File, displayName: String, mime: String, image: Boolean): String =
        withContext(Dispatchers.IO) {
            val folder = (if (image) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS) + "/docScanner"
            if (Build.VERSION.SDK_INT >= 29) {
                val coll = if (image) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                }
                val uri = ctx.contentResolver.insert(coll, v) ?: error("Could not create file")
                (ctx.contentResolver.openOutputStream(uri) ?: error("Could not write file")).use { o ->
                    src.inputStream().use { it.copyTo(o) }
                }
            } else {
                @Suppress("DEPRECATION")
                val base = Environment.getExternalStoragePublicDirectory(
                    if (image) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
                )
                val d = File(base, "docScanner").apply { mkdirs() }
                var target = File(d, displayName)
                var n = 1
                while (target.exists()) {
                    target = File(d, displayName.substringBeforeLast('.') + " ($n)." + displayName.substringAfterLast('.'))
                    n++
                }
                src.copyTo(target)
                MediaScannerConnection.scanFile(ctx, arrayOf(target.path), null, null)
            }
            folder
        }
}
