package com.arafat.docscanner

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ================================================================ OCR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrScreen(doc: Doc, pages: List<Int>, onBack: () -> Unit, onSaveTxt: (String) -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val initial = remember(doc, pages) {
        pages.filter { it in doc.pages.indices }.joinToString("\n\n") { i ->
            val t = doc.pages[i].ocr.trim()
            (if (pages.size > 1) "— Page ${i + 1} —\n" else "") + t.ifEmpty { "(no text found)" }
        }
    }
    var text by remember(initial) { mutableStateOf(initial) }
    var original by remember(initial) { mutableStateOf<String?>(null) }
    var translateDialog by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text(if (original != null) "Translated text" else "Extracted text") },
                actions = {
                    if (original != null) TextButton(onClick = { text = original ?: text; original = null }) { Text("Original") }
                }
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                SmallAction(Icons.Filled.ContentCopy, "Copy") {
                    clipboard.setText(AnnotatedString(text))
                    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
                }
                SmallAction(Icons.Filled.Translate, "Translate") { translateDialog = true }
                SmallAction(Icons.Filled.Save, "Save .txt") { onSaveTxt(text) }
                SmallAction(Icons.Filled.Share, "Share") { shareText(ctx, text) }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.padding(12.dp).fillMaxSize(),
                label = { Text("You can edit, select and copy") }
            )
            if (working) Card(Modifier.align(Alignment.Center)) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(24.dp).height(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Translating… (first time downloads the language)")
                }
            }
        }
    }

    if (translateDialog) TranslateDialog(onDismiss = { translateDialog = false }) { from, to ->
        translateDialog = false
        working = true
        scope.launch {
            try {
                val src = original ?: text
                val out = translateText(src, from, to)
                if (original == null) original = src
                text = out
            } catch (e: Exception) {
                Toast.makeText(ctx, "Translate failed: ${e.message}", Toast.LENGTH_LONG).show()
            } finally { working = false }
        }
    }
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun TranslateDialog(onDismiss: () -> Unit, onGo: (String, String) -> Unit) {
    var from by remember { mutableStateOf(Langs.all[0].first) }
    var to by remember { mutableStateOf(Langs.all[1].first) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Translate") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("From", fontWeight = FontWeight.Bold)
                LangPicker(from) { from = it }
                Spacer(Modifier.height(10.dp))
                Text("To", fontWeight = FontWeight.Bold)
                LangPicker(to) { to = it }
                Spacer(Modifier.height(6.dp))
                Text("Works offline after the language is downloaded once.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onGo(from, to) }, enabled = from != to) { Text("Translate") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun LangPicker(value: String, onPick: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Langs.all.forEach { (code, label) ->
            FilterChip(selected = value == code, onClick = { onPick(code) }, label = { Text(label) })
        }
    }
}

// ================================================================ Signature

