package com.nymrec.recorder.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

val blurSupported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/**
 * Liquid-glass surface: real backdrop blur (RenderEffect via Haze) on Android 12+,
 * translucent gradient frosting on older versions. Adds a specular rim highlight.
 */
@Composable
fun Modifier.glass(state: HazeState, shape: Shape, strength: Float = 1f): Modifier {
    val g = LocalGlass.current
    val cs = MaterialTheme.colorScheme
    val i = (g.intensity * strength).coerceIn(0f, 1f)
    val base = cs.surfaceContainer
    val tintAlpha = if (blurSupported) 0.30f + 0.35f * (1f - i) else 0.80f + 0.12f * (1f - i)
    val style = HazeStyle(
        backgroundColor = cs.surface,
        tint = HazeTint(base.copy(alpha = tintAlpha)),
        blurRadius = (8f + 32f * i).dp,
        noiseFactor = 0.08f * i,
        fallbackTint = HazeTint(base.copy(alpha = 0.90f)),
    )
    val rim = if (g.dark) Color.White.copy(alpha = 0.10f + 0.08f * i) else Color.White.copy(alpha = 0.55f + 0.2f * i)
    val rimLow = if (g.dark) Color.White.copy(alpha = 0.03f) else Color.Black.copy(alpha = 0.06f)
    val sheen = if (g.dark) Color.White.copy(alpha = 0.06f * (0.5f + i)) else Color.White.copy(alpha = 0.25f * (0.5f + i))
    return this
        .clip(shape)
        .hazeChild(state, style)
        .background(Brush.verticalGradient(listOf(sheen, Color.Transparent)), shape)
        .border(0.8.dp, Brush.verticalGradient(listOf(rim, rimLow)), shape)
}

@Composable
fun glassShape(scale: Float = 1f): RoundedCornerShape = RoundedCornerShape((LocalGlass.current.radius * scale).dp)

/** Bottom sheet drawn in-window so it can blur the page behind it. */
@Composable
fun GlassSheet(
    visible: Boolean,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f))
                    .clickable(remember { MutableInteractionSource() }, null) { onDismiss() }
            )
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(320)) { it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(240)) { it } + fadeOut(tween(200)),
        ) {
            val r = LocalGlass.current.radius
            val shape = RoundedCornerShape((r + 8).dp)
            Column(
                Modifier
                    .padding(horizontal = 10.dp)
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
                    .fillMaxWidth()
                    .heightIn(max = 640.dp)
                    .glass(hazeState, shape, 1.2f)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(top = 10.dp, bottom = 12.dp)
            ) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).width(36.dp).padding(bottom = 6.dp)
                        .size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                )
                content()
            }
        }
    }
}
