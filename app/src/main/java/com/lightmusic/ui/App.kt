package com.lightmusic

import androidx.activity.compose.BackHandler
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
    shuffleEnabled: Boolean,
    repeatMode: Int,

    equalizerAvailable: Boolean,
    equalizerEnabled: Boolean,
    equalizerStatus: String,
    equalizerMinLevel: Int,
    equalizerMaxLevel: Int,
    equalizerBandLevels: List<Int>,
    equalizerBandFrequencies: List<Int>,
    onEqualizerEnabled: (Boolean) -> Unit,
    onEqualizerBandChange: (Int, Int) -> Unit,

    updateDownloadStatus: String,
    updateDownloadProgress: Float,
    updateDownloading: Boolean,
    onDownloadUpdate: (String, Long, String) -> Unit,

    internetResults: List<Song>,
    internetSearchStatus: String,
    internetSearching: Boolean,
    internetSavingId: String?,
    onInternetSearch: (String) -> Unit,
    onPlayInternet: (Song) -> Unit,
    onSaveInternet: (Song) -> Unit,

    onPlay: (Song) -> Unit,
    onPlayPlaylistSong: (Song, List<Song>) -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onShuffle: () -> Unit,
    onRepeat: () -> Unit,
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
        context.getSharedPreferences("light_music", Context.MODE_PRIVATE)
    }

    var darkTheme by remember {
        mutableStateOf(preferences.getBoolean("dark_theme", false))
    }

    var accentName by remember {
        mutableStateOf(preferences.getString("accent", "Монохромный") ?: "Монохромный")
    }

    var settingsOpen by remember { mutableStateOf(false) }
    var equalizerOpen by remember { mutableStateOf(false) }
    var playlistsOpen by remember { mutableStateOf(false) }
    var internetOpen by remember { mutableStateOf(false) }
    var openedPlaylistId by remember { mutableStateOf<String?>(null) }

    var updateStatus by remember {
        mutableStateOf("Проверка ещё не выполнялась")
    }
    var updateUrl by remember { mutableStateOf("") }
    var updateAvailable by remember { mutableStateOf(false) }
    var updateApkUrl by remember { mutableStateOf("") }
    var updateApkSize by remember { mutableLongStateOf(0L) }
    var updateApkDigest by remember { mutableStateOf("") }
    var checkingUpdate by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)
    val textColor = if (darkTheme) Color.White else Color(0xFF171717)
    val secondaryText = if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)
    val accentChoice = accentColors.firstOrNull { it.first == accentName } ?: accentColors.first()
    val accent = if (darkTheme) accentChoice.third else accentChoice.second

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
                updateApkUrl = result.apkUrl
                updateApkSize = result.apkSize
                updateApkDigest = result.apkDigest

                updateStatus = if (result.available) {
                    if (result.apkUrl.isNotBlank()) {
                        "Доступна новая версия: ${result.version}"
                    } else {
                        "Новая версия найдена, но APK не прикреплён к релизу"
                    }
                } else {
                    "У вас последняя версия"
                }
            } catch (_: Exception) {
                updateAvailable = false
                updateStatus = "Не удалось проверить. Проверь интернет."
            }

            checkingUpdate = false
        }
    }

    LaunchedEffect(Unit) { checkUpdates() }

    BackHandler(enabled = equalizerOpen || settingsOpen || playlistsOpen || internetOpen) {
        when {
            equalizerOpen -> equalizerOpen = false
            settingsOpen -> settingsOpen = false
            openedPlaylistId != null -> openedPlaylistId = null
            playlistsOpen -> playlistsOpen = false
            else -> internetOpen = false
        }
    }

    MaterialTheme(
        colorScheme = colors.copy(onPrimary = if (darkTheme) Color.Black else Color.White)
    ) {
        Surface(Modifier.fillMaxSize(), color = background) {
            when {
                equalizerOpen -> EqualizerScreen(
                    darkTheme,
                    equalizerAvailable,
                    equalizerEnabled,
                    equalizerStatus,
                    equalizerMinLevel,
                    equalizerMaxLevel,
                    equalizerBandLevels,
                    equalizerBandFrequencies,
                    onEqualizerEnabled,
                    onEqualizerBandChange
                ) { equalizerOpen = false }

                settingsOpen -> SettingsScreen(
                    darkTheme = darkTheme,
                    textColor = textColor,
                    secondaryText = secondaryText,
                    accent = accent,
                    accentName = accentName,
                    onAccentChange = {
                        accentName = it
                        preferences.edit().putString("accent", it).apply()
                    },
                    folderLabel = folderLabel,
                    updateStatus = updateStatus,
                    checkingUpdate = checkingUpdate,
                    updateAvailable = updateAvailable,
                    updateDownloading = updateDownloading,
                    updateDownloadStatus = updateDownloadStatus,
                    updateDownloadProgress = updateDownloadProgress,
                    canDownloadUpdate = updateApkUrl.isNotBlank(),
                    onDownloadUpdate = {
                        onDownloadUpdate(
                            updateApkUrl,
                            updateApkSize,
                            updateApkDigest
                        )
                    },
                    onThemeChange = {
                        darkTheme = it
                        preferences.edit().putBoolean("dark_theme", it).apply()
                    },
                    onChooseFolder = onChooseFolder,
                    onResetFolder = onResetFolder,
                    onOpenEqualizer = { equalizerOpen = true },
                    onCheckUpdates = { checkUpdates() },
                    onOpenUpdate = {
                        if (updateUrl.isNotBlank()) {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(updateUrl))
                            )
                        }
                    },
                    onBack = { settingsOpen = false }
                )

                playlistsOpen -> PlaylistScreen(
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
                        if (openedPlaylistId == it) openedPlaylistId = null
                    },
                    onAddSong = onAddSongToPlaylist,
                    onRemoveSong = onRemoveSongFromPlaylist,
                    onPlaySong = onPlayPlaylistSong,
                    onShuffle = onShuffle,
                    shuffleEnabled = shuffleEnabled,
                    repeatMode = repeatMode,
                    onRepeat = onRepeat
                )

                internetOpen -> InternetArchiveScreen(
                    songs = internetResults,
                    status = internetSearchStatus,
                    searching = internetSearching,
                    savingId = internetSavingId,
                    textColor = textColor,
                    secondaryText = secondaryText,
                    surface = surface,
                    onSearch = onInternetSearch,
                    onPlay = onPlayInternet,
                    onSave = onSaveInternet,
                    onBack = { internetOpen = false }
                )

                else -> MusicScreen(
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
                    shuffleEnabled = shuffleEnabled,
                    repeatMode = repeatMode,
                    onSettings = { settingsOpen = true },
                    playlists = playlists,
                    onOpenPlaylist = {
                        openedPlaylistId = it
                        playlistsOpen = true
                    },
                    onPlaylists = {
                        playlistsOpen = true
                        openedPlaylistId = null
                    },
                    onInternet = { internetOpen = true },
                    onPlay = onPlay,
                    onToggle = onToggle,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onShuffle = onShuffle,
                    onRepeat = onRepeat,
                    onSeek = onSeek,
                    onProgress = onProgress
                )
            }
        }
    }
}