@Composable
fun SignatureScreen(
    doc: Doc,
    pageIndex: Int,
    repo: DocRepository,
    onBack: () -> Unit,
    onDone: (Bitmap, Float, Float, Float) -> Unit
) {
    var sig by remember { mutableStateOf<Bitmap?>(null) }
    val current = sig
    if (current == null) {
        DrawSignature(repo, onBack) { sig = it }
    } else {
        PlaceSignature(doc, pageIndex, repo, current, onBack = { sig = null }, onDone = onDone)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DrawSignature(repo: DocRepository, onBack: () -> Unit, onNext: (Bitmap) -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var live by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var ink by remember { mutableStateOf(Color(0xFF111111)) }
    val saved = remember { repo.savedSignature() }
    val strokePx = with(LocalDensity.current) { 4.dp.toPx() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Draw signature") }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize()) {
            Text("Sign inside the white box with your finger", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Canvas(
                Modifier.fillMaxWidth().height(240.dp)
                    .background(Color.White, RoundedCornerShape(12.dp))
                    .border(1.dp, Color.LightGray, RoundedCornerShape(12.dp))
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { live = listOf(it) },
                            onDrag = { change, _ -> live = live + change.position },
                            onDragEnd = { if (live.size > 1) strokes.add(live); live = emptyList() },
                            onDragCancel = { live = emptyList() }
                        )
                    }
            ) {
                (strokes + listOf(live)).forEach { pts ->
                    if (pts.size > 1) {
                        val path = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            for (k in 1 until pts.size) lineTo(pts[k].x, pts[k].y)
                        }
                        drawPath(path, ink, style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ink:")
                FilterChip(selected = ink == Color(0xFF111111), onClick = { ink = Color(0xFF111111) }, label = { Text("Black") })
                FilterChip(selected = ink == Color(0xFF1A3FB0), onClick = { ink = Color(0xFF1A3FB0) }, label = { Text("Blue") })
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { strokes.clear() }) { Text("Clear") }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    strokesToBitmap(strokes, strokePx * 1.6f, ink.toArgb())?.let { b -> repo.saveSignature(b); onNext(b) }
                },
                enabled = strokes.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Next: place on page") }
            if (saved != null) {
                Spacer(Modifier.height(16.dp))
                Text("Or use your last signature:", fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Card(
                    onClick = { onNext(saved) },
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    modifier = Modifier.fillMaxWidth().height(110.dp)
                ) {
                    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                        androidx.compose.foundation.Image(saved.asImageBitmap(), null, contentScale = ContentScale.Fit)
                    }
                }
            }
        }
    }
}

/** Crops the drawn strokes into a transparent PNG-style bitmap. */
private fun strokesToBitmap(strokes: List<List<Offset>>, strokePx: Float, color: Int): Bitmap? {
    val all = strokes.flatten()
    if (all.isEmpty()) return null
    val pad = strokePx * 2
    val left = all.minOf { it.x } - pad
    val top = all.minOf { it.y } - pad
    val w = (all.maxOf { it.x } + pad - left).roundToInt().coerceAtLeast(1)
    val h = (all.maxOf { it.y } + pad - top).roundToInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    strokes.forEach { pts ->
        if (pts.size > 1) {
            val p = android.graphics.Path()
            p.moveTo(pts[0].x - left, pts[0].y - top)
            for (k in 1 until pts.size) p.lineTo(pts[k].x - left, pts[k].y - top)
            c.drawPath(p, paint)
        }
    }
    return bmp
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlaceSignature(
    doc: Doc,
    pageIndex: Int,
    repo: DocRepository,
    sig: Bitmap,
    onBack: () -> Unit,
    onDone: (Bitmap, Float, Float, Float) -> Unit
) {
    val page = doc.pages[pageIndex]
    val file = repo.fileOf(doc, page)
    val dims = remember(file) { imageSize(file) }
    val sigImage = remember(sig) { sig.asImageBitmap() }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var spot by remember { mutableStateOf<Offset?>(null) }
    var frac by remember { mutableFloatStateOf(0.35f) }

    fun imageRect(): Rect {
        if (box.width == 0 || dims.first <= 0) return Rect.Zero
        val s = min(box.width.toFloat() / dims.first, box.height.toFloat() / dims.second)
        val w = dims.first * s; val h = dims.second * s
        val l = (box.width - w) / 2; val t = (box.height - h) / 2
        return Rect(l, t, l + w, t + h)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Place signature") }
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Size", style = MaterialTheme.typography.labelMedium)
                Slider(value = frac, onValueChange = { frac = it }, valueRange = 0.1f..0.7f)
                Button(
                    onClick = {
                        val r = imageRect(); val s = spot
                        if (s != null && r.width > 0f) {
                            val nx = ((s.x - r.left) / r.width).coerceIn(0f, 1f)
                            val ny = ((s.y - r.top) / r.height).coerceIn(0f, 1f)
                            onDone(sig, nx, ny, frac)
                        }
                    },
                    enabled = spot != null,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Add signature to page ${pageIndex + 1}") }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                if (spot == null) "Tap on the page where the signature should go" else "Drag to adjust, then tap Add",
                Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                color = MaterialTheme.colorScheme.primary
            )
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(12.dp)
                    .onSizeChanged { box = it }
                    .pointerInput(Unit) { detectTapGestures { spot = it } }
                    .pointerInput(Unit) {
                        detectDragGestures { change, drag ->
                            spot = (spot ?: change.position) + drag
                        }
                    }
            ) {
                AsyncImage(model = file, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val r = imageRect()
                    val s = spot
                    if (s != null && r.width > 0f) {
                        val w = r.width * frac
                        val h = w * sig.height / max(1, sig.width)
                        drawImage(
                            sigImage,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(sig.width, sig.height),
                            dstOffset = IntOffset((s.x - w / 2).roundToInt(), (s.y - h / 2).roundToInt()),
                            dstSize = IntSize(w.roundToInt().coerceAtLeast(1), h.roundToInt().coerceAtLeast(1))
                        )
                        drawRect(
                            Color(0xFF0F8F7E),
                            topLeft = Offset(s.x - w / 2, s.y - h / 2),
                            size = androidx.compose.ui.geometry.Size(w, h),
                            style = Stroke(width = 2f)
                        )
                    }
                }
            }
        }
    }
}

