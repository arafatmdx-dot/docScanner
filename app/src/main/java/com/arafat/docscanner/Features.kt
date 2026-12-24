package com.arafat.docscanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ================================================================ shadow / stain removal

/** Evens out lighting: estimates the paper background and divides it out, so shadows and stains fade to white. */
fun cleanBitmap(src: Bitmap): Bitmap {
    val w = src.width; val h = src.height
    val sw = max(1, w / 24); val sh = max(1, h / 24)
    val small = Bitmap.createScaledBitmap(src, sw, sh, true)
    val sp = IntArray(sw * sh); small.getPixels(sp, 0, sw, 0, 0, sw, sh); small.recycle()
    // max filter (removes dark ink, keeps paper), two passes
    var cur = sp
    repeat(2) {
        val nx = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var r = 0; var g = 0; var b = 0
            for (dy in -2..2) {
                val yy = (y + dy).coerceIn(0, sh - 1)
                for (dx in -2..2) {
                    val c = cur[yy * sw + (x + dx).coerceIn(0, sw - 1)]
                    r = max(r, (c shr 16) and 255); g = max(g, (c shr 8) and 255); b = max(b, c and 255)
                }
            }
            nx[y * sw + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        cur = nx
    }
    val bgSmall = Bitmap.createBitmap(cur, sw, sh, Bitmap.Config.ARGB_8888)
    val bg = Bitmap.createScaledBitmap(bgSmall, w, h, true); bgSmall.recycle()
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val row = IntArray(w); val brow = IntArray(w)
    fun ch(v: Int, b: Int): Int {
        val n = if (b <= 0) 255 else v * 255 / b
        // gentle contrast boost and push near-white to white
        val c = ((n - 128) * 1.15f + 128 + 8).roundToInt()
        return if (c > 238) 255 else c.coerceIn(0, 255)
    }
    for (y in 0 until h) {
        src.getPixels(row, 0, w, 0, y, w, 1)
        bg.getPixels(brow, 0, w, 0, y, w, 1)
        for (x in 0 until w) {
            val c = row[x]; val b = brow[x]
            val r = ch((c shr 16) and 255, (b shr 16) and 255)
            val g = ch((c shr 8) and 255, (b shr 8) and 255)
            val bl = ch(c and 255, b and 255)
            row[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
        }
        out.setPixels(row, 0, w, 0, y, w, 1)
    }
    bg.recycle()
    return out
}

// ================================================================ annotations

data class Stroke(val pts: List<Pair<Float, Float>>, val color: Int, val width: Float, val alpha: Int = 255)
data class TextMark(val x: Float, val y: Float, val text: String, val color: Int, val size: Float)

fun drawAnnotations(c: Canvas, w: Float, h: Float, strokes: List<Stroke>, texts: List<TextMark>) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    for (s in strokes) {
        if (s.pts.isEmpty()) continue
        p.color = s.color; p.alpha = s.alpha; p.strokeWidth = max(1f, s.width * w)
        val path = android.graphics.Path()
        path.moveTo(s.pts[0].first * w, s.pts[0].second * h)
        if (s.pts.size == 1) path.lineTo(s.pts[0].first * w + 0.5f, s.pts[0].second * h)
        for (k in 1 until s.pts.size) path.lineTo(s.pts[k].first * w, s.pts[k].second * h)
        c.drawPath(path, p)
    }
    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    for (t in texts) {
        tp.color = t.color; tp.textSize = max(4f, t.size * w)
        var y = t.y * h
        t.text.split("\n").forEach { line -> c.drawText(line, t.x * w, y, tp); y += tp.textSize * 1.2f }
    }
}

// ================================================================ repository features

suspend fun DocRepository.annotate(doc: Doc, idx: Int, strokes: List<Stroke>, texts: List<TextMark>): Doc =
    withContext(Dispatchers.IO) {
        val dir = dir(doc.id); val p = doc.pages[idx]
        val src = decodeScaled(File(dir, p.orig), 3500)
        val out = src.copy(Bitmap.Config.ARGB_8888, true); src.recycle()
        drawAnnotations(Canvas(out), out.width.toFloat(), out.height.toFloat(), strokes, texts)
        val np = replaceOrig(dir, p, out); out.recycle()
        update(doc.copy(pages = doc.pages.toMutableList().also { it[idx] = np }))
    }

/** ID card: front (and back) placed at real card size on one A4 page, ready to print. */
suspend fun DocRepository.createIdCard(uris: List<Uri>): Doc = withContext(Dispatchers.IO) {
    val d = newDoc("ID Card " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date()))
    val dir = dir(d.id)
    val pageW = 2480; val pageH = 3508                      // A4 at 300 dpi
    val cardW = (pageW * 85.6f / 210f).roundToInt()          // real ID-1 card width
    val page = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
    val c = Canvas(page); c.drawColor(Color.WHITE)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val imgs = uris.take(2).map { importImage(dir, it) }
    var y = 420f
    for (pg in imgs) {
        val b = decodeScaled(File(dir, pg.orig), 2000)
        val landscape = b.width >= b.height
        val tw = if (landscape) cardW.toFloat() else cardW * 0.63f
        val th = tw * b.height / b.width
        val x = (pageW - tw) / 2
        c.drawBitmap(b, null, RectF(x, y, x + tw, y + th), paint)
        y += th + 300f
        b.recycle()
        File(dir, pg.orig).delete(); File(dir, pg.file).delete()
    }
    val n = "o_${uid()}.jpg"
    saveJpeg(page, File(dir, n), 92); page.recycle()
    update(d.copy(pages = listOf(render(dir, Page(n, "")))))
}

