package com.arafat.docscanner

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val shared = sharedUris(intent)
        setContent { DocTheme { App(shared) } }
    }

    private fun sharedUris(i: Intent?): List<Uri> = when (i?.action) {
        Intent.ACTION_SEND ->
            listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        else -> emptyList()
    }
}

@Composable
fun DocTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Color(0xFF0F8F7E),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFCFF3EC),
            onPrimaryContainer = Color(0xFF00382F),
            secondary = Color(0xFF3F6B64),
            secondaryContainer = Color(0xFFDCEBE7),
            background = Color(0xFFF6FAF9),
            surface = Color(0xFFF6FAF9),
            surfaceVariant = Color(0xFFE3ECE9)
        ),
        content = content
    )
}

sealed interface Screen {
    data object Home : Screen
    data class Document(val id: String) : Screen
    data class Ocr(val id: String, val pages: List<Int>) : Screen
    data class Sign(val id: String, val page: Int) : Screen
    data class Annotate(val id: String, val page: Int) : Screen
    data object Settings : Screen
}

fun shareFiles(ctx: Context, files: List<File>, mime: String) {
    val uris = files.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", it) }
    val i = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).apply { type = mime; putExtra(Intent.EXTRA_STREAM, uris[0]) }
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime; putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
    }
    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(i, "Share"))
}

fun shareText(ctx: Context, text: String) {
    val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
    ctx.startActivity(Intent.createChooser(i, "Share text"))
}

