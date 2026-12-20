package com.kinolog.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val KinoLogColors = darkColorScheme(
    primary = Color(0xFF4CAF50),
    secondary = Color(0xFF2196F3),
    background = Color(0xFF1A1A1A),
    surface = Color(0xFF2D2D2D),
    onBackground = Color(0xFFFFFFFF),
    onSurface = Color(0xFFFFFFFF)
)

@Composable
fun KinoLogTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = KinoLogColors, content = content)
}

@Composable
fun KinoDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                content()
            }
        }
    )
}

fun statusLabel(status: String): String = when (status) {
    "watching" -> "Смотрю"
    "completed" -> "Просмотрено"
    "planned" -> "В планах"
    "dropped" -> "Брошено"
    else -> status
}

fun statusColor(status: String): Color = when (status) {
    "watching" -> Color(0xFF4CAF50)
    "completed" -> Color(0xFF2196F3)
    "planned" -> Color(0xFFFF9800)
    "dropped" -> Color(0xFFF44336)
    else -> Color(0xFF888888)
}

fun typeLabel(type: String): String = when (type) {
    "movie" -> "Фильм"
    "tv" -> "Сериал"
    "anime" -> "Аниме"
    else -> type
}