/** Book mode: splits a two-page spread into left and right pages. */
suspend fun DocRepository.splitPage(doc: Doc, idx: Int): Doc = withContext(Dispatchers.IO) {
    val dir = dir(doc.id); val p = doc.pages[idx]
    val b = decodeScaled(File(dir, p.orig), 3500)
    val half = b.width / 2
    val left = Bitmap.createBitmap(b, 0, 0, half, b.height)
    val right = Bitmap.createBitmap(b, half, 0, b.width - half, b.height)
    b.recycle()
    val nl = "o_${uid()}.jpg"; val nr = "o_${uid()}.jpg"
    saveJpeg(left, File(dir, nl), 95); saveJpeg(right, File(dir, nr), 95)
    left.recycle(); right.recycle()
    File(dir, p.orig).delete(); File(dir, p.file).delete()
    val pl = render(dir, Page(nl, "", p.filter)); val pr = render(dir, Page(nr, "", p.filter))
    update(doc.copy(pages = doc.pages.toMutableList().also { it.removeAt(idx); it.add(idx, pr); it.add(idx, pl) }))
}

/** Collage: puts 2 or 4 pages onto each new A4 page (new document). */
suspend fun DocRepository.collage(doc: Doc, perPage: Int): Doc = withContext(Dispatchers.IO) {
    val d = newDoc(doc.name + " (collage)").copy(folder = doc.folder)
    val dir = dir(d.id)
    val pageW = 2480; val pageH = 3508; val gap = 60
    val cols = if (perPage == 4) 2 else 1
    val rows = 2
    val cellW = (pageW - gap * (cols + 1)) / cols
    val cellH = (pageH - gap * (rows + 1)) / rows
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val out = mutableListOf<Page>()
    doc.pages.chunked(perPage).forEach { group ->
        val page = Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888)
        val c = Canvas(page); c.drawColor(Color.WHITE)
        group.forEachIndexed { i, p ->
            val b = decodeScaled(fileOf(doc, p), 1800)
            val col = i % cols; val row = i / cols
            val s = min(cellW.toFloat() / b.width, cellH.toFloat() / b.height)
            val w = b.width * s; val h = b.height * s
            val x = gap + col * (cellW + gap) + (cellW - w) / 2
            val y = gap + row * (cellH + gap) + (cellH - h) / 2
            c.drawBitmap(b, null, RectF(x, y, x + w, y + h), paint)
            b.recycle()
        }
        val n = "o_${uid()}.jpg"
        saveJpeg(page, File(dir, n), 92); page.recycle()
        out += render(dir, Page(n, ""))
    }
    update(d.copy(pages = out))
}

private fun DocRepository.copyPagesInto(src: Doc, pages: List<Page>, target: Doc): List<Page> {
    val from = dir(src.id); val to = dir(target.id)
    return pages.map { p ->
        val no = "o_${uid()}.jpg"; val nf = "r_${uid()}.jpg"
        File(from, p.orig).copyTo(File(to, no)); File(from, p.file).copyTo(File(to, nf))
        p.copy(orig = no, file = nf)
    }
}

suspend fun DocRepository.merge(docs: List<Doc>): Doc = withContext(Dispatchers.IO) {
    val d = newDoc(docs.first().name + " (merged)")
    val pages = docs.flatMap { copyPagesInto(it, it.pages, d) }
    update(d.copy(pages = pages))
}

suspend fun DocRepository.extract(doc: Doc, indices: List<Int>): Doc = withContext(Dispatchers.IO) {
    val d = newDoc(doc.name + " (pages)").copy(folder = doc.folder)
    update(d.copy(pages = copyPagesInto(doc, indices.sorted().map { doc.pages[it] }, d)))
}

suspend fun DocRepository.setFolder(doc: Doc, folder: String): Doc = withContext(Dispatchers.IO) {
    update(doc.copy(folder = folder.trim()))
}

// ================================================================ text exports

fun ocrText(doc: Doc): String =
    doc.pages.mapIndexed { i, p -> if (doc.pages.size > 1) "— Page ${i + 1} —\n${p.ocr.trim()}" else p.ocr.trim() }
        .joinToString("\n\n")

suspend fun DocRepository.exportTxt(doc: Doc): File = withContext(Dispatchers.IO) {
    val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, safeFileName(doc.name) + ".txt")
    f.writeText(ocrText(doc)); f
}

private fun xmlEsc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    .filter { it == '\t' || it == '\n' || it.code >= 0x20 }