@Composable
fun App(shared: List<Uri>) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val repo = remember { DocRepository(ctx.applicationContext) }
    val scope = rememberCoroutineScope()

    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    var docs by remember { mutableStateOf(listOf<Doc>()) }
    var busy by remember { mutableStateOf<String?>(null) }
    var settings by remember { mutableStateOf(AppSettings.load(ctx)) }
    var target by remember { mutableStateOf<String?>(null) }   // doc that receives new pages (null = new doc)
    var qrResult by remember { mutableStateOf<String?>(null) }
    var unlocked by rememberSaveable { mutableStateOf(!AppLock.isSet(ctx)) }
    var idMode by remember { mutableStateOf(false) }

    fun toast(msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

    fun refresh() {
        scope.launch { docs = withContext(Dispatchers.IO) { repo.list() } }
    }

    fun work(label: String, block: suspend () -> Unit) {
        scope.launch {
            busy = label
            try {
                block()
            } catch (e: Exception) {
                toast("Error: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busy = null
                refresh()
            }
        }
    }

    fun importUris(uris: List<Uri>, into: String?) = work("Saving pages…") {
        val existing = into?.let { withContext(Dispatchers.IO) { repo.load(it) } }
        val d = if (existing == null) repo.createFromUris(uris) else repo.addUris(existing, uris)
        screen = Screen.Document(d.id)
    }

    fun importPdf(uri: Uri) = work("Opening PDF…") {
        val d = repo.importPdf(uri)
        screen = Screen.Document(d.id)
    }

    // ---- launchers
    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val res = GmsDocumentScanningResult.fromActivityResultIntent(r.data)
            val uris = res?.pages?.map { it.imageUri } ?: emptyList()
            if (uris.isNotEmpty()) {
                if (idMode) work("Making ID card page…") { screen = Screen.Document(repo.createIdCard(uris).id) }
                else importUris(uris, target)
            }
        }
    }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) importUris(uris, target)
    }
    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importPdf(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work("Restoring…") { toast("Restored ${repo.restore(uri)} document(s)") }
    }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        toast(if (ok) "Permission granted. Tap Save again." else "Storage permission is needed to save files.")
    }

    fun startScan(into: String?, idCard: Boolean = false) {
        target = into
        idMode = idCard
        if (idCard) toast("ID card: scan the FRONT, then the BACK")
        val opts = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(if (idCard) 2 else 100)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(opts).getStartScanIntent(activity)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { toast("Scanner not available: ${it.message}") }
    }

    fun pickPhotos(into: String?) {
        target = into
        photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    fun scanQr() {
        GmsBarcodeScanning.getClient(ctx).startScan()
            .addOnSuccessListener { qrResult = it.rawValue ?: "" }
            .addOnFailureListener { toast("QR scanner not available: ${it.message}") }
    }

    // ---- export helpers
    fun sharePdf(d: Doc) = work("Creating PDF…") { shareFiles(ctx, listOf(repo.buildPdf(d, settings)), "application/pdf") }

    fun savePdf(d: Doc) {
        if (Exports.needsLegacyPermission(ctx)) { permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        work("Saving PDF…") {
            val f = repo.buildPdf(d, settings)
            val where = Exports.saveToPublic(ctx, f, f.name, "application/pdf", image = false)
            toast("Saved to $where")
        }
    }

    fun saveFile(f: File, mime: String) {
        if (Exports.needsLegacyPermission(ctx)) { permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        work("Saving…") { toast("Saved to " + Exports.saveToPublic(ctx, f, f.name, mime, image = false)) }
    }

    suspend fun ensureOcr(d: Doc): Doc {
        val missing = d.pages.indices.filter { d.pages[it].ocr.isBlank() }
        return if (missing.isEmpty()) d else repo.ocr(d, missing)
    }

    fun shareImages(d: Doc) = shareFiles(ctx, d.pages.map { repo.fileOf(d, it) }, "image/jpeg")

    fun saveImages(d: Doc) {
        if (Exports.needsLegacyPermission(ctx)) { permLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return }
        work("Saving images…") {
            var where = ""
            d.pages.forEachIndexed { i, p ->
                where = Exports.saveToPublic(ctx, repo.fileOf(d, p), "${safeFileName(d.name)}_${i + 1}.jpg", "image/jpeg", image = true)
            }
            toast("Saved ${d.pages.size} image(s) to $where")
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        if (shared.isNotEmpty()) {
            val pdf = shared.firstOrNull { ctx.contentResolver.getType(it) == "application/pdf" }
            if (pdf != null) importPdf(pdf) else importUris(shared, null)
        }
    }

    BackHandler(enabled = screen != Screen.Home) {
        screen = when (val s = screen) {
            is Screen.Ocr -> Screen.Document(s.id)
            is Screen.Sign -> Screen.Document(s.id)
            is Screen.Annotate -> Screen.Document(s.id)
            else -> Screen.Home
        }
    }

    if (!unlocked) {
        LockScreen(onUnlock = { unlocked = true })
        return
    }

    when (val s = screen) {
        Screen.Home -> HomeScreen(
            docs = docs,
            repo = repo,
            onOpen = { screen = Screen.Document(it.id) },
            onScan = { startScan(null) },
            onIdCard = { startScan(null, idCard = true) },
            onImportPhotos = { pickPhotos(null) },
            onImportPdf = { pdfLauncher.launch(arrayOf("application/pdf")) },
            onQr = { scanQr() },
            onSettings = { screen = Screen.Settings },
            onRename = { d, n -> work("Renaming…") { repo.rename(d, n) } },
            onDelete = { l -> work("Deleting…") { l.forEach { repo.delete(it) } } },
            onMerge = { l -> work("Merging…") { screen = Screen.Document(repo.merge(l).id) } },
            onMove = { l, f -> work("Moving…") { l.forEach { repo.setFolder(it, f) } } },
            onSharePdf = { sharePdf(it) }
        )

        is Screen.Document -> {
            val doc = docs.find { it.id == s.id }
            if (doc == null) {
                LaunchedEffect(s.id) { if (withContext(Dispatchers.IO) { repo.load(s.id) } == null) screen = Screen.Home }
            } else DocumentScreen(
                doc = doc,
                repo = repo,
                onBack = { screen = Screen.Home },
                onAddScan = { startScan(doc.id) },
                onAddPhotos = { pickPhotos(doc.id) },
                onRename = { n -> work("Renaming…") { repo.rename(doc, n) } },
                onDeleteDoc = { work("Deleting…") { repo.delete(doc); screen = Screen.Home } },
                onFilter = { idx, f -> work("Applying filter…") { repo.setFilter(doc, idx, f) } },
                onRotate = { i -> work("Rotating…") { repo.rotate(doc, i) } },
                onMove = { from, to -> work("Moving…") { repo.movePage(doc, from, to) } },
                onDeletePage = { i -> work("Deleting page…") { repo.deletePage(doc, i) } },
                onSign = { i -> screen = Screen.Sign(doc.id, i) },
                onOcr = { idx -> work("Reading text…") { repo.ocr(doc, idx); screen = Screen.Ocr(doc.id, idx) } },
                onSharePdf = { sharePdf(doc) },
                onSavePdf = { savePdf(doc) },
                onShareImages = { shareImages(doc) },
                onSaveImages = { saveImages(doc) },
                folders = docs.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted(),
                onSplit = { i -> work("Splitting page…") { repo.splitPage(doc, i) } },
                onAnnotate = { i -> screen = Screen.Annotate(doc.id, i) },
                onMoveFolder = { f -> work("Moving…") { repo.setFolder(doc, f) } },
                onSmallPdf = { work("Creating small PDF…") {
                    shareFiles(ctx, listOf(repo.buildPdf(doc, settings.copy(quality = "low"))), "application/pdf") } },
                onWord = { work("Reading text & making Word file…") {
                    shareFiles(ctx, listOf(repo.exportDocx(ensureOcr(doc))),
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document") } },
                onTxt = { work("Reading text…") { shareFiles(ctx, listOf(repo.exportTxt(ensureOcr(doc))), "text/plain") } },
                onPrint = { work("Preparing print…") { printPdf(ctx, repo.buildPdf(doc, settings), doc.name) } },
                onExtract = { idx -> work("Creating document…") { screen = Screen.Document(repo.extract(doc, idx).id) } },
                onCollage = { n -> work("Making collage…") { screen = Screen.Document(repo.collage(doc, n).id) } }
            )
        }

        is Screen.Ocr -> {
            val doc = docs.find { it.id == s.id }
            if (doc != null) OcrScreen(doc, s.pages, onBack = { screen = Screen.Document(doc.id) }, onSaveTxt = { t ->
                val f = File(File(ctx.cacheDir, "exports").apply { mkdirs() }, safeFileName(doc.name) + ".txt")
                f.writeText(t)
                saveFile(f, "text/plain")
            })
        }

        is Screen.Sign -> {
            val doc = docs.find { it.id == s.id }
            if (doc != null && s.page in doc.pages.indices) SignatureScreen(
                doc = doc, pageIndex = s.page, repo = repo,
                onBack = { screen = Screen.Document(doc.id) },
                onDone = { bmp, nx, ny, frac ->
                    work("Adding signature…") {
                        repo.applySignature(doc, s.page, bmp, nx, ny, frac)
                        screen = Screen.Document(doc.id)
                    }
                }
            )
        }

        is Screen.Annotate -> {
            val doc = docs.find { it.id == s.id }
            if (doc != null && s.page in doc.pages.indices) AnnotateScreen(
                doc = doc, pageIndex = s.page, repo = repo,
                onBack = { screen = Screen.Document(doc.id) },
                onSave = { st, tx ->
                    work("Saving…") { repo.annotate(doc, s.page, st, tx); screen = Screen.Document(doc.id) }
                }
            )
        }

        Screen.Settings -> SettingsScreen(
            settings = settings,
            onChange = { settings = it; it.save(ctx) },
            onBack = { screen = Screen.Home },
            onBackup = { work("Making backup…") { val f = repo.backup(); saveFile(f, "application/zip") } },
            onRestore = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
        )
    }

    // ---- overlays
    busy?.let { label ->
        Dialog(onDismissRequest = {}) {
            Card {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Spacer(Modifier.width(16.dp))
                    Text(label)
                }
            }
        }
    }

    qrResult?.let { text ->
        val clipboard = LocalClipboardManager.current
        val isLink = text.startsWith("http://") || text.startsWith("https://")
        AlertDialog(
            onDismissRequest = { qrResult = null },
            title = { Text("QR / Barcode") },
            text = { SelectionContainer { Text(text.ifEmpty { "(empty)" }) } },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isLink) TextButton(onClick = {
                        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text))) }
                        catch (e: ActivityNotFoundException) { toast("No app can open this link") }
                    }) { Text("Open") }
                    TextButton(onClick = { clipboard.setText(AnnotatedString(text)); toast("Copied") }) { Text("Copy") }
                    TextButton(onClick = { qrResult = null }) { Text("Close") }
                }
            }
        )
    }
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onOk(text); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ConfirmDialog(title: String, message: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = { onOk(); onDismiss() }) { Text(ok, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
