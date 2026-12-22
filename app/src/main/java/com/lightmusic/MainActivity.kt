package com.lightmusic

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.delay

data class Song(
    val title: String,
    val artist: String,
    val uri: android.net.Uri
)

class MainActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer

    private val songs = mutableStateListOf<Song>()

    private var selectedSong by mutableStateOf<Song?>(null)
    private var isPlaying by mutableStateOf(false)
    private var currentPosition by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) loadSongs()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        player = ExoPlayer.Builder(this).build()

        player.addListener(object : Player.Listener {

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                duration = player.duration.coerceAtLeast(0L)
                currentPosition = player.currentPosition.coerceAtLeast(0L)
            }
        })

        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(
                this, permission
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            loadSongs()
        } else {
            permissionLauncher.launch(permission)
        }

        setContent {
            LightMusicApp(
                songs = songs,
                selectedSong = selectedSong,
                isPlaying = isPlaying,
                currentPosition = currentPosition,
                duration = duration,
                onPlay = { playSong(it) },
                onToggle = { togglePlayback() },
                onNext = { changeSong(1) },
                onPrevious = { changeSong(-1) },
                onSeek = {
                    player.seekTo(it)
                    currentPosition = it
                },
                onProgress = {
                    currentPosition =
                        player.currentPosition.coerceAtLeast(0L)
                    duration = player.duration.coerceAtLeast(0L)
                }
            )
        }
    }

    private fun loadSongs() {
        songs.clear()

        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST
        )

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"

        contentResolver.query(
            collection,
            projection,
            selection,
            null,
            "${MediaStore.Audio.Media.TITLE} ASC"
        )?.use { cursor ->

            val idColumn = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media._ID
            )
            val titleColumn = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.TITLE
            )
            val artistColumn = cursor.getColumnIndexOrThrow(
                MediaStore.Audio.Media.ARTIST
            )

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                val title =
                    cursor.getString(titleColumn) ?: "Без названия"
                val artist =
                    cursor.getString(artistColumn) ?: "Неизвестный исполнитель"

                val uri = ContentUris.withAppendedId(collection, id)

                songs.add(Song(title, artist, uri))
            }
        }
    }

    private fun playSong(song: Song) {
        selectedSong = song
        currentPosition = 0L
        duration = 0L

        player.setMediaItem(MediaItem.fromUri(song.uri))
        player.prepare()
        player.play()
    }

    private fun togglePlayback() {
        if (selectedSong == null) {
            songs.firstOrNull()?.let { playSong(it) }
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    private fun changeSong(direction: Int) {
        if (songs.isEmpty()) return

        val currentIndex = songs.indexOf(selectedSong)

        val nextIndex = if (currentIndex < 0) {
            0
        } else {
            (currentIndex + direction + songs.size) % songs.size
        }

        playSong(songs[nextIndex])
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}

@Composable
fun LightMusicApp(
    songs: List<Song>,
    selectedSong: Song?,
    isPlaying: Boolean,
    currentPosition: Long,
    duration: Long,
    onPlay: (Song) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onProgress: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current

    val preferences = remember {
        context.getSharedPreferences(
            "light_music",
            Context.MODE_PRIVATE
        )
    }

    var darkTheme by remember {
        mutableStateOf(
            preferences.getBoolean("dark_theme", false)
        )
    }

    val background =
        if (darkTheme) Color(0xFF121212) else Color.White

    val surface =
        if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    val textColor =
        if (darkTheme) Color.White else Color(0xFF171717)

    val secondaryText =
        if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)

    val accent =
        if (darkTheme) Color.White else Color(0xFF222222)

    val colors = if (darkTheme) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.Black,
            secondary = accent,
            background = background,
            surface = surface,
            onSurface = textColor
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = accent,
            background = background,
            surface = surface,
            onSurface = textColor
        )
    }

    var settingsOpen by remember { mutableStateOf(false) }

    MaterialTheme(colorScheme = colors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = background
        ) {
            if (settingsOpen) {
                SettingsScreen(
                    darkTheme = darkTheme,
                    textColor = textColor,
                    secondaryText = secondaryText,
                    accent = accent,
                    onThemeChange = {
                        darkTheme = it
                        preferences.edit()
                            .putBoolean("dark_theme", it)
                            .apply()
                    },
                    onBack = { settingsOpen = false }
                )
            } else {
                MusicScreen(
                    songs = songs,
                    selectedSong = selectedSong,
                    isPlaying = isPlaying,
                    currentPosition = currentPosition,
                    duration = duration,
                    background = background,
                    surface = surface,
                    textColor = textColor,
                    secondaryText = secondaryText,
                    accent = accent,
                    onSettings = { settingsOpen = true },
                    onPlay = onPlay,
                    onToggle = onToggle,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onSeek = onSeek,
                    onProgress = onProgress
                )
            }
        }
    }
}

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
    onSettings: () -> Unit,
    onPlay: (Song) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onProgress: () -> Unit
) {

    LaunchedEffect(isPlaying, selectedSong) {
        while (isPlaying) {
            onProgress()
            delay(500)
        }
        onProgress()
    }

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        "Light Music",
                        color = textColor,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    TextButton(onClick = onSettings) {
                        Text("⚙", color = textColor, fontSize = 23.sp)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background
                )
            )
        }
    ) { padding ->

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
        ) {

            Spacer(Modifier.height(12.dp))

            Text(
                "СЕЙЧАС ИГРАЕТ",
                color = secondaryText,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .background(surface, RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("♫", color = accent, fontSize = 100.sp)
            }

            Spacer(Modifier.height(18.dp))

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
                fontSize = 14.sp
            )

            Spacer(Modifier.height(12.dp))

            Slider(
                value = currentPosition.coerceIn(
                    0L,
                    duration.coerceAtLeast(1L)
                ).toFloat(),
                onValueChange = {
                    onSeek(it.toLong())
                },
                valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                enabled = duration > 0,
                colors = SliderDefaults.colors(
                    thumbColor = accent,
                    activeTrackColor = accent,
                    inactiveTrackColor = surface
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    formatTime(currentPosition),
                    color = secondaryText,
                    fontSize = 12.sp
                )

                Text(
                    formatTime(duration),
                    color = secondaryText,
                    fontSize = 12.sp
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onPrevious) {
                    Text("⏮", color = textColor, fontSize = 25.sp)
                }

                Spacer(Modifier.width(24.dp))

                TextButton(onClick = onToggle) {
                    Text(
                        if (isPlaying) "Ⅱ" else "▶",
                        color = accent,
                        fontSize = 34.sp
                    )
                }

                Spacer(Modifier.width(24.dp))

                TextButton(onClick = onNext) {
                    Text("⏭", color = textColor, fontSize = 25.sp)
                }
            }

            Spacer(Modifier.height(12.dp))

            HorizontalDivider(color = surface)

            Spacer(Modifier.height(12.dp))

            Text(
                "МОЯ МУЗЫКА",
                color = secondaryText,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )

            Spacer(Modifier.height(8.dp))

            if (songs.isEmpty()) {
                Text(
                    "Музыка пока не найдена",
                    color = secondaryText,
                    modifier = Modifier.padding(vertical = 20.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    itemsIndexed(songs) { index, song ->
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPlay(song) }
                                    .padding(vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${index + 1}",
                                    color = secondaryText,
                                    modifier = Modifier.width(32.dp)
                                )

                                Column(Modifier.weight(1f)) {
                                    Text(
                                        song.title,
                                        color = textColor,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Text(
                                        song.artist,
                                        color = secondaryText,
                                        fontSize = 12.sp,
                                        maxLines = 1
                                    )
                                }

                                if (song == selectedSong) {
                                    Text(
                                        "♫",
                                        color = accent,
                                        fontSize = 20.sp
                                    )
                                }
                            }

                            HorizontalDivider(color = surface)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    darkTheme: Boolean,
    textColor: Color,
    secondaryText: Color,
    accent: Color,
    onThemeChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    val background =
        if (darkTheme) Color(0xFF121212) else Color.White

    val surface =
        if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = {
                    Text("Настройки", color = textColor)
                },
                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text("←", color = textColor, fontSize = 25.sp)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background
                )
            )
        }
    ) { padding ->

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp)
        ) {
            Text(
                "ВНЕШНИЙ ВИД",
                color = secondaryText,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface, RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Тёмная тема",
                        color = textColor,
                        fontWeight = FontWeight.Medium
                    )

                    Text(
                        if (darkTheme) "Включена" else "Выключена",
                        color = secondaryText,
                        fontSize = 12.sp
                    )
                }

                Switch(
                    checked = darkTheme,
                    onCheckedChange = onThemeChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFF555555),
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF777777)
                    )
                )
            }

            Spacer(Modifier.height(24.dp))

            Text(
                "ЦВЕТ",
                color = secondaryText,
                fontSize = 11.sp,
                letterSpacing = 2.sp
            )

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(surface, RoundedCornerShape(14.dp))
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .background(accent, RoundedCornerShape(50))
                )

                Spacer(Modifier.width(12.dp))

                Text(
                    "Монохромный",
                    color = textColor,
                    fontWeight = FontWeight.Medium
                )
            }

            Spacer(Modifier.height(12.dp))

            Text(
                "Минимализм в каждой детали.",
                color = secondaryText,
                fontSize = 13.sp
            )
        }
    }
}

fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60

    return "%d:%02d".format(minutes, seconds)
}
