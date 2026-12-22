package com.lightmusic

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.lightmusic.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object InternetArchive {

    private val audioExtensions = setOf(
        "mp3", "m4a", "aac", "flac",
        "ogg", "opus", "wav"
    )

    fun isLicenseAllowed(license: String): Boolean {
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

        return allowedMarkers.any(value::contains)
    }

    suspend fun search(query: String): List<Song> =
        withContext(Dispatchers.IO) {
            require(query.isNotBlank()) {
                "Введите название или исполнителя"
            }

            val encodedQuery = URLEncoder.encode(
                "$query AND mediatype:audio",
                "UTF-8"
            )

            val searchUrl =
                "https://archive.org/advancedsearch.php" +
                    "?q=$encodedQuery" +
                    "&fl[]=identifier,title,creator" +
                    "&rows=20&page=1&output=json"

            val response = requestText(searchUrl)

            val docs = JSONObject(response)
                .getJSONObject("response")
                .getJSONArray("docs")

            val found = mutableListOf<Song>()

            for (i in 0 until docs.length()) {
                val doc = docs.getJSONObject(i)
                val identifier = doc.optString("identifier")

                if (identifier.isBlank()) continue

                try {
                    val metadataText = requestText(
                        "https://archive.org/metadata/$identifier"
                    )

                    val metadataJson = JSONObject(metadataText)
                    val metadata = metadataJson.optJSONObject("metadata")
                        ?: continue

                    val license = metadata.optString("licenseurl")
                    val files = metadataJson.optJSONArray("files")
                        ?: continue

                    var selectedFile: String? = null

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
                            selectedFile = name
                            break
                        }
                    }

                    val fileName = selectedFile ?: continue

                    val mediaUrl =
                        "https://archive.org/download/$identifier/" +
                            Uri.encode(fileName)

                    val title = doc.optString("title")
                        .ifBlank {
                            fileName.substringBeforeLast('.')
                        }

                    val artist = doc.optString("creator")
                        .ifBlank { "Internet Archive" }

                    found.add(
                        Song(
                            title = title,
                            artist = artist,
                            uri = Uri.parse(mediaUrl),
                            folder = "Internet Archive",
                            album = "Internet Archive",
                            sourceId = identifier,
                            canDownload = isLicenseAllowed(license),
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

    suspend fun save(
        context: Context,
        song: Song
    ): Song = withContext(Dispatchers.IO) {

        val identifier = song.sourceId
            ?: throw IllegalStateException("Не найден ID записи")

        val downloadUrl = song.downloadUrl
            ?: throw IllegalStateException("Не найдена ссылка на файл")

        if (!song.canDownload || !isLicenseAllowed(song.license)) {
            throw IllegalStateException(
                "Для этой записи не подтверждены условия свободного скачивания"
            )
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            throw IllegalStateException(
                "Сохранение в общую папку Music поддерживается на Android 10 и новее"
            )
        }

        val connection = URL(downloadUrl)
            .openConnection() as HttpURLConnection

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
                    if (it in audioExtensions) it else "mp3"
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

            val destination = context.contentResolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: throw IllegalStateException(
                "Не удалось создать файл"
            )

            try {
                context.contentResolver
                    .openOutputStream(destination)
                    ?.use { output ->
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

                context.contentResolver.update(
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
                context.contentResolver.delete(destination, null, null)
                throw e
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun requestText(url: String): String {
        val connection = URL(url)
            .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty(
                "User-Agent",
                "LightMusic-Android"
            )

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException(
                    "Ошибка Internet Archive: HTTP ${connection.responseCode}"
                )
            }

            return connection.inputStream.bufferedReader().use {
                it.readText()
            }
        } finally {
            connection.disconnect()
        }
    }
}
