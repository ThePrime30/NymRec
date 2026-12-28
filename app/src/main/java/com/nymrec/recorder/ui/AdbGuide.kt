package com.nymrec.recorder.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nymrec.recorder.backend.DaemonHelper
import kotlinx.coroutines.launch

@Composable
fun AdbGuideDialog(status: StatusModel, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cmd = DaemonHelper.adbCommand(ctx)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Start the capture server over ADB") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Step("1", "Enable Developer options (tap Build number 7×), then USB debugging.")
                Step("2", "From a computer with platform-tools, connect the phone and accept the RSA prompt, then run:")
                CodeBlock(cmd)
                Text("Generic form (works after app updates):", style = MaterialTheme.typography.bodySmall)
                CodeBlock(DaemonHelper.ADB_GENERIC)
                Text("Wireless debugging (Android 11+, no cable)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Step("a", "Developer options › Wireless debugging › On, then “Pair device with pairing code”.")
                Step("b", "On the computer: adb pair IP:PAIR_PORT and type the 6-digit code.")
                Step("c", "Then: adb connect IP:PORT (the port shown on the Wireless debugging screen), and run the command above.")
                Text("The server keeps running after you unplug, until reboot. It accepts commands only from NymRec. " +
                    "Tip: Shizuku (started once via wireless debugging) does the same without a computer.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { scope.launch { status.probeDaemon() } }) {
                        Text(if (status.daemonUid != null) "Connected ✓" else "Check connection")
                    }
                    TextButton(onClick = { runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) } }) {
                        Text("Developer options")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun Step(n: String, text: String) {
    Row {
        Text("$n.", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun CodeBlock(code: String) {
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionContainer(Modifier.weight(1f)) {
            Text(code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = {
            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("command", code))
            Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
        }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
    }
    Spacer(Modifier.height(2.dp))
}
