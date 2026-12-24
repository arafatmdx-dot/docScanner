package com.arafat.docscanner

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    docs: List<Doc>,
    repo: DocRepository,
    onOpen: (Doc) -> Unit,
    onScan: () -> Unit,
    onIdCard: () -> Unit,
    onImportPhotos: () -> Unit,
    onImportPdf: () -> Unit,
    onQr: () -> Unit,
    onSettings: () -> Unit,
    onRename: (Doc, String) -> Unit,
    onDelete: (List<Doc>) -> Unit,
    onMerge: (List<Doc>) -> Unit,
    onMove: (List<Doc>, String) -> Unit,
    onSharePdf: (Doc) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("new") }
    var folder by remember { mutableStateOf<String?>(null) }   // null = all
    var selected by remember { mutableStateOf(setOf<String>()) }
    var renaming by remember { mutableStateOf<Doc?>(null) }
    var deleting by remember { mutableStateOf<List<Doc>?>(null) }
    var moving by remember { mutableStateOf<List<Doc>?>(null) }

    val folders = docs.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted()
    val shown = docs
        .filter { folder == null || it.folder == folder }
        .filter { query.isBlank() || it.searchText.contains(query.trim(), ignoreCase = true) }
        .let { l ->
            when (sort) {
                "old" -> l.sortedBy { it.modified }
                "name" -> l.sortedBy { it.name.lowercase() }
                else -> l.sortedByDescending { it.modified }
            }
        }
    val selectedDocs = docs.filter { it.id in selected }
    val selecting = selected.isNotEmpty()

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { selected = emptySet() }) { Icon(Icons.Filled.Close, "Cancel") } },
                    title = { Text("${selected.size} selected") },
                    actions = {
                        IconButton(onClick = { if (selectedDocs.size >= 2) { onMerge(selectedDocs); selected = emptySet() } },
                            enabled = selectedDocs.size >= 2) { Icon(Icons.Filled.CallMerge, "Merge") }
                        IconButton(onClick = { moving = selectedDocs }) { Icon(Icons.Filled.DriveFileMove, "Move to folder") }
                        IconButton(onClick = { deleting = selectedDocs }) { Icon(Icons.Filled.Delete, "Delete") }
                    }
                )
            } else {
                TopAppBar(
                    title = { Text("docScanner", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) },
                    actions = {
                        IconButton(onClick = onQr) { Icon(Icons.Filled.QrCodeScanner, "QR scanner") }
                        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
                    }
                )
            }
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BottomAction(Icons.Filled.PhotoLibrary, "Photos", onImportPhotos)
                    FloatingActionButton(
                        onClick = onScan,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                        shape = RoundedCornerShape(50)
                    ) {
                        Row(Modifier.padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.CameraAlt, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Scan", fontWeight = FontWeight.Bold)
                        }
                    }
                    BottomAction(Icons.Filled.Badge, "ID Card", onIdCard)
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                placeholder = { Text("Search name or text inside") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Clear, "Clear") }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp)
            )
            // quick tools
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QuickTool(Icons.Filled.Badge, "ID Card", onIdCard)
                QuickTool(Icons.Filled.PictureAsPdf, "Import PDF", onImportPdf)
                QuickTool(Icons.Filled.PhotoLibrary, "Import Photos", onImportPhotos)
                QuickTool(Icons.Filled.QrCodeScanner, "QR Code", onQr)
            }
            // folders + sort
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = folder == null, onClick = { folder = null }, label = { Text("All") })
                folders.forEach { f ->
                    FilterChip(selected = folder == f, onClick = { folder = f }, label = { Text(f) },
                        leadingIcon = { Icon(Icons.Filled.Folder, null, Modifier.size(16.dp)) })
                }
                Spacer(Modifier.width(8.dp))
                FilterChip(selected = sort == "new", onClick = { sort = "new" }, label = { Text("Newest") })
                FilterChip(selected = sort == "old", onClick = { sort = "old" }, label = { Text("Oldest") })
                FilterChip(selected = sort == "name", onClick = { sort = "name" }, label = { Text("A–Z") })
            }

            if (shown.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Filled.Description, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        Spacer(Modifier.height(12.dp))
                        Text(if (docs.isEmpty()) "No documents yet" else "Nothing here", style = MaterialTheme.typography.titleMedium)
                        if (docs.isEmpty()) {
                            Text("Tap Scan to scan your first page", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = onScan) { Text("Scan now") }
                        }
                    }
                }
            } else {
                Text(
                    "${shown.size} document(s) • long-press to select, merge or move",
                    Modifier.padding(start = 20.dp, top = 6.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(shown, key = { it.id }) { d ->
                        val isSel = d.id in selected
                        DocRow(
                            d, repo, isSel, selecting,
                            onClick = {
                                if (selecting) selected = if (isSel) selected - d.id else selected + d.id
                                else onOpen(d)
                            },
                            onLongClick = { selected = selected + d.id },
                            onRename = { renaming = d },
                            onMove = { moving = listOf(d) },
                            onDelete = { deleting = listOf(d) },
                            onShare = { onSharePdf(d) }
                        )
                    }
                }
            }
        }
    }

    renaming?.let { d -> NameDialog("Rename", d.name, onDismiss = { renaming = null }) { onRename(d, it) } }
    deleting?.let { l ->
        ConfirmDialog(
            "Delete ${if (l.size == 1) "document" else "${l.size} documents"}?",
            if (l.size == 1) "\"${l[0].name}\" and all its pages will be removed." else "All pages of these documents will be removed.",
            "Delete", onDismiss = { deleting = null }
        ) { onDelete(l); selected = emptySet() }
    }
    moving?.let { l ->
        FolderDialog(folders, onDismiss = { moving = null }) { f -> onMove(l, f); selected = emptySet() }
    }
}

@Composable
fun FolderDialog(folders: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder") },
        text = {
            Column {
                folders.forEach { f ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPick(f); onDismiss() }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp)); Text(f)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(""); onDismiss() }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Close, null); Spacer(Modifier.width(10.dp)); Text("No folder")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("New folder name") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) { onPick(name.trim()); onDismiss() } }, enabled = name.isNotBlank()) {
                Text("Create & move")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun QuickTool(icon: ImageVector, label: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun BottomAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

private val dateFmt = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocRow(
    d: Doc, repo: DocRepository, isSelected: Boolean, selecting: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit,
    onRename: () -> Unit, onMove: () -> Unit, onDelete: () -> Unit, onShare: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .then(if (isSelected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(12.dp)) else Modifier),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.White),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val first = d.pages.firstOrNull()
            Box(
                Modifier.size(width = 60.dp, height = 80.dp).clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (first != null) AsyncImage(
                    model = repo.fileOf(d, first), contentDescription = null,
                    contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()
                )
                if (isSelected) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(2.dp).background(Color.White, RoundedCornerShape(50)))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${d.pages.size} page(s)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    if (d.folder.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Filled.Folder, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                        Text(" " + d.folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(dateFmt.format(Date(d.modified)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!selecting) {
                IconButton(onClick = onShare) { Icon(Icons.Filled.Share, "Share PDF") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                            onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text("Move to folder") }, leadingIcon = { Icon(Icons.Filled.DriveFileMove, null) },
                            onClick = { menu = false; onMove() })
                        DropdownMenuItem(text = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                            onClick = { menu = false; onDelete() })
                    }
                }
            }
        }
    }
}
