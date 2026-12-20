package com.kinolog.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.activity.OnBackPressedCallback
import com.kinolog.app.MainActivity
import com.kinolog.app.data.Database
import com.kinolog.app.images.CoverStore
import com.kinolog.app.sync.DropboxSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun DetailScreen(
    db: Database,
    sync: DropboxSync,
    covers: CoverStore,
    tmdbId: Long,
    activity: MainActivity,
    onBack: () -> Unit,
    syncMessage: (String) -> Unit
) {
    var title by remember { mutableStateOf(db.getTitle(tmdbId)) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Back while the delete dialog is open closes the dialog; otherwise go back to collection.
    LaunchedEffect(activity, showDeleteConfirm) {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (showDeleteConfirm) {
                    showDeleteConfirm = false
                    return
                }
                onBack()
            }
        }
        activity.onBackPressedDispatcher.addCallback(callback)
        try {
        } finally {
            callback.remove()
        }
    }

    if (title == null) {
        Box(modifier = Modifier.padding(24.dp)) { Text("Тайтл не найден") }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp)
            .verticalScroll(rememberScrollState())
    ) {
        val backdrop = covers.fileFor(title!!.localBackdropPath) ?: title!!.backdropPath
        if (backdrop != null && backdrop.toString().isNotEmpty()) {
            AsyncImage(
                model = backdrop,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
            )
        }

        Row(modifier = Modifier.padding(top = 12.dp)) {
            val poster = covers.fileFor(title!!.localPosterPath) ?: title!!.posterPath
            if (poster != null && poster.toString().isNotEmpty()) {
                AsyncImage(
                    model = poster,
                    contentDescription = title!!.title,
                    modifier = Modifier
                        .width(140.dp)
                        .height(210.dp)
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title!!.title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                if (!title!!.originalTitle.isNullOrEmpty() && title!!.originalTitle != title!!.title) {
                    Text(title!!.originalTitle ?: "", color = Color(0xFF888888), fontSize = 13.sp)
                }
                Text(
                    "${typeLabel(title!!.mediaType)} · ${title!!.releaseDate ?: ""} · ★ ${title!!.voteAverage ?: 0}",
                    color = Color(0xFF888888),
                    fontSize = 13.sp
                )
                Text(
                    statusLabel(title!!.currentStatus),
                    color = statusColor(title!!.currentStatus),
                    fontSize = 13.sp
                )
            }
        }

        if (!title!!.overview.isNullOrEmpty()) {
            Text(title!!.overview!!, modifier = Modifier.padding(top = 12.dp), fontSize = 14.sp)
        }

        // Status
        Text("Статус", modifier = Modifier.padding(top = 16.dp), fontWeight = FontWeight.Bold)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .padding(top = 6.dp)
                .horizontalScroll(rememberScrollState())
        ) {
            for (s in listOf("watching", "completed", "planned", "dropped")) {
                Chip(statusLabel(s), title!!.currentStatus == s) {
                    db.updateTitle(tmdbId, mapOf<String, Any?>("current_status" to s))
                    title = db.getTitle(tmdbId)
                }
            }
        }

        // Progress
        if (title!!.mediaType == "tv" || title!!.mediaType == "anime") {
            Text(
                "Прогресс (сезон ${title!!.currentSeason}, серия ${title!!.currentEpisode}" +
                    (if (title!!.totalSeasons > 0) " из ${title!!.totalSeasons} сезонов" else "") + ")",
                modifier = Modifier.padding(top = 16.dp),
                fontWeight = FontWeight.Bold
            )
            var season by remember { mutableStateOf(title!!.currentSeason.toString()) }
            var episode by remember { mutableStateOf(title!!.currentEpisode.toString()) }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .padding(top = 6.dp)
                    .horizontalScroll(rememberScrollState())
            ) {
                TextField(
                    value = season,
                    onValueChange = { season = it },
                    label = { Text("Сезон") },
                    modifier = Modifier.width(110.dp)
                )
                TextField(
                    value = episode,
                    onValueChange = { episode = it },
                    label = { Text("Серия") },
                    modifier = Modifier.width(110.dp)
                )
            }
            TextButton(
                onClick = {
                    db.updateTitle(
                        tmdbId,
                        mapOf<String, Any?>(
                            "current_season" to (season.toIntOrNull() ?: 1),
                            "current_episode" to (episode.toIntOrNull() ?: 1)
                        )
                    )
                    title = db.getTitle(tmdbId)
                }
            ) { Text("Сохранить прогресс") }
        }

        // Personal rating
        Text("Личная оценка", modifier = Modifier.padding(top = 16.dp), fontWeight = FontWeight.Bold)
        var rating by remember { mutableStateOf((title!!.personalRating ?: 0.0).toFloat()) }
        Slider(
            value = rating,
            onValueChange = { rating = it },
            valueRange = 0f..10f,
            steps = 10
        )
        Text(
            if (rating > 0f) "Ваша оценка: ${rating.toInt()}/10" else "Оценка не поставлена",
            color = Color(0xFF888888),
            fontSize = 12.sp
        )
        TextButton(
            onClick = {
                db.updateTitle(
                    tmdbId,
                    mapOf<String, Any?>("personal_rating" to (if (rating > 0f) rating.toDouble() else 0.0))
                )
                title = db.getTitle(tmdbId)
            }
        ) { Text("Сохранить оценку") }

        // Notes
        Text("Заметки", modifier = Modifier.padding(top = 16.dp), fontWeight = FontWeight.Bold)
        var notes by remember { mutableStateOf(title!!.notes ?: "") }
        TextField(
            value = notes,
            onValueChange = { notes = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp)
        )
        TextButton(
            onClick = {
                db.updateTitle(tmdbId, mapOf<String, Any?>("notes" to notes))
                title = db.getTitle(tmdbId)
            }
        ) { Text("Сохранить заметку") }

        // Actions
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 20.dp)
        ) {
            Button(
                onClick = {
                    CoroutineScope(Dispatchers.IO).launch {
                        val res = sync.forceSync()
                        syncMessage(res.message)
                    }
                }
            ) { Text("Синхронизировать") }

            Button(
                onClick = { showDeleteConfirm = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF44336))
            ) { Text("Удалить") }

            TextButton(onClick = onBack) { Text("Назад") }
        }
    }

    if (showDeleteConfirm) {
        KinoDialog(onDismiss = { showDeleteConfirm = false }) {
            Text("Удалить «${title!!.title}»?", fontWeight = FontWeight.Bold)
            Text("Тайтл будет удалён из коллекции (и при синхронизации с других устройств).")
            Row(modifier = Modifier.padding(top = 12.dp)) {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Отмена") }
                Button(onClick = {
                    covers.deleteTitleImages(tmdbId)
                    db.softDeleteTitle(tmdbId)
                    showDeleteConfirm = false
                    onBack()
                }) { Text("Удалить") }
            }
        }
    }
}
