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
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import android.content.ComponentName
import com.google.common.util.concurrent.ListenableFuture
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

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    internal lateinit var player: Player
    private lateinit var controllerFuture: ListenableFuture<MediaController>

    internal var equalizer: Equalizer?
        get() = PlaybackService.equalizer
        set(value) { PlaybackService.equalizer = value }
    internal var equalizerAvailable by mutableStateOf(false)
    internal var equalizerEnabled by mutableStateOf(false)
    internal var equalizerStatus by mutableStateOf("Запусти музыку")
    internal var equalizerMinLevel by mutableIntStateOf(-1500)
    internal var equalizerMaxLevel by mutableIntStateOf(1500)

    internal val equalizerBandLevels = mutableStateListOf<Int>()
    internal val equalizerBandFrequencies = mutableStateListOf<Int>()

    internal val songs = mutableStateListOf<Song>()
    internal val playlists = mutableStateListOf<Playlist>()
    internal val currentQueue = mutableStateListOf<Song>()

    internal var selectedSong by mutableStateOf<Song?>(null)
    internal var isPlaying by mutableStateOf(false)
    internal var currentPosition by mutableLongStateOf(0L)
    internal var duration by mutableLongStateOf(0L)

    internal var folderLabel by mutableStateOf("Вся музыка")
    internal var selectedFolder by mutableStateOf<Uri?>(null)

    internal var shuffleEnabled by mutableStateOf(false)
    internal var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)

    internal var updateDownloadStatus by mutableStateOf("")
    internal var updateDownloadProgress by mutableFloatStateOf(0f)
    internal var updateDownloading by mutableStateOf(false)

    internal var pendingInstallFile: File? = null
    internal var awaitingInstallPermission = false

    // Internet Archive
    internal var internetResults by mutableStateOf<List<Song>>(emptyList())
    internal var internetSearchStatus by mutableStateOf("")
    internal var internetSearching by mutableStateOf(false)
    internal var internetSavingId by mutableStateOf<String?>(null)

    internal val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) loadSongsFromMediaStore()
        }

    internal val folderPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                try {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    selectedFolder = uri

                    getSharedPreferences("light_music", MODE_PRIVATE)
                        .edit()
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

        loadPlaylists()

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture.addListener({
            if (!isDestroyed) {
                player = controllerFuture.get()
                onPlayerReady()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun onPlayerReady() {

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                duration = player.duration.coerceAtLeast(0L)
                currentPosition = player.currentPosition.coerceAtLeast(0L)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.mediaId?.let(Uri::parse)
                selectedSong = currentQueue.find { it.uri == uri }
                currentPosition = 0L
                duration = player.duration.coerceAtLeast(0L)
            }
        })

        // Восстанавливаем состояние, если музыка уже играла в фоне
        currentQueue.clear()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            currentQueue.add(
                Song(
                    title = item.mediaMetadata.title?.toString() ?: "Без названия",
                    artist = item.mediaMetadata.artist?.toString() ?: "",
                    uri = Uri.parse(item.mediaId)
                )
            )
        }
        selectedSong = currentQueue.getOrNull(player.currentMediaItemIndex)
        isPlaying = player.isPlaying
        currentPosition = player.currentPosition.coerceAtLeast(0L)
        duration = player.duration.coerceAtLeast(0L)
        shuffleEnabled = player.shuffleModeEnabled
        repeatMode = player.repeatMode
        attachEqualizer(PlaybackService.audioSessionId)

        // Длительность восстановленного трека становится известна чуть позже
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    duration = player.duration.coerceAtLeast(0L)
                    currentPosition = player.currentPosition.coerceAtLeast(0L)
                }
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

                shuffleEnabled = shuffleEnabled,
                repeatMode = repeatMode,

                equalizerAvailable = equalizerAvailable,
                equalizerEnabled = equalizerEnabled,
                equalizerStatus = equalizerStatus,
                equalizerMinLevel = equalizerMinLevel,
                equalizerMaxLevel = equalizerMaxLevel,
                equalizerBandLevels = equalizerBandLevels.toList(),
                equalizerBandFrequencies = equalizerBandFrequencies.toList(),

                updateDownloadStatus = updateDownloadStatus,
                updateDownloadProgress = updateDownloadProgress,
                updateDownloading = updateDownloading,

                internetResults = internetResults,
                internetSearchStatus = internetSearchStatus,
                internetSearching = internetSearching,
                internetSavingId = internetSavingId,

                onInternetSearch = { query ->
                    lifecycleScope.launch {
                        searchInternetArchive(query)
                    }
                },
                onPlayInternet = { song ->
                    playSong(song, internetResults)
                },
                onSaveInternet = { song ->
                    lifecycleScope.launch {
                        saveInternetSong(song)
                    }
                },

                onDownloadUpdate = { url, size, digest ->
                    downloadAndInstallUpdate(url, size, digest)
                },

                onEqualizerEnabled = { changeEqualizerEnabled(it) },
                onEqualizerBandChange = { index, level ->
                    setEqualizerBandLevel(index, level)
                },

                onPlay = { playSong(it, songs.toList()) },
                onPlayPlaylistSong = { song, queue -> playSong(song, queue) },
                onToggle = { togglePlayback() },
                onNext = { changeSong(1) },
                onPrevious = { changeSong(-1) },
                onShuffle = { toggleShuffle() },
                onRepeat = { cycleRepeat() },

                onSeek = {
                    player.seekTo(it)
                    currentPosition = it
                },
                onProgress = {
                    currentPosition = player.currentPosition.coerceAtLeast(0L)
                    duration = player.duration.coerceAtLeast(0L)
                },

                onChooseFolder = { folderPickerLauncher.launch(null) },
                onResetFolder = { resetMusicFolder() },

                onCreatePlaylist = { name ->
                    playlists.add(
                        Playlist(UUID.randomUUID().toString(), name, emptyList())
                    )
                    savePlaylists()
                },
                onRenamePlaylist = { id, newName ->
                    val index = playlists.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        playlists[index] = playlists[index].copy(name = newName)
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
                                songUris = playlist.songUris + song.uri.toString()
                            )
                            savePlaylists()
                        }
                    }
                },
                onRemoveSongFromPlaylist = { id, song ->
                    val index = playlists.indexOfFirst { it.id == id }
                    if (index >= 0) {
                        playlists[index] = playlists[index].copy(
                            songUris = playlists[index].songUris.filterNot {
                                it == song.uri.toString()
                            }
                        )
                        savePlaylists()
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()

        if (awaitingInstallPermission) {
            awaitingInstallPermission = false

            val file = pendingInstallFile
            if (file != null && packageManager.canRequestPackageInstalls()) {
                pendingInstallFile = null
                installDownloadedApk(file)
            } else {
                updateDownloadStatus =
                    "Разрешение на установку не предоставлено"
            }
        }
    }

    // ========================================================
    // INTERNET ARCHIVE
    // ========================================================

    override fun onDestroy() {
        MediaController.releaseFuture(controllerFuture)
        super.onDestroy()
    }
}
