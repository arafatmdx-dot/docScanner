package com.arafat.docscanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterBAndW
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocumentScreen(
    doc: Doc,
    repo: DocRepository,
    onBack: () -> Unit,
    onAddScan: () -> Unit,
    onAddPhotos: () -> Unit,
    onRename: (String) -> Unit,
    onDeleteDoc: () -> Unit,
    onFilter: (List<Int>, String) -> Unit,
    onRotate: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onSign: (Int) -> Unit,
    onOcr: (List<Int>) -> Unit,
    onSharePdf: () -> Unit,
    onSavePdf: () -> Unit,
    onShareImages: () -> Unit,
    onSaveImages: () -> Unit,
    folders: List<String>,
    onSplit: (Int) -> Unit,
    onAnnotate: (Int) -> Unit,
    onMoveFolder: (String) -> Unit,
    onSmallPdf: () -> Unit,
    onWord: () -> Unit,
    onTxt: () -> Unit,
    onPrint: () -> Unit,
    onExtract: (List<Int>) -> Unit,
    onCollage: (Int) -> Unit
) {
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(pageCount = { doc.pages.size })
    val strip = rememberLazyListState()
    val current = pager.currentPage.coerceIn(0, (doc.pages.size - 1).coerceAtLeast(0))

    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDeleteDoc by remember { mutableStateOf(false) }
    var confirmDeletePage by remember { mutableStateOf(false) }
    var filterDialog by remember { mutableStateOf(false) }
    var ocrDialog by remember { mutableStateOf(false) }
    var pendingPage by remember { mutableStateOf<Int?>(null) }  // page to jump to after a move
    var folderDialog by remember { mutableStateOf(false) }
    var extractDialog by remember { mutableStateOf(false) }
    var collageDialog by remember { mutableStateOf(false) }

    LaunchedEffect(current) { if (doc.pages.isNotEmpty()) strip.animateScrollToItem(current) }
    LaunchedEffect(doc.pages.size, pendingPage) {
        pendingPage?.let { if (it in doc.pages.indices) pager.scrollToPage(it); pendingPage = null }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = {
                    Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { renaming = true })
                },
                actions = {
                    IconButton(onClick = onSharePdf) { Icon(Icons.Filled.Share, "Share PDF") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { menu = false; renaming = true })
                            DropdownMenuItem(text = { Text("Move to folder") }, leadingIcon = { Icon(Icons.Filled.DriveFileMove, null) },
                                onClick = { menu = false; folderDialog = true })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Share small PDF (compressed)") }, leadingIcon = { Icon(Icons.Filled.Compress, null) },
                                onClick = { menu = false; onSmallPdf() })
                            DropdownMenuItem(text = { Text("Export to Word (.docx)") }, leadingIcon = { Icon(Icons.Filled.Article, null) },
                                onClick = { menu = false; onWord() })
                            DropdownMenuItem(text = { Text("Export text (.txt)") }, leadingIcon = { Icon(Icons.Filled.TextSnippet, null) },
                                onClick = { menu = false; onTxt() })
                            DropdownMenuItem(text = { Text("Print") }, leadingIcon = { Icon(Icons.Filled.Print, null) },
                                onClick = { menu = false; onPrint() })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Extract pages to new doc") }, leadingIcon = { Icon(Icons.Filled.ContentCut, null) },
                                onClick = { menu = false; extractDialog = true })
                            DropdownMenuItem(text = { Text("Collage (2 or 4 per page)") }, leadingIcon = { Icon(Icons.Filled.GridView, null) },
                                onClick = { menu = false; collageDialog = true })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Share as images (JPG)") }, leadingIcon = { Icon(Icons.Filled.Image, null) },
                                onClick = { menu = false; onShareImages() })
                            DropdownMenuItem(text = { Text("Save images to Gallery") }, leadingIcon = { Icon(Icons.Filled.PhotoLibrary, null) },
                                onClick = { menu = false; onSaveImages() })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Delete document") }, leadingIcon = { Icon(Icons.Filled.DeleteForever, null) },
                                onClick = { menu = false; confirmDeleteDoc = true })
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
                Column(Modifier.navigationBarsPadding()) {
                    // page tools
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Tool(Icons.Filled.AddAPhoto, "Add scan", onClick = onAddScan)
                        Tool(Icons.Filled.PhotoLibrary, "Add photo", onClick = onAddPhotos)
                        Tool(Icons.Filled.FilterBAndW, "Filter") { filterDialog = true }
                        Tool(Icons.Filled.RotateRight, "Rotate") { onRotate(current) }
                        Tool(Icons.Filled.Draw, "Sign") { onSign(current) }
                        Tool(Icons.Filled.Brush, "Annotate") { onAnnotate(current) }
                        Tool(Icons.Filled.MenuBook, "Split book") { onSplit(current) }
                        Tool(Icons.Filled.TextFields, "OCR text") { ocrDialog = true }
                        Tool(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Move left", enabled = current > 0) {
                            onMove(current, current - 1); pendingPage = current - 1
                        }
                        Tool(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Move right", enabled = current < doc.pages.lastIndex) {
                            onMove(current, current + 1); pendingPage = current + 1
                        }
                        Tool(Icons.Filled.Delete, "Delete page") { confirmDeletePage = true }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(onClick = onSavePdf, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Save PDF")
                        }
                        Button(onClick = onSharePdf, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Filled.Share, null); Spacer(Modifier.width(6.dp)); Text("Share PDF")
                        }
                    }
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().background(Color(0xFFE9EFED))) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { i ->
                    val p = doc.pages.getOrNull(i)
                    if (p != null) Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                        AsyncImage(
                            model = repo.fileOf(doc, p), contentDescription = "Page ${i + 1}",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.shadow(6.dp).background(Color.White)
                        )
                    }
                }
                val p = doc.pages.getOrNull(current)
                Surface(
                    Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    shape = RoundedCornerShape(50), color = Color.Black.copy(alpha = 0.55f)
                ) {
                    Text(
                        "${current + 1} / ${doc.pages.size}" + (p?.let { if (it.filter != "original") " • " + Filters.label(it.filter) else "" } ?: ""),
                        color = Color.White, style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
            LazyRow(
                state = strip,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(doc.pages, key = { _, p -> p.file }) { i, p ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(
                            model = repo.fileOf(doc, p), contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 48.dp, height = 64.dp).clip(RoundedCornerShape(4.dp))
                                .border(
                                    BorderStroke(if (i == current) 2.dp else 0.5.dp,
                                        if (i == current) MaterialTheme.colorScheme.primary else Color.Gray),
                                    RoundedCornerShape(4.dp)
                                )
                                .clickable { scope.launch { pager.animateScrollToPage(i) } }
                        )
                        Text("${i + 1}", style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (i == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }

    if (renaming) NameDialog("Rename", doc.name, onDismiss = { renaming = false }, onOk = onRename)
    if (confirmDeleteDoc) ConfirmDialog("Delete document?", "All ${doc.pages.size} page(s) will be removed.", "Delete",
        onDismiss = { confirmDeleteDoc = false }, onOk = onDeleteDoc)
    if (confirmDeletePage) {
        if (doc.pages.size <= 1) ConfirmDialog("Delete document?", "This is the only page, so the whole document will be deleted.",
            "Delete", onDismiss = { confirmDeletePage = false }, onOk = onDeleteDoc)
        else ConfirmDialog("Delete page ${current + 1}?", "This page will be removed from the document.", "Delete",
            onDismiss = { confirmDeletePage = false }) { onDeletePage(current) }
    }
    if (filterDialog) FilterDialog(
        currentFilter = doc.pages.getOrNull(current)?.filter ?: "original",
        onDismiss = { filterDialog = false }
    ) { f, all -> onFilter(if (all) doc.pages.indices.toList() else listOf(current), f) }

    if (folderDialog) FolderDialog(folders, onDismiss = { folderDialog = false }, onPick = onMoveFolder)
    if (extractDialog) PagePickDialog(doc.pages.size, current, onDismiss = { extractDialog = false }, onOk = onExtract)
    if (collageDialog) AlertDialog(
        onDismissRequest = { collageDialog = false },
        title = { Text("Collage") },
        text = { Text("Put several pages on each A4 page. A new document will be created.") },
        confirmButton = { TextButton(onClick = { collageDialog = false; onCollage(4) }) { Text("4 per page") } },
        dismissButton = { TextButton(onClick = { collageDialog = false; onCollage(2) }) { Text("2 per page") } }
    )

    if (ocrDialog) AlertDialog(
        onDismissRequest = { ocrDialog = false },
        title = { Text("Extract text (OCR)") },
        text = { Text("Read the text from this page or from every page? Works best for English/Latin letters.") },
        confirmButton = {
            TextButton(onClick = { ocrDialog = false; onOcr(doc.pages.indices.toList()) }) { Text("All pages") }
        },
        dismissButton = {
            TextButton(onClick = { ocrDialog = false; onOcr(listOf(current)) }) { Text("This page") }
        }
    )
}

@Composable
private fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (enabled) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f)
    Column(
        Modifier.width(72.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, label, tint = tint)
        Spacer(Modifier.height(2.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else Color.Gray)
    }
}

@Composable
private fun FilterDialog(currentFilter: String, onDismiss: () -> Unit, onApply: (String, Boolean) -> Unit) {
    var sel by remember { mutableStateOf(currentFilter) }
    var all by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter") },
        text = {
            Column {
                Filters.all.forEach { (id, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = sel == id, onClick = { sel = id }).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = sel == id, onClick = { sel = id })
                        Text(label)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(Modifier.fillMaxWidth().clickable { all = !all }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = all, onCheckedChange = { all = it })
                    Text("Apply to all pages")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(sel, all); onDismiss() }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PagePickDialog(count: Int, current: Int, onDismiss: () -> Unit, onOk: (List<Int>) -> Unit) {
    var sel by remember { mutableStateOf(setOf(current)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose pages") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { sel = (0 until count).toSet() }) { Text("All") }
                    TextButton(onClick = { sel = emptySet() }) { Text("None") }
                }
                for (i in 0 until count) {
                    Row(
                        Modifier.fillMaxWidth().clickable { sel = if (i in sel) sel - i else sel + i },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = i in sel, onCheckedChange = { sel = if (it) sel + i else sel - i })
                        Text("Page ${i + 1}")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onOk(sel.sorted()); onDismiss() }, enabled = sel.isNotEmpty()) { Text("Create document") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
