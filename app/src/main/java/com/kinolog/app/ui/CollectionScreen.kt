package com.kinolog.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.kinolog.app.data.Database
import com.kinolog.app.images.CoverStore
import com.kinolog.app.model.Title
import java.io.File

@Composable
fun CollectionScreen(
    db: Database,
    covers: CoverStore,
    onOpen: (Long) -> Unit
) {
    var typeFilter by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("") }
    var titles by remember { mutableStateOf<List<Title>>(emptyList()) }

    LaunchedEffect(typeFilter, statusFilter) {
        var list = db.getAllTitles()
        if (typeFilter.isNotEmpty()) list = list.filter { it.mediaType == typeFilter }
        if (statusFilter.isNotEmpty()) list = list.filter { it.currentStatus == statusFilter }
        titles = list
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // Stats
        Row(
            modifier = Modifier
                .padding(12.dp)
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatCell("Всего", titles.size.toString())
            StatCell("Фильмы", titles.count { it.mediaType == "movie" }.toString())
            StatCell("Сериалы", titles.count { it.mediaType == "tv" }.toString())
            StatCell("Аниме", titles.count { it.mediaType == "anime" }.toString())
        }

        // Type filters
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip("Все", typeFilter == "") { typeFilter = "" }
            Chip("Фильмы", typeFilter == "movie") { typeFilter = "movie" }
            Chip("Сериалы", typeFilter == "tv") { typeFilter = "tv" }
            Chip("Аниме", typeFilter == "anime") { typeFilter = "anime" }
        }

        // Status filters
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Chip("Любой статус", statusFilter == "") { statusFilter = "" }
            Chip("Смотрю", statusFilter == "watching") { statusFilter = "watching" }
            Chip("Просмотрено", statusFilter == "completed") { statusFilter = "completed" }
            Chip("В планах", statusFilter == "planned") { statusFilter = "planned" }
            Chip("Брошено", statusFilter == "dropped") { statusFilter = "dropped" }
        }

        if (titles.isEmpty()) {
            Box(modifier = Modifier.padding(24.dp)) {
                Text(
                    "Коллекция пуста. Нажмите «Поиск», чтобы добавить фильмы, сериалы или аниме.",
                    color = Color(0xFF888888)
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 110.dp),
                modifier = Modifier.padding(12.dp),
                contentPadding = PaddingValues(8.dp)
            ) {
                items(titles) { title ->
                    TitleCard(title, covers, onOpen)
                }
            }
        }
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        shape = RoundedCornerShape(8.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clickable { onClick() }
        ) {
            Text(label)
        }
    }
}

@Composable
private fun StatCell(label: String, value: String) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp)) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(value, fontWeight = FontWeight.Bold)
            Text(label, fontSize = 12.sp, color = Color(0xFF888888))
        }
    }
}

@Composable
private fun TitleCard(title: Title, covers: CoverStore, onOpen: (Long) -> Unit) {
    val posterFile: File? = covers.fileFor(title.localPosterPath)
    val posterUrl = title.posterPath ?: ""

    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .padding(4.dp)
            .clickable { onOpen(title.tmdbId) }
    ) {
        Column {
            AsyncImage(
                model = posterFile ?: posterUrl,
                contentDescription = title.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
            )
            Column(modifier = Modifier.padding(8.dp)) {
                Text(title.title, fontWeight = FontWeight.Bold, maxLines = 2)
                Row {
                    if (!title.releaseDate.isNullOrEmpty()) {
                        Text(title.releaseDate, color = Color(0xFF888888), fontSize = 12.sp)
                    }
                    if (title.voteAverage != null && title.voteAverage > 0) {
                        Text(" ★ ${title.voteAverage}", color = Color(0xFFFFC107), fontSize = 12.sp)
                    }
                }
                Text(
                    statusLabel(title.currentStatus),
                    color = statusColor(title.currentStatus),
                    fontSize = 12.sp
                )
                if (title.mediaType == "tv" || title.mediaType == "anime") {
                    Text(
                        "Сезон ${title.currentSeason}, серия ${title.currentEpisode}",
                        color = Color(0xFF888888),
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}
