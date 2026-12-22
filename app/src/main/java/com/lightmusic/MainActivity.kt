package com.lightmusic

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.audiofx.Equalizer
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
import androidx.compose.foundation.lazy.items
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
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class Song(
    val title: String,
    val artist: String,
    val uri: Uri
)

data class Playlist(
    val id: String,
    val name: String,
    val songUris: List<String>
)

data class UpdateInfo(
    val available: Boolean,
    val version: String,
    val releaseUrl: String
)

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer

    // Эквалайзер
    private var equalizer: Equalizer? = null
    private var equalizerAvailable by mutableStateOf(false)
    private var equalizerEnabled by mutableStateOf(false)
    private var equalizerStatus by mutableStateOf("Запусти музыку")

    private var equalizerMinLevel by mutableIntStateOf(-1500)
    private var equalizerMaxLevel by mutableIntStateOf(1500)

    private val equalizerBandLevels = mutableStateListOf<Int>()
    private val equalizerBandFrequencies = mutableStateListOf<Int>()

    private val songs = mutableStateListOf<Song>()
    private val playlists = mutableStateListOf<Playlist>()
    private val currentQueue = mutableStateListOf<Song>()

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
        loadPlaylists()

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

        player.addAnalyticsListener(object : AnalyticsListener {

            override fun onAudioSessionIdChanged(
                eventTime: AnalyticsListener.EventTime,
                audioSessionId: Int
            ) {
                attachEqualizer(audioSessionId)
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
                playlists = playlists,
                selectedSong = selectedSong,
                isPlaying = isPlaying,
                currentPosition = currentPosition,
                duration = duration,
                folderLabel = folderLabel,

                equalizerAvailable = equalizerAvailable,
                equalizerEnabled = equalizerEnabled,
                equalizerStatus = equalizerStatus,
                equalizerMinLevel = equalizerMinLevel,
                equalizerMaxLevel = equalizerMaxLevel,
                equalizerBandLevels = equalizerBandLevels.toList(),
                equalizerBandFrequencies = equalizerBandFrequencies.toList(),

                onEqualizerEnabled = {
                    changeEqualizerEnabled(it)
                },
                onEqualizerBandChange = { index, level ->
                    setEqualizerBandLevel(index, level)
                },

                onPlay = { playSong(it, songs.toList()) },
                onPlayPlaylistSong = { song, queue ->
                    playSong(song, queue)
                },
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
                },

                onCreatePlaylist = { name ->
                    playlists.add(
                        Playlist(
                            id = UUID.randomUUID().toString(),
                            name = name,
                            songUris = emptyList()
                        )
                    )
                    savePlaylists()
                },

                onRenamePlaylist = { id, newName ->
                    val index = playlists.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        playlists[index] =
                            playlists[index].copy(name = newName)
                        savePlaylists()
                    }
                },

                onDeletePlaylist = { id ->
                    playlists.removeAll { it.id == id }
                    savePlaylists()
                },

                onAddSongToPlaylist = { id, song ->
                    val index = playlists.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        val playlist = playlists[index]
                        if (song.uri.toString() !in playlist.songUris) {
                            playlists[index] = playlist.copy(
                                songUris = playlist.songUris +
                                    song.uri.toString()
                            )
                            savePlaylists()
                        }
                    }
                },

                onRemoveSongFromPlaylist = { id, song ->
                    val index = playlists.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        val playlist = playlists[index]
                        playlists[index] = playlist.copy(
                            songUris = playlist.songUris.filterNot {
                                it == song.uri.toString()
                            }
                        )
                        savePlaylists()
                    }
                }
            )
        }
    }

    // -------------------- ЭКВАЛАЙЗЕР --------------------

    private fun attachEqualizer(audioSessionId: Int) {
        if (audioSessionId <= 0) return

        try {
            equalizer?.release()
            equalizer = null

            val effect = Equalizer(0, audioSessionId)
            val range = effect.bandLevelRange

            equalizerMinLevel = range[0].toInt()
            equalizerMaxLevel = range[1].toInt()

            equalizerBandLevels.clear()
            equalizerBandFrequencies.clear()

            val prefs = getSharedPreferences(
                "light_music",
                MODE_PRIVATE
            )

            for (i in 0 until effect.numberOfBands.toInt()) {
                val savedLevel = prefs.getInt(
                    "eq_band_$i",
                    0
                ).coerceIn(
                    equalizerMinLevel,
                    equalizerMaxLevel
                )

                equalizerBandLevels.add(savedLevel)

                equalizerBandFrequencies.add(
                    effect.getCenterFreq(i.toShort())
                )

                effect.setBandLevel(
                    i.toShort(),
                    savedLevel.toShort()
                )
            }

            equalizerEnabled = prefs.getBoolean(
                "eq_enabled",
                false
            )

            effect.enabled = equalizerEnabled

            equalizer = effect
            equalizerAvailable = true
            equalizerStatus = "Эквалайзер доступен"

        } catch (_: Exception) {
            equalizer?.release()
            equalizer = null
            equalizerAvailable = false
            equalizerEnabled = false
            equalizerBandLevels.clear()
            equalizerBandFrequencies.clear()
            equalizerStatus = "Эквалайзер недоступен на устройстве"
        }
    }

    private fun changeEqualizerEnabled(enabled: Boolean) {
        try {
            equalizer?.enabled = enabled
            equalizerEnabled = enabled

            getSharedPreferences(
                "light_music",
                MODE_PRIVATE
            ).edit()
                .putBoolean("eq_enabled", enabled)
                .apply()

        } catch (_: Exception) {
            equalizerStatus = "Не удалось изменить настройку"
        }
    }

    private fun setEqualizerBandLevel(
        index: Int,
        level: Int
    ) {
        if (index !in equalizerBandLevels.indices) return

        val safeLevel = level.coerceIn(
            equalizerMinLevel,
            equalizerMaxLevel
        )

        try {
            equalizer?.setBandLevel(
                index.toShort(),
                safeLevel.toShort()
            )

            equalizerBandLevels[index] = safeLevel

            getSharedPreferences(
                "light_music",
                MODE_PRIVATE
            ).edit()
                .putInt("eq_band_$index", safeLevel)
                .apply()

        } catch (_: Exception) {
            equalizerStatus = "Не удалось изменить частоту"
        }
    }

    // -------------------- ПЛЕЙЛИСТЫ --------------------

    private fun loadPlaylists() {
        val saved = getSharedPreferences(
            "light_music",
            MODE_PRIVATE
        ).getString("playlists", "[]") ?: "[]"

        try {
            val array = JSONArray(saved)
            playlists.clear()

            for (i in 0 until array.length()) {
                val item = array.getJSONObject(i)
                val uriArray = item.optJSONArray("songs") ?: JSONArray()
                val uris = mutableListOf<String>()

                for (j in 0 until uriArray.length()) {
                    uris.add(uriArray.getString(j))
                }

                playlists.add(
                    Playlist(
                        id = item.optString(
                            "id",
                            UUID.randomUUID().toString()
                        ),
                        name = item.optString(
                            "name",
                            "Мой плейлист"
                        ),
                        songUris = uris
                    )
                )
            }
        } catch (_: Exception) {
            playlists.clear()
        }
    }

    private fun savePlaylists() {
        val array = JSONArray()

        playlists.forEach { playlist ->
            val songsArray = JSONArray()
            playlist.songUris.forEach { songsArray.put(it) }

            array.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("songs", songsArray)
                }
            )
        }

        getSharedPreferences(
            "light_music",
            MODE_PRIVATE
        ).edit()
            .putString("playlists", array.toString())
            .apply()
    }

    // -------------------- МУЗЫКА --------------------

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
                            cursor.getString(titleCol) ?: "Без названия"
                        val artist =
                            cursor.getString(artistCol)
                                ?.takeIf {
                                    it.isNotBlank() && it != "<unknown>"
                                }
                                ?: "Неизвестный исполнитель"

                        found.add(
                            Song(
                                title,
                                artist,
                                ContentUris.withAppendedId(collection, id)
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
                currentQueue.clear()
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

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scanFolder(treeUri, id, result)
                } else if (
                    mime.startsWith("audio/") ||
                    name.substringAfterLast('.', "").lowercase() in setOf(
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

    // -------------------- УПРАВЛЕНИЕ ПЛЕЕРОМ --------------------

    private fun playSong(song: Song, queue: List<Song>) {
        currentQueue.clear()
        currentQueue.addAll(queue)

        selectedSong = song
        currentPosition = 0L
        duration = 0L

        player.setMediaItem(MediaItem.fromUri(song.uri))
        player.prepare()
        player.play()
    }

    private fun togglePlayback() {
        if (selectedSong == null) {
            songs.firstOrNull()?.let {
                playSong(it, songs.toList())
            }
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    private fun changeSong(direction: Int) {
        if (currentQueue.isEmpty()) {
            if (songs.isEmpty()) return
            currentQueue.addAll(songs)
        }

        val currentIndex = currentQueue.indexOf(selectedSong)

        val nextIndex = if (currentIndex < 0) {
            0
        } else {
            (currentIndex + direction + currentQueue.size) %
                currentQueue.size
        }

        playSong(currentQueue[nextIndex], currentQueue.toList())
    }

    override fun onDestroy() {
        equalizer?.release()
        equalizer = null

        player.release()
        super.onDestroy()
    }
}

// ============================================================
// ГЛАВНОЕ ПРИЛОЖЕНИЕ
// ============================================================

@Composable
fun LightMusicApp(
    songs: List<Song>,
    playlists: List<Playlist>,
    selectedSong: Song?,
    isPlaying: Boolean,
    currentPosition: Long,
    duration: Long,
    folderLabel: String,

    equalizerAvailable: Boolean,
    equalizerEnabled: Boolean,
    equalizerStatus: String,
    equalizerMinLevel: Int,
    equalizerMaxLevel: Int,
    equalizerBandLevels: List<Int>,
    equalizerBandFrequencies: List<Int>,
    onEqualizerEnabled: (Boolean) -> Unit,
    onEqualizerBandChange: (Int, Int) -> Unit,

    onPlay: (Song) -> Unit,
    onPlayPlaylistSong: (Song, List<Song>) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onProgress: () -> Unit,
    onChooseFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onAddSongToPlaylist: (String, Song) -> Unit,
    onRemoveSongFromPlaylist: (String, Song) -> Unit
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

    var settingsOpen by remember { mutableStateOf(false) }
    var equalizerOpen by remember { mutableStateOf(false) }
    var playlistsOpen by remember { mutableStateOf(false) }
    var openedPlaylistId by remember { mutableStateOf<String?>(null) }

    var updateStatus by remember {
        mutableStateOf("Проверка ещё не выполнялась")
    }
    var updateUrl by remember { mutableStateOf("") }
    var updateAvailable by remember { mutableStateOf(false) }
    var checkingUpdate by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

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
            when {
                equalizerOpen -> {
                    EqualizerScreen(
                        darkTheme = darkTheme,
                        available = equalizerAvailable,
                        enabled = equalizerEnabled,
                        status = equalizerStatus,
                        minLevel = equalizerMinLevel,
                        maxLevel = equalizerMaxLevel,
                        levels = equalizerBandLevels,
                        frequencies = equalizerBandFrequencies,
                        onEnabledChange = onEqualizerEnabled,
                        onBandChange = onEqualizerBandChange,
                        onBack = { equalizerOpen = false }
                    )
                }

                settingsOpen -> {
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
                        onOpenEqualizer = {
                            equalizerOpen = true
                        },
                        onCheckUpdates = { checkUpdates() },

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

                        onBack = { settingsOpen = false }
                    )
                }

                playlistsOpen -> {
                    PlaylistScreen(
                        playlists = playlists,
                        songs = songs,
                        openedPlaylistId = openedPlaylistId,
                        textColor = textColor,
                        secondaryText = secondaryText,
                        surface = surface,
                        accent = accent,

                        onBack = {
                            if (openedPlaylistId != null) {
                                openedPlaylistId = null
                            } else {
                                playlistsOpen = false
                            }
                        },

                        onOpenPlaylist = { openedPlaylistId = it },
                        onCreatePlaylist = onCreatePlaylist,
                        onRenamePlaylist = onRenamePlaylist,

                        onDeletePlaylist = {
                            onDeletePlaylist(it)
                            if (openedPlaylistId == it) {
                                openedPlaylistId = null
                            }
                        },

                        onAddSong = onAddSongToPlaylist,
                        onRemoveSong = onRemoveSongFromPlaylist,
                        onPlaySong = onPlayPlaylistSong
                    )
                }

                else -> {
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

                        onPlaylists = {
                            playlistsOpen = true
                            openedPlaylistId = null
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
}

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
    onSettings: () -> Unit,
    onPlaylists: () -> Unit,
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
                    TextButton(onClick = onPlaylists) {
                        Text("Плейлисты", color = textColor)
                    }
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
                        .background(surface, RoundedCornerShape(18.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("♫", color = accent, fontSize = 88.sp)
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

                Slider(
                    value = currentPosition.coerceIn(
                        0L,
                        duration.coerceAtLeast(1L)
                    ).toFloat(),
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
                    key = { index, song -> "${song.uri}-$index" }
                ) { index, song ->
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
                                Text("♫", color = accent, fontSize = 20.sp)
                            }
                        }
                        HorizontalDivider(color = surface)
                    }
                }
            }
        }
    }
}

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
    onPlaySong: (Song, List<Song>) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showAddSongsDialog by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }

    val openedPlaylist = playlists.find { it.id == openedPlaylistId }
    val playlistSongs = openedPlaylist?.songUris
        ?.mapNotNull { uri ->
            songs.find { it.uri.toString() == uri }
        }
        ?: emptyList()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        openedPlaylist?.name ?: "Мои плейлисты",
                        color = textColor
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text(
                            "←",
                            color = textColor,
                            fontSize = 26.sp
                        )
                    }
                },
                actions = {
                    if (openedPlaylist != null) {
                        TextButton(
                            onClick = {
                                playlistName = openedPlaylist.name
                                showRenameDialog = true
                            }
                        ) {
                            Text("Изменить", color = textColor)
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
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
                        Text(
                            "У тебя пока нет плейлистов. Создай первый!",
                            color = secondaryText
                        )
                    }
                }

                items(playlists, key = { it.id }) { playlist ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenPlaylist(playlist.id) }
                            .background(
                                surface,
                                RoundedCornerShape(14.dp)
                            )
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                playlist.name,
                                color = textColor,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                "${playlist.songUris.size} песен",
                                color = secondaryText,
                                fontSize = 12.sp
                            )
                        }
                        Text("›", color = textColor, fontSize = 26.sp)
                    }
                    Spacer(Modifier.height(10.dp))
                }
            } else {
                item {
                    Button(
                        onClick = { showAddSongsDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("+ Добавить песни")
                    }

                    Spacer(Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = { onDeletePlaylist(openedPlaylist.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Удалить плейлист")
                    }

                    Spacer(Modifier.height(16.dp))

                    if (playlistSongs.isNotEmpty()) {
                        Button(
                            onClick = {
                                onPlaySong(
                                    playlistSongs.first(),
                                    playlistSongs
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("▶ Воспроизвести плейлист")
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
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
                            Text(
                                song.artist,
                                color = secondaryText,
                                fontSize = 12.sp
                            )
                        }

                        TextButton(
                            onClick = {
                                onRemoveSong(openedPlaylist.id, song)
                            }
                        ) {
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
                TextButton(
                    onClick = {
                        val name = playlistName.trim()
                        if (name.isNotEmpty()) {
                            onCreatePlaylist(name)
                            showCreateDialog = false
                        }
                    }
                ) {
                    Text("Создать")
                }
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
                TextButton(
                    onClick = {
                        val name = playlistName.trim()
                        if (name.isNotEmpty()) {
                            onRenamePlaylist(openedPlaylist.id, name)
                            showRenameDialog = false
                        }
                    }
                ) {
                    Text("Сохранить")
                }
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
                LazyColumn(
                    modifier = Modifier.heightIn(max = 400.dp)
                ) {
                    items(
                        songs.filter {
                            it.uri.toString() !in openedPlaylist.songUris
                        },
                        key = { it.uri.toString() }
                    ) { song ->
                        TextButton(
                            onClick = {
                                onAddSong(openedPlaylist.id, song)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    song.title,
                                    color = textColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    song.artist,
                                    color = secondaryText,
                                    fontSize = 12.sp
                                )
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

// ============================================================
// НАСТРОЙКИ
// ============================================================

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
    onOpenEqualizer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdate: () -> Unit,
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
                title = { Text("Настройки", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text(
                            "←",
                            color = textColor,
                            fontSize = 26.sp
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
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier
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

                Spacer(Modifier.height(24.dp))

                Text(
                    "ЗВУК",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = onOpenEqualizer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Открыть эквалайзер")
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
                        .background(surface, RoundedCornerShape(14.dp))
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
                        .background(surface, RoundedCornerShape(14.dp))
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
                            if (checkingUpdate) "Проверяем..."
                            else "Проверить обновления"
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

// ============================================================
// ЭКРАН ЭКВАЛАЙЗЕРА
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(
    darkTheme: Boolean,
    available: Boolean,
    enabled: Boolean,
    status: String,
    minLevel: Int,
    maxLevel: Int,
    levels: List<Int>,
    frequencies: List<Int>,
    onEnabledChange: (Boolean) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onBack: () -> Unit
) {
    val background =
        if (darkTheme) Color(0xFF121212) else Color.White

    val surface =
        if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    val textColor =
        if (darkTheme) Color.White else Color(0xFF171717)

    val secondaryText =
        if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)

    val accent = textColor

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = {
                    Text("Эквалайзер", color = textColor)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text(
                            "←",
                            color = textColor,
                            fontSize = 26.sp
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
                        "Состояние",
                        color = textColor,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(Modifier.height(5.dp))

                    Text(
                        status,
                        color = secondaryText,
                        fontSize = 13.sp
                    )

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Эквалайзер",
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )

                        Switch(
                            checked = enabled,
                            onCheckedChange = onEnabledChange,
                            enabled = available
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                Text(
                    "ЧАСТОТЫ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )

                Spacer(Modifier.height(12.dp))
            }

            if (!available) {
                item {
                    Text(
                        "Запусти воспроизведение музыки. Если эквалайзер не появится, возможно, устройство не поддерживает этот аудиоэффект.",
                        color = secondaryText
                    )
                }
            } else {
                itemsIndexed(levels) { index, level ->

                    val frequency =
                        frequencies.getOrNull(index) ?: 0

                    val frequencyLabel = when {
                        frequency >= 1_000_000 ->
                            "${frequency / 1_000_000} кГц"

                        else ->
                            "${frequency / 1000} Гц"
                    }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                surface,
                                RoundedCornerShape(14.dp)
                            )
                            .padding(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement =
                                Arrangement.SpaceBetween
                        ) {
                            Text(
                                frequencyLabel,
                                color = textColor,
                                fontWeight = FontWeight.Medium
                            )

                            Text(
                                "%.1f дБ".format(level / 100f),
                                color = secondaryText
                            )
                        }

                        Slider(
                            value = level.toFloat(),
                            onValueChange = {
                                onBandChange(index, it.toInt())
                            },
                            valueRange = minLevel.toFloat()..
                                maxLevel.toFloat(),
                            enabled = enabled,
                            colors = SliderDefaults.colors(
                                thumbColor = accent,
                                activeTrackColor = accent,
                                inactiveTrackColor = background
                            )
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

// ============================================================
// ОБНОВЛЕНИЯ
// ============================================================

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
        val releaseUrl = json.getString("html_url")

        val installedVersion =
            context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName ?: "0.2.0"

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

fun compareVersions(first: String, second: String): Int {
    val a = first.split(".").map { it.toIntOrNull() ?: 0 }
    val b = second.split(".").map { it.toIntOrNull() ?: 0 }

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
