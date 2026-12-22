package com.lightmusic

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

data class Song(
    val title: String,
    val artist: String,
    val uri: Uri,
    val folder: String = "Без папки",
    val album: String = "Без альбома",
    val voice: Boolean = false,
    val other: Boolean = false,
    val sourceId: String? = null,
    val canDownload: Boolean = false,
    val downloadUrl: String? = null,
    val license: String = ""
)

data class Playlist(
    val id: String,
    val name: String,
    val songUris: List<String>
)

data class UpdateInfo(
    val available: Boolean,
    val version: String,
    val releaseUrl: String,
    val apkUrl: String = "",
    val apkSize: Long = 0L,
    val apkDigest: String = ""
)

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private lateinit var player: ExoPlayer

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

    private var shuffleEnabled by mutableStateOf(false)
    private var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)

    private var updateDownloadStatus by mutableStateOf("")
    private var updateDownloadProgress by mutableFloatStateOf(0f)
    private var updateDownloading by mutableStateOf(false)

    private var pendingInstallFile: File? = null
    private var awaitingInstallPermission = false

    // Internet Archive
    private var internetResults by mutableStateOf<List<Song>>(emptyList())
    private var internetSearchStatus by mutableStateOf("")
    private var internetSearching by mutableStateOf(false)
    private var internetSavingId by mutableStateOf<String?>(null)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) loadSongsFromMediaStore()
        }

    private val folderPickerLauncher =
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

        player = ExoPlayer.Builder(this).build()
        loadPlaylists()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                duration = player.duration.coerceAtLeast(0L)
                currentPosition = player.currentPosition.coerceAtLeast(0L)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.localConfiguration?.uri
                selectedSong = currentQueue.find { it.uri == uri }
                currentPosition = 0L
                duration = player.duration.coerceAtLeast(0L)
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

    private fun internetLicenseAllowed(license: String): Boolean {
        val value = license.lowercase()

        val allowedMarkers = listOf(
            "creativecommons.org/publicdomain/zero/",
            "creativecommons.org/publicdomain/mark/",
            "creativecommons.org/licenses/by/",
            "creativecommons.org/licenses/by-sa/",
            "creativecommons.org/licenses/by-nc/",
            "creativecommons.org/licenses/by-nc-sa/",
            "creativecommons.org/licenses/by-nd/",
            "creativecommons.org/licenses/by-nc-nd/"
        )

        return allowedMarkers.any { value.contains(it) }
    }

    private suspend fun searchInternetArchive(query: String) {
        if (query.isBlank() || internetSearching) return

        internetSearching = true
        internetSearchStatus = "Ищем музыку в Internet Archive..."
        internetResults = emptyList()

        try {
            val results = withContext(Dispatchers.IO) {
                val encodedQuery = URLEncoder.encode(
                    "$query AND mediatype:audio",
                    "UTF-8"
                )

                val searchUrl =
                    "https://archive.org/advancedsearch.php" +
                        "?q=$encodedQuery" +
                        "&fl[]=identifier,title,creator" +
                        "&rows=20&page=1&output=json"

                val connection =
                    URL(searchUrl).openConnection() as HttpURLConnection

                val response = try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 20000
                    connection.setRequestProperty(
                        "User-Agent",
                        "LightMusic-Android"
                    )

                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("Ошибка поиска Internet Archive")
                    }

                    connection.inputStream.bufferedReader().use {
                        it.readText()
                    }
                } finally {
                    connection.disconnect()
                }

                val docs = JSONObject(response)
                    .getJSONObject("response")
                    .getJSONArray("docs")

                val found = mutableListOf<Song>()

                for (i in 0 until docs.length()) {
                    val doc = docs.getJSONObject(i)
                    val identifier = doc.optString("identifier")

                    if (identifier.isBlank()) continue

                    try {
                        val metadataConnection =
                            URL("https://archive.org/metadata/$identifier")
                                .openConnection() as HttpURLConnection

                        val metadataText = try {
                            metadataConnection.connectTimeout = 10000
                            metadataConnection.readTimeout = 15000
                            metadataConnection.setRequestProperty(
                                "User-Agent",
                                "LightMusic-Android"
                            )

                            if (metadataConnection.responseCode != 200) {
                                continue
                            }

                            metadataConnection.inputStream.bufferedReader().use {
                                it.readText()
                            }
                        } finally {
                            metadataConnection.disconnect()
                        }

                        val metadataJson = JSONObject(metadataText)
                        val metadata = metadataJson.optJSONObject("metadata")
                            ?: continue

                        val license = metadata.optString("licenseurl")
                        val files = metadataJson.optJSONArray("files")
                            ?: continue

                        val audioExtensions = setOf(
                            "mp3", "m4a", "aac", "flac",
                            "ogg", "opus", "wav"
                        )

                        val audioFiles = mutableListOf<JSONObject>()

                        for (j in 0 until files.length()) {
                            val file = files.optJSONObject(j) ?: continue
                            val name = file.optString("name")
                            val extension = name.substringAfterLast(
                                '.',
                                ""
                            ).lowercase()

                            if (
                                extension in audioExtensions &&
                                file.optString("source") == "original"
                            ) {
                                audioFiles.add(file)
                            }
                        }

                        val audioFile = audioFiles.firstOrNull()
                            ?: continue

                        val fileName = audioFile.optString("name")
                        if (fileName.isBlank()) continue

                        val mediaUrl =
                            "https://archive.org/download/$identifier/${Uri.encode(fileName)}"

                        val title = doc.optString("title")
                            .ifBlank { fileName.substringBeforeLast('.') }

                        val creator = doc.optString("creator")
                            .ifBlank { "Internet Archive" }

                        found.add(
                            Song(
                                title = title,
                                artist = creator,
                                uri = Uri.parse(mediaUrl),
                                folder = "Internet Archive",
                                album = "Internet Archive",
                                sourceId = identifier,
                                canDownload = internetLicenseAllowed(license),
                                downloadUrl = mediaUrl,
                                license = license
                            )
                        )
                    } catch (_: Exception) {
                        // Пропускаем недоступную запись.
                    }
                }

                found
            }

            internetResults = results
            internetSearchStatus = if (results.isEmpty()) {
                "Подходящие аудиозаписи не найдены"
            } else {
                "Найдено записей: ${results.size}"
            }
        } catch (e: Exception) {
            internetSearchStatus =
                "Ошибка поиска: ${e.message ?: "проверь подключение"}"
        } finally {
            internetSearching = false
        }
    }

    private suspend fun saveInternetSong(song: Song) {
        val identifier = song.sourceId ?: return
        val downloadUrl = song.downloadUrl ?: return

        if (!song.canDownload) {
            internetSearchStatus =
                "Для этой записи не подтверждены условия свободного скачивания"
            return
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            internetSearchStatus =
                "Сохранение в общую папку Music поддерживается на Android 10 и новее"
            return
        }

        if (internetSavingId != null) return

        internetSavingId = identifier
        internetSearchStatus = "Скачиваем: ${song.title}"

        try {
            val savedSong = withContext(Dispatchers.IO) {
                val connection =
                    URL(downloadUrl).openConnection() as HttpURLConnection

                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = true
                connection.setRequestProperty(
                    "User-Agent",
                    "LightMusic-Android"
                )

                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("Не удалось скачать файл")
                    }

                    val extension = downloadUrl
                        .substringBefore('?')
                        .substringAfterLast('.', "mp3")
                        .lowercase()
                        .let {
                            if (it in setOf(
                                    "mp3", "m4a", "aac", "flac",
                                    "ogg", "opus", "wav"
                                )
                            ) it else "mp3"
                        }

                    val safeName = song.title
                        .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                        .take(100)
                        .ifBlank { "Internet Archive" }

                    val mimeType = when (extension) {
                        "flac" -> "audio/flac"
                        "ogg", "opus" -> "audio/ogg"
                        "wav" -> "audio/wav"
                        "m4a" -> "audio/mp4"
                        else -> "audio/mpeg"
                    }

                    val values = ContentValues().apply {
                        put(
                            MediaStore.Audio.Media.DISPLAY_NAME,
                            "$safeName.$extension"
                        )
                        put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                        put(
                            MediaStore.Audio.Media.RELATIVE_PATH,
                            "${Environment.DIRECTORY_MUSIC}/Light Music"
                        )
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    }

                    val destination = contentResolver.insert(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        values
                    ) ?: throw IllegalStateException(
                        "Не удалось создать файл"
                    )

                    try {
                        contentResolver.openOutputStream(destination)?.use { output ->
                            connection.inputStream.use { input ->
                                input.copyTo(output)
                            }
                        } ?: throw IllegalStateException(
                            "Не удалось записать файл"
                        )

                        val finishValues = ContentValues().apply {
                            put(MediaStore.Audio.Media.IS_PENDING, 0)
                            put(MediaStore.Audio.Media.IS_MUSIC, 1)
                        }

                        contentResolver.update(
                            destination,
                            finishValues,
                            null,
                            null
                        )

                        Song(
                            title = song.title,
                            artist = song.artist,
                            uri = destination,
                            folder = "Music/Light Music",
                            album = song.album,
                            sourceId = identifier
                        )
                    } catch (e: Exception) {
                        contentResolver.delete(destination, null, null)
                        throw e
                    }
                } finally {
                    connection.disconnect()
                }
            }

            withContext(Dispatchers.Main) {
                if (songs.none { it.uri == savedSong.uri }) {
                    songs.add(savedSong)
                }
                internetSearchStatus =
                    "Сохранено в Music/Light Music: ${song.title}"
            }
        } catch (e: Exception) {
            internetSearchStatus =
                "Ошибка сохранения: ${e.message ?: "неизвестная ошибка"}"
        } finally {
            internetSavingId = null
        }
    }

    // ========================================================
    // ЗАГРУЗКА И УСТАНОВКА ОБНОВЛЕНИЯ
    // ========================================================

    private fun downloadAndInstallUpdate(
        apkUrl: String,
        expectedSize: Long,
        expectedDigest: String
    ) {
        if (updateDownloading) return

        lifecycleScope.launch {
            updateDownloading = true
            updateDownloadProgress = 0f
            updateDownloadStatus = "Подготовка загрузки..."

            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val connection = URL(apkUrl).openConnection()
                        as HttpURLConnection

                    connection.requestMethod = "GET"
                    connection.connectTimeout = 15000
                    connection.readTimeout = 30000
                    connection.instanceFollowRedirects = true
                    connection.setRequestProperty(
                        "User-Agent",
                        "LightMusic-Android"
                    )

                    try {
                        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                            throw IllegalStateException(
                                "Не удалось скачать APK: HTTP ${connection.responseCode}"
                            )
                        }

                        val totalSize = if (expectedSize > 0L) {
                            expectedSize
                        } else {
                            connection.contentLengthLong
                        }

                        val tempFile = File(cacheDir, "app-release.apk.part")
                        val finalFile = File(cacheDir, "app-release.apk")

                        val digest = MessageDigest.getInstance("SHA-256")
                        var downloaded = 0L
                        var lastProgressUpdate = 0L

                        connection.inputStream.use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(64 * 1024)

                                while (true) {
                                    val count = input.read(buffer)
                                    if (count == -1) break

                                    output.write(buffer, 0, count)
                                    digest.update(buffer, 0, count)
                                    downloaded += count

                                    val now = System.currentTimeMillis()
                                    if (now - lastProgressUpdate >= 300) {
                                        lastProgressUpdate = now

                                        val progress = if (totalSize > 0L) {
                                            downloaded.toFloat() / totalSize
                                        } else {
                                            0f
                                        }

                                        withContext(Dispatchers.Main) {
                                            updateDownloadProgress =
                                                progress.coerceIn(0f, 1f)

                                            updateDownloadStatus =
                                                if (totalSize > 0L) {
                                                    "Загрузка: ${downloaded / 1024} КБ из ${totalSize / 1024} КБ"
                                                } else {
                                                    "Загружено: ${downloaded / 1024} КБ"
                                                }
                                        }
                                    }
                                }

                                output.fd.sync()
                            }
                        }

                        if (expectedSize > 0L && downloaded != expectedSize) {
                            tempFile.delete()
                            throw IllegalStateException(
                                "Размер APK не совпадает с размером релиза"
                            )
                        }

                        val actualDigest = digest.digest().joinToString("") {
                            "%02x".format(it)
                        }

                        val normalizedExpectedDigest = expectedDigest
                            .removePrefix("sha256:")
                            .trim()
                            .lowercase()

                        if (
                            normalizedExpectedDigest.isNotBlank() &&
                            actualDigest != normalizedExpectedDigest
                        ) {
                            tempFile.delete()
                            throw IllegalStateException(
                                "Проверка SHA-256 не пройдена"
                            )
                        }

                        if (finalFile.exists()) finalFile.delete()

                        if (!tempFile.renameTo(finalFile)) {
                            tempFile.copyTo(finalFile, overwrite = true)
                            tempFile.delete()
                        }

                        finalFile
                    } finally {
                        connection.disconnect()
                    }
                }

                updateDownloadProgress = 1f
                updateDownloadStatus =
                    "Загрузка завершена. Подготовка установки..."
                installDownloadedApk(apkFile)

            } catch (e: Exception) {
                updateDownloadStatus =
                    "Ошибка загрузки: ${e.message ?: "неизвестная ошибка"}"
            } finally {
                updateDownloading = false
            }
        }
    }

    private fun installDownloadedApk(file: File) {
        if (!file.exists() || file.length() == 0L) {
            updateDownloadStatus = "Файл обновления не найден или пуст"
            return
        }

        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallFile = file
            awaitingInstallPermission = true

            updateDownloadStatus =
                "Разреши установку приложений для Light Music"

            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            return
        }

        try {
            val apkUri = FileProvider.getUriForFile(
                this,
                "$packageName.fileprovider",
                file
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    apkUri,
                    "application/vnd.android.package-archive"
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                clipData = ClipData.newUri(
                    contentResolver,
                    "Обновление Light Music",
                    apkUri
                )
            }

            startActivity(installIntent)
            updateDownloadStatus = "Открылся установщик Android"

        } catch (e: Exception) {
            updateDownloadStatus =
                "Не удалось открыть установщик: ${e.message ?: "ошибка"}"
        }
    }

    // ========================================================
    // ЭКВАЛАЙЗЕР
    // ========================================================

    private fun attachEqualizer(audioSessionId: Int) {
        if (audioSessionId <= 0) return

        try {
            equalizer?.release()
            val effect = Equalizer(0, audioSessionId)
            val range = effect.bandLevelRange

            equalizerMinLevel = range[0].toInt()
            equalizerMaxLevel = range[1].toInt()

            equalizerBandLevels.clear()
            equalizerBandFrequencies.clear()

            val prefs = getSharedPreferences("light_music", MODE_PRIVATE)

            for (i in 0 until effect.numberOfBands.toInt()) {
                val level = prefs.getInt("eq_band_$i", 0)
                    .coerceIn(equalizerMinLevel, equalizerMaxLevel)

                equalizerBandLevels.add(level)
                equalizerBandFrequencies.add(effect.getCenterFreq(i.toShort()))
                effect.setBandLevel(i.toShort(), level.toShort())
            }

            equalizerEnabled = prefs.getBoolean("eq_enabled", false)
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
            getSharedPreferences("light_music", MODE_PRIVATE)
                .edit()
                .putBoolean("eq_enabled", enabled)
                .apply()
        } catch (_: Exception) {
            equalizerStatus = "Не удалось изменить настройку"
        }
    }

    private fun setEqualizerBandLevel(index: Int, level: Int) {
        if (index !in equalizerBandLevels.indices) return

        val safeLevel = level.coerceIn(equalizerMinLevel, equalizerMaxLevel)

        try {
            equalizer?.setBandLevel(index.toShort(), safeLevel.toShort())
            equalizerBandLevels[index] = safeLevel

            getSharedPreferences("light_music", MODE_PRIVATE)
                .edit()
                .putInt("eq_band_$index", safeLevel)
                .apply()
        } catch (_: Exception) {
            equalizerStatus = "Не удалось изменить частоту"
        }
    }

    // ========================================================
    // ПЛЕЙЛИСТЫ
    // ========================================================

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
                        item.optString("id", UUID.randomUUID().toString()),
                        item.optString("name", "Мой плейлист"),
                        uris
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
            val songArray = JSONArray()
            playlist.songUris.forEach { songArray.put(it) }

            array.put(
                JSONObject().apply {
                    put("id", playlist.id)
                    put("name", playlist.name)
                    put("songs", songArray)
                }
            )
        }

        getSharedPreferences("light_music", MODE_PRIVATE)
            .edit()
            .putString("playlists", array.toString())
            .apply()
    }

    // ========================================================
    // ЗАГРУЗКА МУЗЫКИ
    // ========================================================

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (
            ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            loadSongsFromMediaStore()
        } else {
            permissionLauncher.launch(permission)
        }
    }

    private fun isVoiceFile(name: String, path: String): Boolean {
        val text = "$name $path".lowercase()
        val words = listOf(
            "recording", "record", "voice", "диктофон",
            "голосовая", "голосовые", "запись", "записи",
            "call recording", "звонок"
        )
        return words.any { it in text }
    }

    private fun loadSongsFromMediaStore() {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val found = mutableListOf<Song>()
                val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

                val projection = arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    MediaStore.Audio.Media.IS_MUSIC
                )

                contentResolver.query(
                    collection,
                    projection,
                    null,
                    null,
                    "${MediaStore.Audio.Media.TITLE} ASC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val pathCol = cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                    val musicCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        val title = cursor.getString(titleCol) ?: "Без названия"
                        val artist = cursor.getString(artistCol)
                            ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: "Неизвестный исполнитель"

                        val album = cursor.getString(albumCol)
                            ?.takeIf { it.isNotBlank() && it != "<unknown>" }
                            ?: "Без альбома"

                        val path = if (pathCol >= 0) {
                            cursor.getString(pathCol) ?: ""
                        } else ""

                        val isMusic = musicCol < 0 || cursor.getInt(musicCol) != 0
                        val voice = isVoiceFile(title, path)
                        val folder = path.trim('/').ifBlank { "Без папки" }

                        found.add(
                            Song(
                                title = title,
                                artist = artist,
                                uri = ContentUris.withAppendedId(collection, id),
                                folder = folder,
                                album = album,
                                voice = voice,
                                other = !isMusic && !voice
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
                    val rootId = DocumentsContract.getTreeDocumentId(treeUri)
                    scanFolder(treeUri, rootId, "", found)
                } catch (_: Exception) {
                    // Папка недоступна.
                }
                found.sortedBy { it.title.lowercase() }
            }

            songs.clear()
            songs.addAll(result)

            if (selectedSong != null && songs.none { it.uri == selectedSong?.uri }) {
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
        parentPath: String,
        result: MutableList<Song>
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            treeUri,
            documentId
        )

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )

        contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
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
                val name = cursor.getString(nameCol) ?: "Без названия"
                val mime = cursor.getString(mimeCol) ?: ""

                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    scanFolder(
                        treeUri,
                        id,
                        if (parentPath.isBlank()) name else "$parentPath/$name",
                        result
                    )
                } else {
                    val extension = name.substringAfterLast('.', "").lowercase()
                    if (
                        mime.startsWith("audio/") ||
                        extension in setOf(
                            "mp3", "m4a", "aac", "flac",
                            "ogg", "wav", "opus", "3gp"
                        )
                    ) {
                        val fileUri = DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            id
                        )
                        val voice = isVoiceFile(name, parentPath)

                        result.add(
                            Song(
                                title = name.substringBeforeLast('.', name),
                                artist = "Локальный файл",
                                uri = fileUri,
                                folder = parentPath.ifBlank { "Без папки" },
                                voice = voice
                            )
                        )
                    }
                }
            }
        }
    }

    private fun resetMusicFolder() {
        getSharedPreferences("light_music", MODE_PRIVATE)
            .edit()
            .remove("music_folder_uri")
            .apply()

        selectedFolder = null
        folderLabel = "Вся музыка"
        requestAudioPermission()
    }

    // ========================================================
    // ПЛЕЕР, ПЕРЕМЕШИВАНИЕ И ПОВТОР
    // ========================================================

    private fun playSong(song: Song, queue: List<Song>) {
        if (queue.isEmpty()) return

        currentQueue.clear()
        currentQueue.addAll(queue)

        val startIndex = queue.indexOfFirst { it.uri == song.uri }.coerceAtLeast(0)

        selectedSong = song
        currentPosition = 0L
        duration = 0L

        player.setMediaItems(
            queue.map { MediaItem.fromUri(it.uri) },
            startIndex,
            0L
        )
        player.shuffleModeEnabled = shuffleEnabled
        player.repeatMode = repeatMode
        player.prepare()
        player.play()
    }

    private fun togglePlayback() {
        if (selectedSong == null) {
            songs.firstOrNull()?.let { playSong(it, songs.toList()) }
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    private fun changeSong(direction: Int) {
        if (player.mediaItemCount == 0) {
            if (songs.isNotEmpty()) playSong(songs.first(), songs.toList())
            return
        }

        if (direction > 0) {
            player.seekToNextMediaItem()
        } else {
            player.seekToPreviousMediaItem()
        }
    }

    private fun toggleShuffle() {
        shuffleEnabled = !shuffleEnabled
        player.shuffleModeEnabled = shuffleEnabled
    }

    private fun cycleRepeat() {
        repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
            Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
        player.repeatMode = repeatMode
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
    val accent = if (darkTheme) Color.White else Color(0xFF222222)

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

    MaterialTheme(colorScheme = colors) {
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

// ============================================================
// СТРЕЛКА НАЗАД
// ============================================================

@Composable
fun BackArrow(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(26.dp)) {
        val middle = size.height / 2f
        val startX = size.width * 0.88f
        val endX = size.width * 0.18f

        drawLine(
            color = color,
            start = Offset(startX, middle),
            end = Offset(endX, middle),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(endX, middle),
            end = Offset(size.width * 0.48f, size.height * 0.20f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(endX, middle),
            end = Offset(size.width * 0.48f, size.height * 0.80f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

// ============================================================
// ЕДИНЫЙ СТИЛЬ ЗНАЧКОВ ПЛЕЕРА
// ============================================================

@Composable
fun PlayerIcon(
    type: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.then(Modifier.size(26.dp))) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.1.dp.toPx()

        fun drawStroke(path: Path) {
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        fun line(path: Path, x1: Float, y1: Float, x2: Float, y2: Float) {
            path.moveTo(x1 * w, y1 * h)
            path.lineTo(x2 * w, y2 * h)
        }

        fun triangle(path: Path, left: Float, right: Float, direction: Int) {
            val top = 0.19f
            val bottom = 0.81f
            val middle = 0.5f

            if (direction > 0) {
                path.moveTo(left * w, top * h)
                path.lineTo(right * w, middle * h)
                path.lineTo(left * w, bottom * h)
            } else {
                path.moveTo(right * w, top * h)
                path.lineTo(left * w, middle * h)
                path.lineTo(right * w, bottom * h)
            }
            path.close()
        }

        when (type) {
            "play" -> {
                val path = Path()
                path.moveTo(0.30f * w, 0.16f * h)
                path.lineTo(0.82f * w, 0.50f * h)
                path.lineTo(0.30f * w, 0.84f * h)
                path.close()
                drawPath(path, color)
            }

            "pause" -> {
                val path = Path()
                path.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0.25f * w,
                        top = 0.18f * h,
                        right = 0.43f * w,
                        bottom = 0.82f * h,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
                    )
                )
                path.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0.57f * w,
                        top = 0.18f * h,
                        right = 0.75f * w,
                        bottom = 0.82f * h,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
                    )
                )
                drawPath(path, color)
            }

            "previous" -> {
                val path = Path()
                line(path, 0.20f, 0.18f, 0.20f, 0.82f)
                drawStroke(path)

                val triangles = Path()
                triangle(triangles, 0.25f, 0.56f, -1)
                triangle(triangles, 0.55f, 0.86f, -1)
                drawPath(triangles, color)
            }

            "next" -> {
                val path = Path()
                line(path, 0.80f, 0.18f, 0.80f, 0.82f)
                drawStroke(path)

                val triangles = Path()
                triangle(triangles, 0.14f, 0.45f, 1)
                triangle(triangles, 0.44f, 0.75f, 1)
                drawPath(triangles, color)
            }

            "shuffle" -> {
                val path = Path()
                line(path, 0.13f, 0.27f, 0.29f, 0.27f)
                line(path, 0.29f, 0.27f, 0.70f, 0.73f)
                line(path, 0.70f, 0.73f, 0.87f, 0.73f)
                line(path, 0.13f, 0.73f, 0.29f, 0.73f)
                line(path, 0.29f, 0.73f, 0.70f, 0.27f)
                line(path, 0.70f, 0.27f, 0.87f, 0.27f)
                line(path, 0.70f, 0.12f, 0.87f, 0.27f)
                line(path, 0.70f, 0.42f, 0.87f, 0.27f)
                line(path, 0.70f, 0.58f, 0.87f, 0.73f)
                line(path, 0.70f, 0.88f, 0.87f, 0.73f)
                drawStroke(path)
            }

            "repeat", "repeat_one", "repeat_off" -> {
                val path = Path()
                line(path, 0.77f, 0.28f, 0.30f, 0.28f)
                line(path, 0.30f, 0.28f, 0.20f, 0.39f)
                line(path, 0.20f, 0.39f, 0.20f, 0.48f)
                line(path, 0.64f, 0.15f, 0.77f, 0.28f)
                line(path, 0.64f, 0.41f, 0.77f, 0.28f)
                line(path, 0.23f, 0.72f, 0.70f, 0.72f)
                line(path, 0.70f, 0.72f, 0.80f, 0.61f)
                line(path, 0.80f, 0.61f, 0.80f, 0.52f)
                line(path, 0.36f, 0.59f, 0.23f, 0.72f)
                line(path, 0.36f, 0.85f, 0.23f, 0.72f)
                drawStroke(path)

                if (type == "repeat_one") {
                    val number = Path()
                    line(number, 0.48f, 0.43f, 0.55f, 0.36f)
                    line(number, 0.55f, 0.36f, 0.55f, 0.61f)
                    drawStroke(number)
                }

                if (type == "repeat_off") {
                    val slash = Path()
                    line(slash, 0.18f, 0.16f, 0.82f, 0.84f)
                    drawStroke(slash)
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
        topBar = {
            TopAppBar(
                title = {
                    Text("Light Music", color = textColor, fontWeight = FontWeight.Bold)
                },
                actions = {
                    TextButton(onClick = onInternet) {
                        Text("Интернет", color = textColor)
                    }
                    TextButton(onClick = onPlaylists) {
                        Text("Плейлисты", color = textColor)
                    }
                    TextButton(onClick = onSettings) {
                        Text("Настройки", color = textColor)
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
                Spacer(Modifier.height(8.dp))
                Text(
                    "СЕЙЧАС ИГРАЕТ",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(10.dp))

                Box(
                    Modifier.fillMaxWidth()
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

@Composable
fun LibraryGroup(
    title: String,
    subtitle: String,
    color: Color,
    secondary: Color,
    surface: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(title, color = color, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = secondary, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun LibraryRow(
    title: String,
    subtitle: String,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(surface, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = textColor, fontWeight = FontWeight.Medium)
            Text(subtitle, color = secondaryText, fontSize = 12.sp)
        }
        Text("›", color = textColor, fontSize = 25.sp)
    }
}

@Composable
fun SongRow(
    song: Song,
    number: Int,
    selectedSong: Song?,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onClick: () -> Unit
) {
    Column {
        Row(
            Modifier.fillMaxWidth()
                .clickable { onClick() }
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$number", color = secondaryText, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    color = textColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(song.artist, color = secondaryText, fontSize = 12.sp, maxLines = 1)
            }
            if (song == selectedSong) {
                Text("♫", color = textColor, fontSize = 20.sp)
            }
        }
        HorizontalDivider(color = surface)
    }
}

// ============================================================
// ЭКРАН INTERNET ARCHIVE
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InternetArchiveScreen(
    songs: List<Song>,
    status: String,
    searching: Boolean,
    savingId: String?,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onSearch: (String) -> Unit,
    onPlay: (Song) -> Unit,
    onSave: (Song) -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("Internet Archive", color = textColor)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        BackArrow(textColor)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Название или исполнитель") },
                singleLine = true
            )

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { onSearch(query.trim()) },
                enabled = query.isNotBlank() && !searching,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (searching) "Поиск..." else "Искать музыку")
            }

            if (status.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(status, color = secondaryText, fontSize = 13.sp)
            }

            Spacer(Modifier.height(12.dp))

            LazyColumn {
                items(songs, key = { it.uri.toString() }) { song ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp)
                            .background(surface, RoundedCornerShape(12.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            song.title,
                            color = textColor,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(Modifier.height(3.dp))

                        Text(
                            song.artist,
                            color = secondaryText,
                            fontSize = 12.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onPlay(song) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Слушать")
                            }

                            if (song.canDownload) {
                                OutlinedButton(
                                    onClick = { onSave(song) },
                                    enabled = savingId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        if (savingId == song.sourceId) {
                                            "Скачиваем..."
                                        } else {
                                            "Сохранить"
                                        }
                                    )
                                }
                            }
                        }

                        Text(
                            if (song.license.isNotBlank()) {
                                "Лицензия: ${song.license}"
                            } else {
                                "Лицензия не указана"
                            },
                            color = secondaryText,
                            fontSize = 10.sp
                        )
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
    updateDownloading: Boolean,
    updateDownloadStatus: String,
    updateDownloadProgress: Float,
    canDownloadUpdate: Boolean,
    onDownloadUpdate: () -> Unit,
    onThemeChange: (Boolean) -> Unit,
    onChooseFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdate: () -> Unit,
    onBack: () -> Unit
) {
    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text("Настройки", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) { BackArrow(textColor) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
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
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Тёмная тема", color = textColor)
                        Text(
                            if (darkTheme) "Включена" else "Выключена",
                            color = secondaryText,
                            fontSize = 12.sp
                        )
                    }
                    Switch(checked = darkTheme, onCheckedChange = onThemeChange)
                }

                Spacer(Modifier.height(24.dp))
                Text("ЦВЕТ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Row(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(22.dp)
                            .background(accent, RoundedCornerShape(50))
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Монохромный", color = textColor)
                }

                Spacer(Modifier.height(24.dp))
                Text("ЗВУК", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = onOpenEqualizer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Открыть эквалайзер")
                }

                Spacer(Modifier.height(24.dp))
                Text("ПАПКА С МУЗЫКОЙ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Источник музыки", color = textColor)
                    Spacer(Modifier.height(4.dp))
                    Text(folderLabel, color = secondaryText, fontSize = 12.sp)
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
                Text("ОБНОВЛЕНИЯ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Light Music", color = textColor, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(updateStatus, color = secondaryText, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))

                    Button(
                        onClick = onCheckUpdates,
                        enabled = !checkingUpdate && !updateDownloading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (checkingUpdate) "Проверяем..."
                            else "Проверить обновления"
                        )
                    }

                    if (updateAvailable) {
                        if (canDownloadUpdate) {
                            Button(
                                onClick = onDownloadUpdate,
                                enabled = !updateDownloading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (updateDownloading) "Загружаем APK..."
                                    else "Скачать и установить обновление"
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onOpenUpdate,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Открыть страницу релиза")
                        }
                    }

                    if (updateDownloading) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = updateDownloadProgress,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (updateDownloadStatus.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            updateDownloadStatus,
                            color = secondaryText,
                            fontSize = 12.sp
                        )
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
// ЭКВАЛАЙЗЕР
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
    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)
    val textColor = if (darkTheme) Color.White else Color(0xFF171717)
    val secondaryText = if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text("Эквалайзер", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) { BackArrow(textColor) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp)
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Состояние", color = textColor, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text(status, color = secondaryText, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Эквалайзер", color = textColor, modifier = Modifier.weight(1f))
                        Switch(
                            checked = enabled,
                            onCheckedChange = onEnabledChange,
                            enabled = available
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text("ЧАСТОТЫ", color = secondaryText, fontSize = 11.sp)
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
                    val frequency = frequencies.getOrNull(index) ?: 0
                    val label = if (frequency >= 1_000_000) {
                        "${frequency / 1_000_000} кГц"
                    } else {
                        "${frequency / 1000} Гц"
                    }

                    Column(
                        Modifier.fillMaxWidth()
                            .background(surface, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, color = textColor, fontWeight = FontWeight.Medium)
                            Text("%.1f дБ".format(level / 100f), color = secondaryText)
                        }

                        Slider(
                            value = level.toFloat(),
                            onValueChange = { onBandChange(index, it.toInt()) },
                            valueRange = minLevel.toFloat()..maxLevel.toFloat(),
                            enabled = enabled,
                            colors = SliderDefaults.colors(
                                thumbColor = textColor,
                                activeTrackColor = textColor,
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
// ПРОВЕРКА ОБНОВЛЕНИЙ GITHUB
// ============================================================

suspend fun fetchLatestUpdate(context: Context): UpdateInfo =
    withContext(Dispatchers.IO) {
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

            val response = connection.inputStream.bufferedReader().use {
                it.readText()
            }

            val json = JSONObject(response)
            val latestVersion = json.getString("tag_name").removePrefix("v")
            val releaseUrl = json.getString("html_url")

            val installedVersion = context.packageManager
                .getPackageInfo(context.packageName, 0)
                .versionName ?: "0.2.0"

            val available = compareVersions(latestVersion, installedVersion) > 0

            var apkUrl = ""
            var apkSize = 0L
            var apkDigest = ""

            if (available) {
                val assets = json.optJSONArray("assets") ?: JSONArray()

                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)

                    if (asset.optString("name") == "app-release.apk") {
                        apkUrl = asset.optString("browser_download_url")
                        apkSize = asset.optLong("size", 0L)
                        apkDigest = asset.optString("digest", "")
                        break
                    }
                }
            }

            UpdateInfo(
                available = available,
                version = latestVersion,
                releaseUrl = releaseUrl,
                apkUrl = apkUrl,
                apkSize = apkSize,
                apkDigest = apkDigest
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
    return "%d:%02d".format(totalSeconds / 60, totalSeconds % 60)
}
