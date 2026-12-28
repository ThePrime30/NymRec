package com.nymrec.recorder.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.service.Phase
import com.nymrec.recorder.service.RecorderState
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlin.math.cos
import kotlin.math.sin

private data class Tab(val title: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("Record", Icons.Rounded.FiberManualRecord),
    Tab("Library", Icons.Rounded.VideoLibrary),
    Tab("Settings", Icons.Rounded.Settings),
)

@Composable
fun AppRoot(prefs: Prefs, status: StatusModel) {
    val haze = remember { HazeState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val rec by RecorderState.status.collectAsState()

    CompositionLocalProvider(LocalHaze provides haze) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            AuroraBackground(Modifier.fillMaxSize().haze(haze), recording = rec.phase == Phase.RECORDING)
            Column(Modifier.fillMaxSize()) {
                TopBar(rec.phase == Phase.RECORDING)
                Box(Modifier.weight(1f)) {
                    AnimatedContent(
                        tab, label = "tabs",
                        transitionSpec = { (fadeIn(tween(260)) + scaleIn(tween(260), initialScale = 0.97f)) togetherWith fadeOut(tween(160)) },
                    ) { t ->
                        val pad = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp)
                        when (t) {
                            0 -> RecordScreen(prefs, status, pad)
                            1 -> LibraryScreen(pad)
                            else -> SettingsScreen(prefs, status, pad)
                        }
                    }
                }
            }
            BottomNav(tab, Modifier.align(Alignment.BottomCenter)) { tab = it }
        }
    }
}

@Composable
private fun TopBar(recording: Boolean) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFFF3D6E), Color(0xFF7C5CFF)))),
            contentAlignment = Alignment.Center,
        ) { Box(Modifier.size(12.dp).clip(CircleShape).background(Color.White)) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("NymRec", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("High-refresh screen recorder", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (recording) {
            val t = rememberInfiniteTransition(label = "live")
            val a by t.animateFloat(0.3f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFFF3D6E).copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFFFF3D6E).copy(alpha = a)))
                Spacer(Modifier.width(6.dp))
                Text("REC", style = MaterialTheme.typography.labelMedium, color = Color(0xFFFF3D6E), fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BottomNav(selected: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier.navigationBarsPadding().padding(horizontal = 40.dp, vertical = 14.dp).fillMaxWidth().height(64.dp)
            .glass(LocalHaze.current, RoundedCornerShape(32.dp), 1.3f).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tabs.forEachIndexed { i, t ->
            val sel = i == selected
            val bg by animateColorAsState(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent, tween(250), label = "nav")
            val fg by animateColorAsState(if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, tween(250), label = "navfg")
            Column(
                Modifier.weight(1f).fillMaxSize().clip(RoundedCornerShape(26.dp)).background(bg)
                    .clickable(remember { MutableInteractionSource() }, null) { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(t.icon, t.title, tint = fg, modifier = Modifier.size(22.dp))
                Text(t.title, style = MaterialTheme.typography.labelSmall, color = fg)
            }
        }
    }
}

/** Slowly drifting colour blobs; the glass cards blur them. Speeds up while recording. */
@Composable
private fun AuroraBackground(modifier: Modifier, recording: Boolean) {
    val cs = MaterialTheme.colorScheme
    val dark = LocalGlass.current.dark
    val t = rememberInfiniteTransition(label = "aurora")
    val phase by t.animateFloat(0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(if (recording) 9000 else 22000, easing = LinearEasing)), label = "p")
    val c1 = if (recording) Color(0xFFFF3D6E) else cs.primary
    val c2 = lerp(cs.tertiary, Color(0xFF7C5CFF), 0.4f)
    val c3 = lerp(cs.secondary, Color(0xFF00C2FF), 0.5f)
    val alpha = if (dark) 0.45f else 0.35f
    Canvas(modifier) {
        val w = size.width; val h = size.height
        fun blob(c: Color, cx: Float, cy: Float, r: Float) =
            drawCircle(Brush.radialGradient(listOf(c.copy(alpha = alpha), Color.Transparent), Offset(cx, cy), r), r, Offset(cx, cy))
        blob(c1, w * (0.25f + 0.15f * cos(phase)), h * (0.18f + 0.06f * sin(phase)), w * 0.75f)
        blob(c2, w * (0.85f + 0.1f * sin(phase * 2)), h * (0.45f + 0.08f * cos(phase)), w * 0.7f)
        blob(c3, w * (0.3f + 0.2f * sin(phase)), h * (0.85f + 0.05f * cos(phase * 2)), w * 0.8f)
    }
}