// ================================================================ Settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    onChange: (AppSettings) -> Unit,
    onBack: () -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit
) {
    val ctx = LocalContext.current
    var lockSet by remember { mutableStateOf(AppLock.isSet(ctx)) }
    var pinDialog by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Settings") }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp)) {
            Section("PDF page size")
            Choice("A4 (with small margin)", settings.a4) { onChange(settings.copy(a4 = true)) }
            Choice("Same as scan (no margin)", !settings.a4) { onChange(settings.copy(a4 = false)) }

            Spacer(Modifier.height(16.dp))
            Section("PDF quality")
            Choice("Low — smallest file, good for WhatsApp", settings.quality == "low") { onChange(settings.copy(quality = "low")) }
            Choice("Medium — recommended", settings.quality == "medium") { onChange(settings.copy(quality = "medium")) }
            Choice("High — best for printing", settings.quality == "high") { onChange(settings.copy(quality = "high")) }

            Spacer(Modifier.height(16.dp))
            Section("Watermark on PDF")
            OutlinedTextField(
                value = settings.watermark,
                onValueChange = { onChange(settings.copy(watermark = it.take(40))) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Leave empty for no watermark") },
                supportingText = { Text("English letters and numbers only") }
            )

            Spacer(Modifier.height(16.dp))
            Section("Security")
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("App lock (PIN)")
                    Text(if (lockSet) "On — PIN asked when the app opens" else "Off",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.Switch(checked = lockSet, onCheckedChange = {
                    if (it) pinDialog = true else { AppLock.clear(ctx); lockSet = false }
                })
            }

            Spacer(Modifier.height(16.dp))
            Section("Backup")
            Text("Save all documents into one .zip file (Downloads/docScanner), or bring them back from a backup.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onBackup, modifier = Modifier.weight(1f)) { Text("Backup now") }
                OutlinedButton(onClick = onRestore, modifier = Modifier.weight(1f)) { Text("Restore") }
            }

            Spacer(Modifier.height(28.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text("docScanner 2.0", fontWeight = FontWeight.Bold)
                    Text("Scan • ID Card • Book • Filters • PDF • Word • OCR • Translate • Sign • Annotate • QR")
                    Spacer(Modifier.height(6.dp))
                    Text("Created by Arafat", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    if (pinDialog) PinSetDialog(onDismiss = { pinDialog = false }) { AppLock.set(ctx, it); lockSet = true }
}

@Composable
fun PinSetDialog(onDismiss: () -> Unit, onSet: (String) -> Unit) {
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Set PIN") },
        text = {
            Column {
                OutlinedTextField(a, { if (it.length <= 8 && it.all(Char::isDigit)) a = it }, label = { Text("New PIN (4–8 digits)") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(b, { if (it.length <= 8 && it.all(Char::isDigit)) b = it }, label = { Text("Repeat PIN") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
                Spacer(Modifier.height(6.dp))
                Text("If you forget the PIN, the app must be cleared (all documents lost) — keep a backup.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { onSet(a); onDismiss() }, enabled = a.length >= 4 && a == b) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Text(label)
    }
}
