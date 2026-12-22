package com.lightmusic

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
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
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Song(
    val title: String,
    val artist: String,
    val uri: Uri
)

data class UpdateInfo(
    val available: Boolean,
    val version: String,
    val releaseUrl: String
)

class MainActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer

    private val songs = mutableStateListOf<Song>()

    private var selectedSong by mutableStateOf<Song?>(null)
    private var isPlaying by mutableStateOf(false)
    private var currentPosition by mutableLongStateOf(0L)
    private var duration by mutableLongStateOf(0L)

    private var folderLabel by mutableStateOf("Вся музыка")
    private var selectedFolder by mutableStateOf<Uri?>(null)

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) loadSongsFromMediaStore()
        }

    private val folderPickerLauncher =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )

                    selectedFolder = uri

                    getSharedPreferences(
                        "light_music",
                        MODE_PRIVATE
                    ).edit()
                        .putString("music_folder_uri", uri.toString())
                        .apply()

                    folderLabel = uri.lastPathSegment
                        ?.substringAfterLast(':')
                        ?.ifBlank { "Выбранная папка" }
                        ?: "Выбранная папка"

                    loadSongsFromFolder(uri)

                } catch (_: Exception) {
                    folderLabel = "Не удалось открыть папку"
                }
            }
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
                currentPosition =
                    player.currentPosition.coerceAtLeast(0L)
            }
        })

        val savedFolder = getSharedPreferences(
            "light_music",
            MODE_PRIVATE
        ).getString("music_folder_uri", null)

        if (savedFolder != null) {
            try {
                selectedFolder = Uri.parse(savedFolder)
                folderLabel = selectedFolder?.lastPathSegment
                    ?.substringAfterLast(':')
                    ?.ifBlank { "Выбранная папка" }
                    ?: "Выбранная папка"

                loadSongsFromFolder(selectedFolder!!)

            } catch (_: Exception) {
                selectedFolder = null
                requestAudioPermission()
            }
        } else {
            requestAudioPermission()
        }

        setContent {
            LightMusicApp(
                songs = songs,
                selectedSong = selectedSong,
                isPlaying = isPlaying,
                currentPosition = currentPosition,
                duration = duration,
                folderLabel = folderLabel,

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
                    duration =
                        player.duration.coerceAtLeast(0L)
                },

                onChooseFolder = {
                    folderPickerLauncher.launch(null)
                },

                onResetFolder = {
                    resetMusicFolder()
                }
            )
        }
    }

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (
            ContextCompat.checkSelfPermission(
                this,
                permission
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            loadSongsFromMediaStore()
        } else {
            permissionLauncher.launch(permission)
        }
    }

    private fun loadSongsFromMediaStore() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val found = mutableListOf<Song>()

                val collection =
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

                val projection = arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST
                )

                val selection =
                    "${MediaStore.Audio.Media.IS_MUSIC} != 0"

                contentResolver.query(
                    collection,
                    projection,
                    selection,
                    null,
                    "${MediaStore.Audio.Media.TITLE} ASC"
                )?.use { cursor ->

                    val idCol = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media._ID
                    )

                    val titleCol = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.TITLE
                    )

                    val artistCol = cursor.getColumnIndexOrThrow(
                        MediaStore.Audio.Media.ARTIST
                    )

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)

                        val title =
                            cursor.getString(titleCol)
                                ?: "Без названия"

                        val artist =
                            cursor.getString(artistCol)
                                ?.takeIf {
                                    it.isNotBlank() &&
                                    it != "<unknown>"
                                }
                                ?: "Неизвестный исполнитель"

                        found.add(
                            Song(
                                title,
                                artist,
                                ContentUris.withAppendedId(
                                    collection,
                                    id
                                )
                            )
                        )
                    }
                }

                found
            }

            songs.clear()
            songs.addAll(result)
            folderLabel = "Вся музыка"
        }
    }

    private fun loadSongsFromFolder(treeUri: Uri) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val found = mutableListOf<Song>()

                try {
                    val rootId =
                        DocumentsContract.getTreeDocumentId(treeUri)

                    scanFolder(treeUri, rootId, found)

                } catch (_: Exception) {
                    // Папка недоступна или разрешение отозвано.
                }

                found.sortedBy { it.title.lowercase() }
            }

            songs.clear()
            songs.addAll(result)

            if (
                selectedSong != null &&
                songs.none { it.uri == selectedSong?.uri }
            ) {
                player.stop()
                selectedSong = null
                isPlaying = false
                currentPosition = 0L
                duration = 0L
            }
        }
    }

    private fun scanFolder(
        treeUri: Uri,
        documentId: String,
        result: MutableList<Song>
    ) {
        val childrenUri =
            DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                documentId
            )

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        contentResolver.query(
            childrenUri,
            projection,
            null,
            null,
            null
        )?.use { cursor ->

            val idCol = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID
            )

            val nameCol = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )

            val mimeCol = cursor.getColumnIndexOrThrow(
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )

            while (cursor.moveToNext()) {
                val id = cursor.getString(idCol)
                val name =
                    cursor.getString(nameCol) ?: "Без названия"

                val mime = cursor.getString(mimeCol) ?: ""

                if (
                    mime == DocumentsContract.Document.MIME_TYPE_DIR
                ) {
                    scanFolder(treeUri, id, result)

                } else if (
                    mime.startsWith("audio/") ||
                    name.substringAfterLast('.', "")
                        .lowercase() in setOf(
                        "mp3", "m4a", "aac", "flac",
                        "ogg", "wav", "opus", "3gp"
                    )
                ) {
                    val fileUri =
                        DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            id
                        )

                    result.add(
                        Song(
                            name.substringBeforeLast('.', name),
                            "Локальный файл",
                            fileUri
                        )
                    )
                }
            }
        }
    }

    private fun resetMusicFolder() {
        getSharedPreferences(
            "light_music",
            MODE_PRIVATE
        ).edit()
            .remove("music_folder_uri")
            .apply()

        selectedFolder = null
        folderLabel = "Вся музыка"

        requestAudioPermission()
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
    folderLabel: String,
    onPlay: (Song) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onProgress: () -> Unit,
    onChooseFolder: () -> Unit,
    onResetFolder: () -> Unit
) {
    val context =
        androidx.compose.ui.platform.LocalContext.current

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

    var settingsOpen by remember {
        mutableStateOf(false)
    }

    var updateStatus by remember {
        mutableStateOf("Проверка ещё не выполнялась")
    }

    var updateUrl by remember {
        mutableStateOf("")
    }

    var updateAvailable by remember {
        mutableStateOf(false)
    }

    var checkingUpdate by remember {
        mutableStateOf(false)
    }

    val scope = rememberCoroutineScope()

    val background =
        if (darkTheme) Color(0xFF121212)
        else Color.White

    val surface =
        if (darkTheme) Color(0xFF202020)
        else Color(0xFFF4F4F4)

    val textColor =
        if (darkTheme) Color.White
        else Color(0xFF171717)

    val secondaryText =
        if (darkTheme) Color(0xFFAAAAAA)
        else Color(0xFF777777)

    val accent =
        if (darkTheme) Color.White
        else Color(0xFF222222)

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

    fun checkUpdates() {
        if (checkingUpdate) return

        scope.launch {
            checkingUpdate = true
            updateStatus = "Проверяем обновления..."

            try {
                val result = fetchLatestUpdate(context)

                updateAvailable = result.available
                updateUrl = result.releaseUrl

                updateStatus = if (result.available) {
                    "Доступна новая версия: ${result.version}"
                } else {
                    "У вас последняя версия"
                }

            } catch (_: Exception) {
                updateAvailable = false
                updateStatus =
                    "Не удалось проверить. Проверь интернет."
            }

            checkingUpdate = false
        }
    }

    LaunchedEffect(Unit) {
        checkUpdates()
    }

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
                    folderLabel = folderLabel,
                    updateStatus = updateStatus,
                    checkingUpdate = checkingUpdate,
                    updateAvailable = updateAvailable,

                    onThemeChange = {
                        darkTheme = it

                        preferences.edit()
                            .putBoolean("dark_theme", it)
                            .apply()
                    },

                    onChooseFolder = onChooseFolder,
                    onResetFolder = onResetFolder,

                    onCheckUpdates = {
                        checkUpdates()
                    },

                    onOpenUpdate = {
                        if (updateUrl.isNotBlank()) {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(updateUrl)
                                )
                            )
                        }
                    },

                    onBack = {
                        settingsOpen = false
                    }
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

                    onSettings = {
                        settingsOpen = true
                    },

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
                        Text("Настройки", color = textColor)
                    }
                },

                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background
                )
            )
        }
    ) { padding ->

        // Весь экран находится внутри одного LazyColumn.
        // Поэтому заголовок «МОЯ МУЗЫКА» прокручивается вместе со списком.

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),

            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                bottom = 24.dp
            )
        ) {
            item {
                Spacer(Modifier.height(8.dp))

                Text(
                    "СЕЙЧАС ИГРАЕТ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(10.dp))

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.15f)
                        .background(
                            surface,
                            RoundedCornerShape(18.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "♫",
                        color = accent,
                        fontSize = 88.sp
                    )
                }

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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(8.dp))

                Slider(
                    value = currentPosition.coerceIn(
                        0L,
                        duration.coerceAtLeast(1L)
                    ).toFloat(),

                    onValueChange = {
                        onSeek(it.toLong())
                    },

                    valueRange =
                        0f..duration.coerceAtLeast(1L).toFloat(),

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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onPrevious) {
                        Text("Пред.", color = textColor)
                    }

                    Spacer(Modifier.width(20.dp))

                    TextButton(onClick = onToggle) {
                        Text(
                            if (isPlaying) "Ⅱ" else "▶",
                            color = accent,
                            fontSize = 32.sp
                        )
                    }

                    Spacer(Modifier.width(20.dp))

                    TextButton(onClick = onNext) {
                        Text("След.", color = textColor)
                    }
                }

                Spacer(Modifier.height(8.dp))

                HorizontalDivider(color = surface)

                Spacer(Modifier.height(14.dp))

                Text(
                    "МОЯ МУЗЫКА",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(4.dp))
            }

            if (songs.isEmpty()) {
                item {
                    Text(
                        "Музыка не найдена. Выбери папку с аудиофайлами в настройках.",
                        color = secondaryText,
                        modifier = Modifier.padding(vertical = 18.dp)
                    )
                }

            } else {
                itemsIndexed(
                    songs,
                    key = { index, song ->
                        "${song.uri}-$index"
                    }
                ) { index, song ->

                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onPlay(song)
                                }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    darkTheme: Boolean,
    textColor: Color,
    secondaryText: Color,
    accent: Color,
    folderLabel: String,
    updateStatus: String,
    checkingUpdate: Boolean,
    updateAvailable: Boolean,
    onThemeChange: (Boolean) -> Unit,
    onChooseFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdate: () -> Unit,
    onBack: () -> Unit
) {
    val background =
        if (darkTheme) Color(0xFF121212)
        else Color.White

    val surface =
        if (darkTheme) Color(0xFF202020)
        else Color(0xFFF4F4F4)

    Scaffold(
        containerColor = background,

        topBar = {
            TopAppBar(
                title = {
                    Text("Настройки", color = textColor)
                },

                navigationIcon = {
                    TextButton(onClick = onBack) {
                        Text(
                            "← Назад",
                            color = textColor,
                            fontSize = 16.sp
                        )
                    }
                },

                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background
                )
            )
        }
    ) { padding ->

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),

            contentPadding = PaddingValues(20.dp)
        ) {
            item {
                Text(
                    "ВНЕШНИЙ ВИД",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            surface,
                            RoundedCornerShape(14.dp)
                        )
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
                        onCheckedChange = onThemeChange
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
                        .background(
                            surface,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(16.dp),

                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .background(
                                accent,
                                RoundedCornerShape(50)
                            )
                    )

                    Spacer(Modifier.width(12.dp))

                    Text(
                        "Монохромный",
                        color = textColor,
                        fontWeight = FontWeight.Medium
                    )
                }

                Spacer(Modifier.height(24.dp))

                Text(
                    "ПАПКА С МУЗЫКОЙ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            surface,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(16.dp)
                ) {
                    Text(
                        "Источник музыки",
                        color = textColor,
                        fontWeight = FontWeight.Medium
                    )

                    Spacer(Modifier.height(4.dp))

                    Text(
                        folderLabel,
                        color = secondaryText,
                        fontSize = 12.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    Button(
                        onClick = onChooseFolder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Выбрать папку")
                    }

                    OutlinedButton(
                        onClick = onResetFolder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Искать во всей музыке")
                    }
                }

                Spacer(Modifier.height(24.dp))

                Text(
                    "ОБНОВЛЕНИЯ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(
                            surface,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(16.dp)
                ) {
                    Text(
                        "Light Music",
                        color = textColor,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(6.dp))

                    Text(
                        updateStatus,
                        color = secondaryText,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    Button(
                        onClick = onCheckUpdates,
                        enabled = !checkingUpdate,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (checkingUpdate) {
                                "Проверяем..."
                            } else {
                                "Проверить обновления"
                            }
                        )
                    }

                    if (updateAvailable) {
                        OutlinedButton(
                            onClick = onOpenUpdate,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Открыть страницу обновления")
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))

                Text(
                    "Минимализм в каждой детали.",
                    color = secondaryText,
                    fontSize = 13.sp
                )
            }
        }
    }
}

