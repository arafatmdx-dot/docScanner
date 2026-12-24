package com.arafat.docscanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlin.math.min

// ================================================================ Annotate (pen, highlighter, text)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnnotateScreen(
    doc: Doc,
    pageIndex: Int,
    repo: DocRepository,
    onBack: () -> Unit,
    onSave: (List<Stroke>, List<TextMark>) -> Unit
) {
    val file = repo.fileOf(doc, doc.pages[pageIndex])
    val dims = remember(file) { imageSize(file) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val strokes = remember { mutableStateListOf<Stroke>() }
    val texts = remember { mutableStateListOf<TextMark>() }
    val history = remember { mutableStateListOf<Char>() }   // 's' or 't' for undo order
    var live by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var tool by remember { mutableStateOf("pen") }          // pen | marker | text
    var color by remember { mutableStateOf(Color(0xFFD32F2F)) }
    var size by remember { mutableFloatStateOf(0.5f) }      // 0..1 slider
    var textAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    val palette = listOf(Color(0xFF111111), Color(0xFFD32F2F), Color(0xFF1A3FB0), Color(0xFF2E7D32), Color(0xFFFFD600))

    fun rect(): Rect {
        if (box.width == 0 || dims.first <= 0) return Rect.Zero
        val s = min(box.width.toFloat() / dims.first, box.height.toFloat() / dims.second)
        val w = dims.first * s; val h = dims.second * s
        val l = (box.width - w) / 2; val t = (box.height - h) / 2
        return Rect(l, t, l + w, t + h)
    }
    fun norm(o: Offset): Pair<Float, Float> {
        val r = rect()
        return ((o.x - r.left) / r.width).coerceIn(0f, 1f) to ((o.y - r.top) / r.height).coerceIn(0f, 1f)
    }
    fun strokeWidth() = if (tool == "marker") 0.015f + size * 0.04f else 0.002f + size * 0.012f
    fun textSize() = 0.02f + size * 0.06f

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Annotate page ${pageIndex + 1}") },
                actions = {
                    IconButton(onClick = {
                        when (history.removeLastOrNull()) {
                            's' -> strokes.removeLastOrNull()
                            't' -> texts.removeLastOrNull()
                            else -> {}
                        }
                    }, enabled = history.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                }
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = tool == "pen", onClick = { tool = "pen" }, label = { Text("Pen") })
                    FilterChip(selected = tool == "marker", onClick = { tool = "marker"; if (color == Color(0xFF111111)) color = Color(0xFFFFD600) },
                        label = { Text("Highlighter") })
                    FilterChip(selected = tool == "text", onClick = { tool = "text" }, label = { Text("Text") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    palette.forEach { c ->
                        Box(
                            Modifier.padding(4.dp).size(30.dp).background(c, CircleShape)
                                .border(if (c == color) 3.dp else 1.dp, if (c == color) MaterialTheme.colorScheme.primary else Color.LightGray, CircleShape)
                                .clickable { color = c }
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Slider(value = size, onValueChange = { size = it }, modifier = Modifier.weight(1f))
                }
                Button(
                    onClick = { onSave(strokes.toList(), texts.toList()) },
                    enabled = strokes.isNotEmpty() || texts.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Save to page") }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                when (tool) { "text" -> "Tap on the page to add text"; "marker" -> "Drag to highlight"; else -> "Draw with your finger" },
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primary
            )
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(10.dp)
                    .onSizeChanged { box = it }
                    .pointerInput(tool) {
                        if (tool == "text") detectTapGestures { textAt = norm(it) }
                        else detectDragGestures(
                            onDragStart = { live = listOf(norm(it)) },
                            onDrag = { ch, _ -> live = live + norm(ch.position) },
                            onDragEnd = {
                                if (live.isNotEmpty()) {
                                    strokes.add(Stroke(live, color.toArgb(), strokeWidth(), if (tool == "marker") 110 else 255))
                                    history.add('s')
                                }
                                live = emptyList()
                            },
                            onDragCancel = { live = emptyList() }
                        )
                    }
            ) {
                AsyncImage(model = file, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    val r = rect()
                    if (r.width > 0f) drawIntoCanvas { cv ->
                        val nc = cv.nativeCanvas
                        nc.save()
                        nc.translate(r.left, r.top)
                        val all = if (live.isEmpty()) strokes.toList()
                        else strokes.toList() + Stroke(live, color.toArgb(), strokeWidth(), if (tool == "marker") 110 else 255)
                        drawAnnotations(nc, r.width, r.height, all, texts.toList())
                        nc.restore()
                    }
                }
            }
        }
    }

    textAt?.let { pos ->
        var value by remember(pos) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text("Add text") },
            text = { OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Text (Bangla OK)") }) },
            confirmButton = {
                TextButton(onClick = {
                    if (value.isNotBlank()) { texts.add(TextMark(pos.first, pos.second, value, color.toArgb(), textSize())); history.add('t') }
                    textAt = null
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { textAt = null }) { Text("Cancel") } }
        )
    }
}

// ================================================================ Lock screen

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val ctx = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).systemBarsPadding().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Filled.Lock, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("docScanner", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary)
        Text("Enter your PIN")
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = {
                if (it.length <= 8 && it.all(Char::isDigit)) {
                    pin = it; error = false
                    if (it.length >= 4 && AppLock.check(ctx, it)) onUnlock()
                }
            },
            singleLine = true,
            isError = error,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            label = { Text("PIN") }
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = { if (AppLock.check(ctx, pin)) onUnlock() else error = true }) { Text("Unlock") }
        if (error) Text("Wrong PIN", color = MaterialTheme.colorScheme.error)
    }
}
