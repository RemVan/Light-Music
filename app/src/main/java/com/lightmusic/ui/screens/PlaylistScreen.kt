package com.lightmusic

import com.lightmusic.model.Song
import com.lightmusic.model.Playlist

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
// ЭКРАН ПЛЕЙЛИСТОВ
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistScreen(
    playlists: List<Playlist>,
    songs: List<Song>,
    openedPlaylistId: String?,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    accent: Color,
    onBack: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onAddSong: (String, Song) -> Unit,
    onRemoveSong: (String, Song) -> Unit,
    onPlaySong: (Song, List<Song>) -> Unit,
    onShuffle: () -> Unit,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    onRepeat: () -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showAddSongsDialog by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }

    val openedPlaylist = playlists.find { it.id == openedPlaylistId }
    val playlistSongs = openedPlaylist?.songUris?.mapNotNull { uri ->
        songs.find { it.uri.toString() == uri }
    } ?: emptyList()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(openedPlaylist?.name ?: "Мои плейлисты", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) { BackArrow(textColor) }
                },
                actions = {
                    if (openedPlaylist != null) {
                        TextButton(onClick = {
                            playlistName = openedPlaylist.name
                            showRenameDialog = true
                        }) {
                            Text("Изменить", color = textColor)
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp)
        ) {
            if (openedPlaylist == null) {
                item {
                    Button(
                        onClick = {
                            playlistName = ""
                            showCreateDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("+ Создать плейлист")
                    }
                    Spacer(Modifier.height(16.dp))
                }

                if (playlists.isEmpty()) {
                    item {
                        Text("У тебя пока нет плейлистов. Создай первый!", color = secondaryText)
                    }
                }

                items(playlists, key = { it.id }) { playlist ->
                    LibraryRow(
                        playlist.name,
                        "${playlist.songUris.size} песен",
                        textColor,
                        secondaryText,
                        surface
                    ) {
                        onOpenPlaylist(playlist.id)
                    }
                }
            } else {
                item {
                    Button(
                        onClick = { showAddSongsDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("+ Добавить песни")
                    }

                    Spacer(Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = { onDeletePlaylist(openedPlaylist.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Удалить плейлист")
                    }

                    Spacer(Modifier.height(12.dp))

                    if (playlistSongs.isNotEmpty()) {
                        Button(
                            onClick = {
                                onPlaySong(playlistSongs.first(), playlistSongs)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("▶ Воспроизвести плейлист")
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = {
                                onShuffle()
                                onPlaySong(playlistSongs.random(), playlistSongs)
                            }) {
                                PlayerIcon(
                                    "shuffle",
                                    if (shuffleEnabled) accent else secondaryText
                                )
                            }

                            IconButton(onClick = onRepeat) {
                                PlayerIcon(
                                    when (repeatMode) {
                                        Player.REPEAT_MODE_ONE -> "repeat_one"
                                        Player.REPEAT_MODE_ALL -> "repeat"
                                        else -> "repeat_off"
                                    },
                                    if (repeatMode == Player.REPEAT_MODE_OFF) {
                                        secondaryText
                                    } else accent
                                )
                            }
                        }

                        Spacer(Modifier.height(12.dp))
                    }
                }

                if (playlistSongs.isEmpty()) {
                    item {
                        Text(
                            "В этом плейлисте пока нет доступных песен.",
                            color = secondaryText
                        )
                    }
                }

                itemsIndexed(
                    playlistSongs,
                    key = { index, song -> "${song.uri}-$index" }
                ) { _, song ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            Modifier.weight(1f).clickable {
                                onPlaySong(song, playlistSongs)
                            }
                        ) {
                            Text(
                                song.title,
                                color = textColor,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(song.artist, color = secondaryText, fontSize = 12.sp)
                        }

                        TextButton(onClick = {
                            onRemoveSong(openedPlaylist.id, song)
                        }) {
                            Text("Убрать", color = textColor)
                        }
                    }
                    HorizontalDivider(color = surface)
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Новый плейлист") },
            text = {
                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    label = { Text("Название") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = playlistName.trim()
                    if (name.isNotEmpty()) {
                        onCreatePlaylist(name)
                        showCreateDialog = false
                    }
                }) { Text("Создать") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showRenameDialog && openedPlaylist != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Переименовать плейлист") },
            text = {
                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    label = { Text("Новое название") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = playlistName.trim()
                    if (name.isNotEmpty()) {
                        onRenamePlaylist(openedPlaylist.id, name)
                        showRenameDialog = false
                    }
                }) { Text("Сохранить") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    if (showAddSongsDialog && openedPlaylist != null) {
        AlertDialog(
            onDismissRequest = { showAddSongsDialog = false },
            title = { Text("Добавить песни") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(
                        songs.filter { it.uri.toString() !in openedPlaylist.songUris },
                        key = { it.uri.toString() }
                    ) { song ->
                        TextButton(
                            onClick = { onAddSong(openedPlaylist.id, song) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(
                                    song.title,
                                    color = textColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(song.artist, color = secondaryText, fontSize = 12.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddSongsDialog = false }) {
                    Text("Готово")
                }
            }
        )
    }
}