suspend fun fetchLatestUpdate(
    context: Context
): UpdateInfo = withContext(Dispatchers.IO) {

    val connection = URL(
        "https://api.github.com/repos/RemVan/Light-Music/releases/latest"
    ).openConnection() as HttpURLConnection

    try {
        connection.requestMethod = "GET"
        connection.connectTimeout = 10000
        connection.readTimeout = 10000

        connection.setRequestProperty(
            "Accept",
            "application/vnd.github+json"
        )

        connection.setRequestProperty(
            "User-Agent",
            "LightMusic-Android"
        )

        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            throw IllegalStateException("Ошибка GitHub")
        }

        val response = connection.inputStream
            .bufferedReader()
            .use { it.readText() }

        val json = JSONObject(response)

        val latestVersion =
            json.getString("tag_name").removePrefix("v")

        val releaseUrl =
            json.getString("html_url")

        val installedVersion =
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName ?: "0.1.0"

        UpdateInfo(
            available = compareVersions(
                latestVersion,
                installedVersion
            ) > 0,

            version = latestVersion,
            releaseUrl = releaseUrl
        )

    } finally {
        connection.disconnect()
    }
}

fun compareVersions(
    first: String,
    second: String
): Int {
    val a = first.split(".").map {
        it.toIntOrNull() ?: 0
    }

    val b = second.split(".").map {
        it.toIntOrNull() ?: 0
    }

    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }

        if (x != y) return x.compareTo(y)
    }

    return 0
}

fun formatTime(milliseconds: Long): String {
    val totalSeconds = milliseconds / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60

    return "%d:%02d".format(minutes, seconds)
}
