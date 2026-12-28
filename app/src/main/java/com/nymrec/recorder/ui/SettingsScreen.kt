package com.nymrec.recorder.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nymrec.recorder.BuildConfig
import com.nymrec.recorder.core.CaptureMode
import com.nymrec.recorder.core.FileNamer
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.core.Recordings
import com.nymrec.recorder.core.ThemeMode

@Composable
fun SettingsScreen(prefs: Prefs, status: StatusModel, pad: PaddingValues) {
    val ctx = LocalContext.current
    LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
        }
        item {
            GlassCard {
                SectionHeader(Icons.Rounded.Security, "Default capture mode", "Used by the record button, tile and shortcut")
                ChipGroup(CaptureMode.entries.toList(), { it == prefs.mode }, { it.title }) { prefs.mode = it }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.daemonUid != null) OutlinedButton(onClick = { status.stopDaemon() }) { Text("Stop root/ADB server") }
                    OutlinedButton(onClick = { status.refresh() }) { Text("Re-check") }
                }
            }
        }
        item {
            GlassCard {
                SectionHeader(Icons.Rounded.TextFields, "File name format")
                var custom by remember { mutableStateOf(prefs.fileNameFormat) }
                FileNamer.PRESETS.forEach { p ->
                    val sel = prefs.fileNameFormat == p
                    Row(
                        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                            .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { prefs.fileNameFormat = p; custom = p }.padding(10.dp),
                    ) {
                        Column {
                            Text(preview(p), style = MaterialTheme.typography.bodyMedium)
                            Text(p, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = custom, onValueChange = { custom = it; if (it.isNotBlank()) prefs.fileNameFormat = it },
                    label = { Text("Custom template") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("Preview: ${preview(custom)}.mp4") },
                )
                Text("Tokens: " + FileNamer.TOKENS.joinToString(" "), style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            GlassCard {
                SectionHeader(Icons.Rounded.Folder, "Storage")
                Text(Recordings.storageDescription(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Recordings are written straight into the gallery's Movies/${Recordings.FOLDER} folder through MediaStore and appear in any gallery app. " +
                        "Unfinished files from a crash are recovered automatically on Android 11+.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        item {
            GlassCard {
                SectionHeader(Icons.Rounded.Palette, "Appearance")
                Label("Theme")
                ChipGroup(ThemeMode.entries.toList(), { it == prefs.themeMode }, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { prefs.themeMode = it }
                Spacer(Modifier.height(4.dp))
                if (Build.VERSION.SDK_INT >= 31) SwitchRow("Dynamic color", "Use your wallpaper colors (Material You)", prefs.dynamicColor) { prefs.dynamicColor = it }
                SwitchRow("AMOLED black", "Pure black backgrounds in dark theme", prefs.amoled) { prefs.amoled = it }
                if (!(prefs.dynamicColor && Build.VERSION.SDK_INT >= 31)) {
                    Label("Accent")
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PresetAccents.forEach { c ->
                            Box(
                                Modifier.size(34.dp).clip(CircleShape).background(Color(c))
                                    .border(if (prefs.accentColor == c) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                    .clickable { prefs.accentColor = c },
                            )
                        }
                    }
                }
                Label("Glass intensity")
                Slider(prefs.glassIntensity, { prefs.glassIntensity = it })
            }
        }
        item {
            GlassCard {
                SectionHeader(Icons.Rounded.Info, "Permissions & about")
                SwitchRow("Display over other apps", "Needed for the floating bubble and countdown", status.overlayGranted) {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) }
                }
                OutlinedButton(onClick = {
                    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))) }
                }) { Text("App permissions") }
                Spacer(Modifier.height(10.dp))
                val checkingUpdates by com.nymrec.recorder.updater.AppUpdater.checking.collectAsState()
                var autoUpdates by remember { mutableStateOf(com.nymrec.recorder.updater.AppUpdater.isAutoCheckEnabled(ctx)) }
                SwitchRow("Auto-check for updates", "Once a day when NymRec starts, only when online", autoUpdates) {
                    autoUpdates = it; com.nymrec.recorder.updater.AppUpdater.setAutoCheckEnabled(ctx, it)
                }
                OutlinedButton(onClick = { com.nymrec.recorder.updater.AppUpdater.checkNow(ctx) }, enabled = !checkingUpdates) {
                    Text(if (checkingUpdates) "Checking for updates…" else "Check for updates")
                }
                Spacer(Modifier.height(10.dp))
                Text("NymRec ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", style = MaterialTheme.typography.bodySmall)
                Text("Add the “Record screen” tile from Quick Settings edit mode for one-tap recording.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { CommunityCard() }
    }
}

private fun preview(t: String) = FileNamer.format(t, "1080p", 120, "Shizuku", "HEVC")
