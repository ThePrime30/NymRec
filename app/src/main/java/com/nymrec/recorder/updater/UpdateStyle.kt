package com.nymrec.recorder.updater

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.nymrec.recorder.ui.glassShape

/** Glass look matching NymRec's cards: glass radius, frosted container and a light rim. */
@Composable
fun defaultUpdateDialogStyle(): UpdateDialogStyle {
    val cs = MaterialTheme.colorScheme
    return UpdateDialogStyle(
        shape = glassShape(1.3f),
        container = cs.surfaceContainer.copy(alpha = 0.97f),
        border = Color.White.copy(alpha = 0.14f),
        accent = cs.primary,
        onAccent = cs.onPrimary,
    )
}