/** Word (.docx) with the OCR text of every page, one page per Word page. */
suspend fun DocRepository.exportDocx(doc: Doc): File = withContext(Dispatchers.IO) {
    val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, safeFileName(doc.name) + ".docx")
    val body = StringBuilder()
    doc.pages.forEachIndexed { i, p ->
        if (i > 0) body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
        val lines = p.ocr.ifBlank { "" }.split("\n")
        for (line in lines) {
            body.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(xmlEsc(line)).append("</w:t></w:r></w:p>")
        }
    }
    val documentXml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" +
            body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/></w:sectPr>" +
            "</w:body></w:document>"
    val contentTypes = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
            "</Types>"
    val rels = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>" +
            "</Relationships>"
    ZipOutputStream(FileOutputStream(f)).use { z ->
        fun put(name: String, text: String) {
            z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray(Charsets.UTF_8)); z.closeEntry()
        }
        put("[Content_Types].xml", contentTypes)
        put("_rels/.rels", rels)
        put("word/document.xml", documentXml)
    }
    f
}

// ================================================================ print

fun printPdf(ctx: Context, pdf: File, jobName: String) {
    val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
    pm.print(jobName, object : PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?,
            cancellationSignal: CancellationSignal?, callback: LayoutResultCallback, extras: Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) { callback.onLayoutCancelled(); return }
            callback.onLayoutFinished(
                PrintDocumentInfo.Builder(pdf.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true
            )
        }

        override fun onWrite(
            pages: Array<out PageRange>?, destination: ParcelFileDescriptor,
            cancellationSignal: CancellationSignal?, callback: WriteResultCallback
        ) {
            try {
                pdf.inputStream().use { inp ->
                    FileOutputStream(destination.fileDescriptor).use { inp.copyTo(it) }
                }
                callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: Exception) {
                callback.onWriteFailed(e.message)
            }
        }
    }, null)
}

// ================================================================ translate (on-device, Google ML Kit)

object Langs {
    val all = listOf(
        TranslateLanguage.ENGLISH to "English",
        TranslateLanguage.BENGALI to "বাংলা (Bengali)",
        TranslateLanguage.HINDI to "Hindi",
        TranslateLanguage.URDU to "Urdu",
        TranslateLanguage.ARABIC to "Arabic",
        TranslateLanguage.ITALIAN to "Italian",
        TranslateLanguage.SPANISH to "Spanish",
        TranslateLanguage.FRENCH to "French",
        TranslateLanguage.GERMAN to "German",
        TranslateLanguage.CHINESE to "Chinese",
        TranslateLanguage.JAPANESE to "Japanese",
        TranslateLanguage.KOREAN to "Korean",
        TranslateLanguage.RUSSIAN to "Russian",
        TranslateLanguage.MALAY to "Malay"
    )
}

suspend fun translateText(text: String, from: String, to: String): String {
    val t = Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build())
    try {
        t.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        val out = StringBuilder()
        for (line in text.split("\n")) {
            if (line.isBlank()) out.append("\n") else out.append(t.translate(line).await()).append("\n")
        }
        return out.toString().trimEnd()
    } finally {
        t.close()
    }
}

// ================================================================ backup / restore

suspend fun DocRepository.backup(): File = withContext(Dispatchers.IO) {
    val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() },
        "docScanner-backup-" + SimpleDateFormat("yyyy-MM-dd_HH.mm", Locale.US).format(Date()) + ".zip")
    ZipOutputStream(FileOutputStream(f)).use { z ->
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            z.putNextEntry(ZipEntry("docs/" + file.relativeTo(root).path.replace('\\', '/')))
            file.inputStream().use { it.copyTo(z) }
            z.closeEntry()
        }
    }
    f
}

/** Restores a backup zip. Documents that already exist are kept. Returns how many documents were added. */
suspend fun DocRepository.restore(uri: Uri): Int = withContext(Dispatchers.IO) {
    val before = root.list()?.toSet() ?: emptySet()
    val canonRoot = root.canonicalPath + File.separator
    (ctx.contentResolver.openInputStream(uri) ?: error("Cannot open file")).use { ins ->
        ZipInputStream(ins).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.startsWith("docs/")) {
                    val rel = e.name.removePrefix("docs/")
                    val docId = rel.substringBefore('/')
                    val target = File(root, rel)
                    if (docId !in before && target.canonicalPath.startsWith(canonRoot)) {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { z.copyTo(it) }
                    }
                }
                z.closeEntry()
                e = z.nextEntry
            }
        }
    }
    ((root.list()?.toSet() ?: emptySet()) - before).count { File(root, "$it/meta.json").exists() }
}

// ================================================================ app lock

object AppLock {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("lock", Context.MODE_PRIVATE)
    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest(("docScanner:" + pin).toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun isSet(ctx: Context) = prefs(ctx).getString("pin", null) != null
    fun set(ctx: Context, pin: String) = prefs(ctx).edit().putString("pin", hash(pin)).apply()
    fun clear(ctx: Context) = prefs(ctx).edit().remove("pin").apply()
    fun check(ctx: Context, pin: String) = prefs(ctx).getString("pin", null) == hash(pin)
}
