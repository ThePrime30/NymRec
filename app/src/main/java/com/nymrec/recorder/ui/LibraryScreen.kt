package com.nymrec.recorder.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nymrec.recorder.core.EditResult
import com.nymrec.recorder.core.Recording
import com.nymrec.recorder.core.Recordings
import com.nymrec.recorder.service.Phase
import com.nymrec.recorder.service.RecorderState
import com.nymrec.recorder.service.formatElapsed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun LibraryScreen(pad: PaddingValues) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<Recording>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val rec by RecorderState.status.collectAsState()
    var renaming by remember { mutableStateOf<Recording?>(null) }
    var deleting by remember { mutableStateOf<Recording?>(null) }
    var pendingAfterConsent by remember { mutableStateOf<(() -> Unit)?>(null) }

    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) pendingAfterConsent?.invoke()
        pendingAfterConsent = null; reload++
    }
    val readPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
    var hasRead by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, readPerm) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasRead = it; reload++ }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) reload++ }
        lifecycle.addObserver(o); onDispose { lifecycle.removeObserver(o) }
    }
    LaunchedEffect(reload, rec.lastSaved, rec.phase) {
        items = withContext(Dispatchers.IO) {
            if (rec.phase == Phase.IDLE) Recordings.recoverPending(ctx, null)
            Recordings.list(ctx)
        }
    }

    fun handle(r: EditResult, retry: () -> Unit) {
        when (r) {
            EditResult.Done -> reload++
            is EditResult.Failed -> Toast.makeText(ctx, r.message, Toast.LENGTH_SHORT).show()
            is EditResult.NeedsConsent -> { pendingAfterConsent = retry; consent.launch(IntentSenderRequest.Builder(r.sender).build()) }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Library", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    val list = items
                    Text(
                        if (list == null) "Loading…" else "${list.size} recording${if (list.size == 1) "" else "s"} · ${Formatter.formatShortFileSize(ctx, list.sumOf { it.sizeBytes })}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!hasRead) TextButton(onClick = { permLauncher.launch(readPerm) }) { Text("Show all") }
            }
        }
        val list = items
        if (list != null && list.isEmpty()) item {
            GlassCard {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.VideoLibrary, null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(12.dp))
                    Text("No recordings yet", style = MaterialTheme.typography.titleMedium)
                    Text("Saved to ${Recordings.RELATIVE}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (list != null) items(list, key = { it.id }) { r ->
            RecordingRow(
                r,
                onPlay = {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(r.uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }.onFailure { Toast.makeText(ctx, "No video player installed", Toast.LENGTH_SHORT).show() }
                },
                onShare = {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4")
                        .putExtra(Intent.EXTRA_STREAM, r.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share recording"))
                },
                onRename = { renaming = r },
                onDelete = { deleting = r },
            )
        }
    }

    renaming?.let { r ->
        var name by remember(r.id) { mutableStateOf(r.name.removeSuffix(".mp4")) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, suffix = { Text(".mp4") }) },
            confirmButton = {
                TextButton(onClick = {
                    val n = name; renaming = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { Recordings.rename(ctx, r, n) }
                        handle(res) { scope.launch { withContext(Dispatchers.IO) { Recordings.rename(ctx, r, n) }; reload++ } }
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete recording?") },
            text = { Text("“${r.name}” will be permanently deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        val res = withContext(Dispatchers.IO) { Recordings.delete(ctx, r) }
                        // On Android 11+ the system consent itself performs the delete.
                        handle(res) { if (Build.VERSION.SDK_INT < 30) scope.launch { withContext(Dispatchers.IO) { Recordings.delete(ctx, r) }; reload++ } }
                    }
                }) { Text("Delete", color = Color(0xFFFF5A5F)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

// Lint false positive: both producers assign `value = withContext(...)`.
@android.annotation.SuppressLint("ProduceStateDoesNotAssignValue")
@Composable
private fun RecordingRow(r: Recording, onPlay: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val thumb by produceState<Bitmap?>(null, r.id) { value = withContext(Dispatchers.IO) { Recordings.thumbnail(ctx, r) } }
    val fpsText by produceState<String?>(null, r.id) {
        value = withContext(Dispatchers.IO) {
            val m = Recordings.meta(ctx, r)
            when {
                m != null -> "${m.targetFps} fps · ${"%.1f".format(m.avgFps)} avg"
                else -> Recordings.measureFps(ctx, r)?.let { "${it.roundToInt()} fps avg" }
            }
        }
    }
    var menu by remember { mutableStateOf(false) }
    GlassCard(Modifier.clickable(onClick = onPlay)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(width = 96.dp, height = 96.dp).clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), MaterialTheme.colorScheme.tertiary.copy(alpha = 0.25f)))),
                contentAlignment = Alignment.Center,
            ) {
                thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                Box(Modifier.size(32.dp).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                if (r.durationMs > 0) Text(
                    formatElapsed(r.durationMs), color = Color.White, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp).clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                val res = if (r.width > 0) "${r.width}×${r.height}" else "—"
                Text("$res · ${Formatter.formatShortFileSize(ctx, r.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                fpsText?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                Text(DateUtils.getRelativeTimeSpanString(r.dateAddedSec * 1000).toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Play") }, { menu = false; onPlay() }, leadingIcon = { Icon(Icons.Rounded.PlayArrow, null) })
                    DropdownMenuItem({ Text("Share") }, { menu = false; onShare() }, leadingIcon = { Icon(Icons.Rounded.Share, null) })
                    DropdownMenuItem({ Text("Rename") }, { menu = false; onRename() }, leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) })
                    DropdownMenuItem({ Text("Delete") }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Rounded.Delete, null) })
                }
            }
        }
    }
}
