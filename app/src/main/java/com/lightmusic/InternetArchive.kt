package com.lightmusic

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.lightmusic.model.Song
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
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

    suspend fun search(query: String): List<Song> = withContext(Dispatchers.IO) {
        // убираем спецсимволы поискового синтаксиса
        val words = query.replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .trim().lowercase().replace(Regex("\\s+"), " ")
        require(words.isNotBlank()) { "Введите название или исполнителя" }

        fun find(condition: String): JSONArray {
            val q = URLEncoder.encode(
                "$condition AND mediatype:audio AND NOT collection:" +
                    "(librivoxaudio OR podcasts OR audio_bookspoetry OR radioprograms)",
                "UTF-8"
            )
            val url = "https://archive.org/advancedsearch.php?q=$q" +
                "&fl[]=identifier,title,creator&sort[]=downloads+desc&rows=20&output=json"
            return JSONObject(requestText(url))
                .getJSONObject("response").getJSONArray("docs")
        }

        // Сначала точный поиск по названию и автору, затем по всем полям
        var docs = find("(title:($words) OR creator:($words))")
        if (docs.length() == 0) docs = find("($words)")

        val limit = Semaphore(6)
        coroutineScope {
            (0 until docs.length()).map { i ->
                async {
                    limit.withPermit {
                        try {
                            loadTracks(docs.getJSONObject(i))
                        } catch (_: Exception) {
                            emptyList<Song>()
                        }
                    }
                }
            }.awaitAll().flatten().sortedByDescending { song ->
                val text = "${song.artist} ${song.title}".lowercase()
                words.split(" ").count { it in text }
            }
        }
    }

    // До 5 треков из одной записи: сначала MP3, иначе оригиналы
    private fun loadTracks(doc: JSONObject): List<Song> {
        val id = doc.optString("identifier")
        if (id.isBlank()) return emptyList()

        val json = JSONObject(requestText("https://archive.org/metadata/$id"))
        val license = json.optJSONObject("metadata")?.optString("licenseurl").orEmpty()
        val array = json.optJSONArray("files") ?: return emptyList()
        val files = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            .filter { it.optString("private") != "true" }

        fun ext(file: JSONObject) =
            file.optString("name").substringAfterLast('.', "").lowercase()

        val chosen = files.filter { ext(it) == "mp3" }.ifEmpty {
            files.filter { ext(it) in audioExtensions && it.optString("source") == "original" }
        }.take(5)

        val creator = when (val value = doc.opt("creator")) {
            is JSONArray -> (0 until value.length()).joinToString { value.optString(it) }
            else -> value?.toString().orEmpty()
        }.ifBlank { "Internet Archive" }

        return chosen.map { file ->
            val name = file.optString("name")
            val mediaUrl = "https://archive.org/download/$id/" + Uri.encode(name, "/")
            val title = file.optString("title").ifBlank {
                name.substringAfterLast('/').substringBeforeLast('.')
            }
            Song(
                title = title,
                artist = creator,
                uri = Uri.parse(mediaUrl),
                folder = "Internet Archive",
                album = doc.optString("title").ifBlank { "Internet Archive" },
                sourceId = id,
                canDownload = isLicenseAllowed(license),
                downloadUrl = mediaUrl,
                license = license
            )
        }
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
