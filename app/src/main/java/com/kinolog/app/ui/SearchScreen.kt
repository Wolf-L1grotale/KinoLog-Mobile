package com.kinolog.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.compose.BackHandler
import coil.compose.AsyncImage
import com.kinolog.app.MainActivity
import com.kinolog.app.api.SearchManager
import com.kinolog.app.config.AppConfig
import com.kinolog.app.data.Database
import com.kinolog.app.images.CoverStore
import com.kinolog.app.model.SearchResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SearchScreen(
    config: AppConfig,
    db: Database,
    covers: CoverStore,
    activity: MainActivity,
    onAdded: (Long) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var type by remember { mutableStateOf("all") }
    var results by remember { mutableStateOf<List<SearchResult>>(emptyList()) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var addTarget by remember { mutableStateOf<SearchResult?>(null) }
    val manager = remember(config.omdbKey, config.kinopoiskToken, config.plexUrl, config.plexToken) { SearchManager(config) }

    // Back closes the "add to collection" dialog before leaving the screen.
    BackHandler(enabled = addTarget != null) { addTarget = null }

    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        TextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Название, ссылка (IMDB, Кинопоиск, Shikimori) или запрос для Plex") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Row(
            modifier = Modifier
                .padding(top = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip("Все", type == "all") { type = "all" }
            Chip("Фильмы", type == "movie") { type = "movie" }
            Chip("Сериалы", type == "tv") { type = "tv" }
            Chip("Аниме", type == "anime") { type = "anime" }
            Chip("Plex", type == "plex") { type = "plex" }
        }

        Button(
            onClick = {
                val q = query.trim()
                if (q.isBlank() || searching) return@Button
                searching = true
                errors = emptyList()
                results = emptyList()
                CoroutineScope(Dispatchers.IO).launch {
                    val resp = try {
                        manager.search(q, type)
                    } catch (e: Exception) {
                        SearchManager.SearchResponse(emptyList(), listOf("search: ${e.message ?: "ошибка"}"), null)
                    }
                    withContext(Dispatchers.Main) {
                        results = resp.results
                        errors = resp.errors
                        searching = false
                    }
                }
            },
            modifier = Modifier.padding(top = 8.dp),
            enabled = !searching
        ) {
            Text(if (searching) "Поиск..." else "Найти")
        }

        if (errors.isNotEmpty()) {
            Text(
                errors.joinToString("\n"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        LazyColumn(modifier = Modifier.padding(top = 12.dp)) {
            items(results) { r ->
                SearchResultRow(r) { addTarget = r }
            }
        }
    }

    if (addTarget != null) {
        AddDialog(addTarget!!, db, covers, onDismiss = { addTarget = null }) { id ->
            addTarget = null
            onAdded(id)
        }
    }
}

@Composable
private fun SearchResultRow(result: SearchResult, onAdd: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.padding(bottom = 8.dp)
    ) {
        Row(modifier = Modifier.padding(10.dp)) {
            AsyncImage(
                model = result.posterPath,
                contentDescription = result.title,
                modifier = Modifier
                    .width(60.dp)
                    .height(90.dp)
            )
            Column(modifier = Modifier.weight(1f).padding(start = 10.dp)) {
                Text(result.title, fontWeight = FontWeight.Bold)
                if (result.originalTitle.isNotEmpty() && result.originalTitle != result.title) {
                    Text(result.originalTitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text(
                    "${typeLabel(result.mediaType)} • ${result.releaseDate} • ★ ${result.voteAverage} • источник: ${result.source}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp
                )
                if (result.overview.isNotEmpty()) {
                    Text(result.overview, maxLines = 3, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Button(onClick = onAdd) { Text("Добавить") }
        }
    }
}

@Composable
private fun AddDialog(result: SearchResult, db: Database, covers: CoverStore, onDismiss: () -> Unit, onAdded: (Long) -> Unit) {
    var status by remember { mutableStateOf("watching") }
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("1") }
    var notes by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    KinoDialog(onDismiss = onDismiss) {
        Text("Добавить «${result.title}»", fontWeight = FontWeight.Bold)
        Row(
            modifier = Modifier
                .padding(top = 10.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip("Смотрю", status == "watching") { status = "watching" }
            Chip("В планах", status == "planned") { status = "planned" }
        }
        if (result.mediaType == "tv" || result.mediaType == "anime") {
            Row(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
        }
        TextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Заметка") },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        )
        Row(modifier = Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onDismiss, enabled = !saving) { Text("Отмена") }
            Button(onClick = {
                if (saving) return@Button
                saving = true
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val imgs = covers.downloadTitleImages(
                            result.tmdbId, result.posterPath, result.backdropPath
                        )
                        db.addTitle(
                            result.tmdbId, result.imdbId, result.title, result.originalTitle,
                            result.mediaType, result.posterPath, result.backdropPath,
                            imgs["poster"], imgs["backdrop"],
                            result.overview, result.releaseDate, result.voteAverage,
                            result.totalSeasons, result.totalEpisodes
                        )
                        db.updateTitle(
                            result.tmdbId,
                            mapOf<String, Any?>(
                                "current_status" to status,
                                "current_season" to (season.toIntOrNull() ?: 1),
                                "current_episode" to (episode.toIntOrNull() ?: 1),
                                "notes" to notes
                            )
                        )
                        withContext(Dispatchers.Main) { onAdded(result.tmdbId) }
                    } finally {
                        withContext(Dispatchers.Main) { saving = false }
                    }
                }
            }, enabled = !saving) { Text(if (saving) "Сохранение..." else "Добавить") }
        }
    }
}
