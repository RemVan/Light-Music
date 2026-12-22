@file:OptIn(androidx.media3.common.util.UnstableApi::class)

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

// ========================================================
// INTERNET ARCHIVE
// ========================================================

internal fun MainActivity.internetLicenseAllowed(license: String): Boolean {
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

internal suspend fun MainActivity.searchInternetArchive(query: String) {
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

internal suspend fun MainActivity.saveInternetSong(song: Song) {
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
