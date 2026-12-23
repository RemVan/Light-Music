package com.lightmusic

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.ui.draw.clip
import com.lightmusic.model.Song

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.pm.PackageManager
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

// ============================================================
// ЭКРАН МУЗЫКИ
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicScreen(
    songs: List<Song>,
    selectedSong: Song?,
    isPlaying: Boolean,
    currentPosition: Long,
    duration: Long,
    background: Color,
    surface: Color,
    textColor: Color,
    secondaryText: Color,
    accent: Color,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    onSettings: () -> Unit,
    onPlaylists: () -> Unit,
    onInternet: () -> Unit,
    onPlay: (Song) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
    onSeek: (Long) -> Unit,
    onProgress: () -> Unit
) {
    var selectedFolder by remember { mutableStateOf<String?>(null) }
    var selectedArtist by remember { mutableStateOf<String?>(null) }
    var selectedAlbum by remember { mutableStateOf<String?>(null) }
    var specialCategory by remember { mutableStateOf<String?>(null) }

    val context = androidx.compose.ui.platform.LocalContext.current
    var favorites by remember { mutableStateOf(loadFavorites(context)) }
    var query by remember { mutableStateOf("") }
    var onlyFavorites by remember { mutableStateOf(false) }
    var playerOpen by remember { mutableStateOf(false) }
    fun toggleFavorite(song: Song) {
        val key = song.uri.toString()
        favorites = if (key in favorites) favorites - key else favorites + key
        saveFavorites(context, favorites)
    }

    if (playerOpen) {
        ModalBottomSheet(
            onDismissRequest = { playerOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = background
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 32.dp)
            ) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "СЕЙЧАС ИГРАЕТ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(10.dp))

                CoverArt(selectedSong, accent, surface, Modifier.fillMaxWidth().aspectRatio(1.15f))

                Spacer(Modifier.height(16.dp))
                Text(
                    selectedSong?.title ?: "Название песни",
                    color = textColor,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    selectedSong?.artist ?: "Исполнитель",
                    color = secondaryText,
                    fontSize = 14.sp,
                    maxLines = 1
                )

                Slider(
                    value = currentPosition.coerceIn(0L, duration.coerceAtLeast(1L)).toFloat(),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                    enabled = duration > 0,
                    colors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = surface
                    )
                )

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatTime(currentPosition), color = secondaryText, fontSize = 12.sp)
                    Text(formatTime(duration), color = secondaryText, fontSize = 12.sp)
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onShuffle) {
                        PlayerIcon("shuffle", if (shuffleEnabled) accent else secondaryText)
                    }
                    IconButton(onClick = onPrevious) {
                        PlayerIcon("previous", textColor)
                    }
                    IconButton(onClick = onToggle, modifier = Modifier.size(60.dp)) {
                        PlayerIcon(
                            if (isPlaying) "pause" else "play",
                            accent,
                            Modifier.size(34.dp)
                        )
                    }
                    IconButton(onClick = onNext) {
                        PlayerIcon("next", textColor)
                    }
                    IconButton(onClick = onRepeat) {
                        PlayerIcon(
                            when (repeatMode) {
                                Player.REPEAT_MODE_ONE -> "repeat_one"
                                Player.REPEAT_MODE_ALL -> "repeat"
                                else -> "repeat_off"
                            },
                            if (repeatMode == Player.REPEAT_MODE_OFF) secondaryText else accent
                        )
                    }
                }

                selectedSong?.let { song ->
                    Heart(song.uri.toString() in favorites, accent) { toggleFavorite(song) }
                }
                SleepTimer()
            }
        }
    }

    LaunchedEffect(isPlaying, selectedSong) {
        while (isPlaying) {
            onProgress()
            delay(500)
        }
        onProgress()
    }

    val normalSongs = songs.filter { !it.voice && !it.other }
    val voiceSongs = songs.filter { it.voice }
    val otherSongs = songs.filter { it.other }

    val visibleSongs = when {
        specialCategory == "voice" -> voiceSongs
        specialCategory == "other" -> otherSongs
        selectedAlbum != null -> normalSongs.filter {
            it.folder == selectedFolder &&
                it.artist == selectedArtist &&
                it.album == selectedAlbum
        }
        selectedArtist != null -> normalSongs.filter {
            it.folder == selectedFolder && it.artist == selectedArtist
        }
        selectedFolder != null -> normalSongs.filter {
            it.folder == selectedFolder
        }
        else -> emptyList()
    }

    val pageTitle = when {
        specialCategory == "voice" -> "Голосовые записи"
        specialCategory == "other" -> "Другие аудиофайлы"
        selectedAlbum != null -> selectedAlbum!!
        selectedArtist != null -> selectedArtist!!
        selectedFolder != null -> selectedFolder!!
        else -> "Моя музыка"
    }

    fun goBack() {
        when {
            specialCategory != null -> specialCategory = null
            selectedAlbum != null -> selectedAlbum = null
            selectedArtist != null -> selectedArtist = null
            selectedFolder != null -> selectedFolder = null
        }
    }

    Scaffold(
        containerColor = background,
        bottomBar = {
            selectedSong?.let { song ->
                Surface(color = surface, modifier = Modifier.clickable { playerOpen = true }) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CoverArt(song, accent, background, Modifier.size(48.dp))
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(song.title, color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.artist, color = secondaryText, fontSize = 12.sp, maxLines = 1)
                        }
                        IconButton(onClick = onToggle) {
                            PlayerIcon(if (isPlaying) "pause" else "play", accent)
                        }
                        IconButton(onClick = onNext) { PlayerIcon("next", textColor) }
                    }
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Text("Light Music", color = textColor, fontWeight = FontWeight.Bold)
                },
                actions = {
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(
                                androidx.compose.ui.res.painterResource(R.drawable.ic_menu_list),
                                contentDescription = "Меню",
                                tint = textColor
                            )
                        }
                        if (menuOpen) {
                            ModalBottomSheet(onDismissRequest = { menuOpen = false }) {
                                Text(
                                    "Light Music",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                                )
                                listOf(
                                    Triple("Поиск музыки", Icons.Default.Search, onInternet),
                                    Triple("Плейлисты", Icons.Default.LibraryMusic, onPlaylists),
                                    Triple("Настройки", Icons.Default.Settings, onSettings)
                                ).forEach { (label, icon, action) ->
                                    ListItem(
                                        headlineContent = { Text(label) },
                                        leadingContent = { Icon(icon, null, tint = accent) },
                                        trailingContent = { Icon(Icons.Default.ChevronRight, null) },
                                        modifier = Modifier
                                            .padding(horizontal = 16.dp, vertical = 4.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable { menuOpen = false; action() }
                                    )
                                }
                                Text(
                                    "Версия ${BuildConfig.VERSION_NAME}",
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)
        ) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Поиск по своей музыке") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FilterChip(
                    selected = onlyFavorites,
                    onClick = { onlyFavorites = !onlyFavorites },
                    label = { Text("♥ Избранное") }
                )
            }
            if (query.isNotBlank() || onlyFavorites) {
                val found = songs.filter {
                    (!onlyFavorites || it.uri.toString() in favorites) &&
                        (it.title.contains(query.trim(), true) || it.artist.contains(query.trim(), true))
                }
                if (found.isEmpty()) item { Text("Ничего не найдено", color = secondaryText) }
                items(found) { song ->
                    ListItem(
                        headlineContent = { Text(song.title, maxLines = 1) },
                        supportingContent = { Text(song.artist, maxLines = 1) },
                        trailingContent = {
                            Heart(song.uri.toString() in favorites, accent) { toggleFavorite(song) }
                        },
                        modifier = Modifier.clickable { onPlay(song) }
                    )
                }
            } else {
            item {
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = surface)
                Spacer(Modifier.height(14.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (
                        selectedFolder != null ||
                        selectedArtist != null ||
                        selectedAlbum != null ||
                        specialCategory != null
                    ) {
                        TextButton(onClick = { goBack() }) {
                            BackArrow(textColor)
                        }
                    }

                    Text(
                        pageTitle.uppercase(),
                        color = secondaryText,
                        fontSize = 11.sp,
                        letterSpacing = 2.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (songs.isEmpty()) {
                item {
                    Text(
                        "Музыка не найдена. Выбери папку с аудиофайлами в настройках.",
                        color = secondaryText,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                }
            } else if (
                selectedFolder == null &&
                selectedArtist == null &&
                selectedAlbum == null &&
                specialCategory == null
            ) {
                item {
                    LibraryGroup(
                        title = "Папки с музыкой",
                        subtitle = "${normalSongs.size} аудиозаписей",
                        color = textColor,
                        secondary = secondaryText,
                        surface = surface
                    ) {
                        val folders = normalSongs.map { it.folder }.distinct().sorted()
                        folders.forEach { folder ->
                            LibraryRow(
                                title = folder.substringAfterLast('/'),
                                subtitle = "${normalSongs.count { it.folder == folder }} песен",
                                textColor = textColor,
                                secondaryText = secondaryText,
                                surface = surface
                            ) {
                                selectedFolder = folder
                            }
                        }
                    }
                }

                if (voiceSongs.isNotEmpty()) {
                    item {
                        LibraryRow(
                            "🎙 Голосовые записи",
                            "${voiceSongs.size} файлов",
                            textColor,
                            secondaryText,
                            surface
                        ) {
                            specialCategory = "voice"
                        }
                    }
                }

                if (otherSongs.isNotEmpty()) {
                    item {
                        LibraryRow(
                            "Другие аудиофайлы",
                            "${otherSongs.size} файлов",
                            textColor,
                            secondaryText,
                            surface
                        ) {
                            specialCategory = "other"
                        }
                    }
                }
            } else if (selectedFolder != null && selectedArtist == null) {
                val artists = visibleSongs.map { it.artist }.distinct().sorted()
                if (artists.isEmpty()) {
                    item { Text("В этой папке нет песен.", color = secondaryText) }
                }
                items(artists) { artist ->
                    LibraryRow(
                        artist,
                        "${visibleSongs.count { it.artist == artist }} песен",
                        textColor,
                        secondaryText,
                        surface
                    ) {
                        selectedArtist = artist
                    }
                }
            } else if (selectedArtist != null && selectedAlbum == null) {
                val albums = visibleSongs.map { it.album }.distinct().sorted()
                items(albums) { album ->
                    LibraryRow(
                        album,
                        "${visibleSongs.count { it.album == album }} песен",
                        textColor,
                        secondaryText,
                        surface
                    ) {
                        selectedAlbum = album
                    }
                }
            } else {
                if (visibleSongs.isEmpty()) {
                    item { Text("Здесь пока нет аудиофайлов.", color = secondaryText) }
                }

                itemsIndexed(
                    visibleSongs,
                    key = { index, song -> "${song.uri}-$index" }
                ) { index, song ->
                    SongRow(
                        song = song,
                        number = index + 1,
                        selectedSong = selectedSong,
                        textColor = textColor,
                        secondaryText = secondaryText,
                        surface = surface,
                        onClick = { onPlay(song) }
                    )
                }
            }
            }
        }
    }
}
