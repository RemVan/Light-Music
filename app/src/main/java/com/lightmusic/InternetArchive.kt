package com.lightmusic

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class InternetArchiveTrack(
    val identifier: String,
    val title: String,
    val artist: String,
    val fileName: String,
    val streamUrl: String,
    val downloadUrl: String?,
    val license: String,
    val canDownload: Boolean
)

object InternetArchive {

    private const val BASE_URL = "https://archive.org"

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    private suspend fun getText(url: String): String =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 20000
                connection.requestMethod = "GET"
                connection.setRequestProperty(
                    "User-Agent",
                    "LightMusic/1.0 (Android)"
                )
                connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

    suspend fun search(query: String): List<InternetArchiveTrack> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isEmpty()) return@withContext emptyList()

            val searchUrl = "$BASE_URL/advancedsearch.php" +
                "?q=${encode("($cleanQuery) AND mediatype:audio")}" +
                "&fl%5B%5D=identifier" +
                "&fl%5B%5D=title" +
                "&fl%5B%5D=creator" +
                "&rows=30&page=1&output=json"

            val searchJson = JSONObject(getText(searchUrl))
            val docs = searchJson
                .optJSONObject("response")
                ?.optJSONArray("docs")
                ?: return@withContext emptyList()

            val results = mutableListOf<InternetArchiveTrack>()

            for (i in 0 until docs.length()) {
                val item = docs.optJSONObject(i) ?: continue
                val identifier = item.optString("identifier")
                if (identifier.isBlank()) continue

                try {
                    val track = loadTrack(
                        identifier = identifier,
                        fallbackTitle = item.optString("title", identifier),
                        fallbackArtist = item.optString("creator", "Неизвестный исполнитель")
                    )
                    if (track != null) results.add(track)
                } catch (_: Exception) {
                    // Пропускаем недоступные или неподходящие записи.
                }
            }

            results
        }

    private suspend fun loadTrack(
        identifier: String,
        fallbackTitle: String,
        fallbackArtist: String
    ): InternetArchiveTrack? {
        val metadataUrl = "$BASE_URL/metadata/${encode(identifier)}"
        val root = JSONObject(getText(metadataUrl))
        val metadata = root.optJSONObject("metadata") ?: JSONObject()
        val files = root.optJSONArray("files") ?: return null

        val audioExtensions = listOf(
            ".mp3", ".m4a", ".ogg", ".oga", ".opus", ".flac", ".wav"
        )

        val candidates = mutableListOf<JSONObject>()

        for (i in 0 until files.length()) {
            val file = files.optJSONObject(i) ?: continue
            val name = file.optString("name")
            val lower = name.lowercase(Locale.ROOT)

            if (audioExtensions.any { lower.endsWith(it) } &&
                file.optString("source") != "metadata"
            ) {
                candidates.add(file)
            }
        }

        val selected = candidates.firstOrNull {
            it.optString("name").lowercase(Locale.ROOT).endsWith(".mp3")
        } ?: candidates.firstOrNull() ?: return null

        val fileName = selected.optString("name")
        if (fileName.isBlank()) return null

        val encodedPath = fileName.split("/")
            .joinToString("/") { encode(it) }

        val mediaUrl = "$BASE_URL/download/${encode(identifier)}/$encodedPath"

        val licenseUrl = metadata.optString("licenseurl")
            .ifBlank { metadata.optString("license") }

        val rightsText = metadata.optString("rights")
        val licenseResult = recognizeLicense(licenseUrl, rightsText)

        return InternetArchiveTrack(
            identifier = identifier,
            title = metadata.optString("title").ifBlank { fallbackTitle },
            artist = metadata.optString("creator").ifBlank { fallbackArtist },
            fileName = fileName.substringAfterLast('/'),
            streamUrl = mediaUrl,
            downloadUrl = if (licenseResult.first) mediaUrl else null,
            license = licenseResult.second,
            canDownload = licenseResult.first
        )
    }

    /**
     * Разрешаем сохранение только при явном указании известной лицензии.
     * Если права указаны неоднозначно или отсутствуют — сохранение запрещено.
     */
    private fun recognizeLicense(
        licenseUrl: String,
        rightsText: String
    ): Pair<Boolean, String> {
        val normalized = licenseUrl.trim()
            .lowercase(Locale.ROOT)
            .removeSuffix("/")

        val rights = rightsText.trim()

        if (
            normalized.contains("creativecommons.org/publicdomain/zero/") ||
            normalized.contains("creativecommons.org/publicdomain/mark/")
        ) {
            return true to "Public Domain / CC0"
        }

        val knownCcLicense = Regex(
            """^https?://creativecommons\.org/licenses/(by|by-sa|by-nc|by-nc-sa|by-nd|by-nc-nd)/([1-4]\.0|2\.0|2\.5|3\.0)$"""
        )

        if (knownCcLicense.matches(normalized)) {
            val shortName = normalized
                .substringAfter("/licenses/")
                .replace("/", " ")
                .uppercase(Locale.ROOT)

            return true to "Creative Commons $shortName"
        }

        if (rights.contains("public domain", ignoreCase = true) &&
            (rights.contains("public domain mark", ignoreCase = true) ||
             rights.contains("CC0", ignoreCase = true))
        ) {
            return true to "Public Domain / CC0"
        }

        return false to if (rights.isNotBlank()) {
            "Права не подтверждены: $rights"
        } else {
            "Лицензия не указана"
        }
    }

    suspend fun download(
        context: Context,
        track: InternetArchiveTrack
    ): Uri = withContext(Dispatchers.IO) {
        require(track.canDownload && !track.downloadUrl.isNullOrBlank()) {
            "Для этой записи не подтверждено разрешение на скачивание."
        }

        val safeName = track.fileName
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .ifBlank { "audio_${track.identifier}.mp3" }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType(safeName))
                put(
                    MediaStore.Audio.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MUSIC}/Light Music"
                )
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: error("Не удалось создать файл в медиатеке.")

            try {
                resolver.openOutputStream(uri)?.use { output ->
                    downloadToOutput(track.downloadUrl, output)
                } ?: error("Не удалось открыть файл для записи.")

                val finish = ContentValues().apply {
                    put(MediaStore.Audio.Media.IS_PENDING, 0)
                }
                resolver.update(uri, finish, null, null)
                uri
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        } else {
            val musicDir = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                ?: error("Папка для сохранения недоступна.")

            val folder = File(musicDir, "Light Music")
            if (!folder.exists() && !folder.mkdirs()) {
                error("Не удалось создать папку для музыки.")
            }

            val file = File(folder, safeName)
            file.outputStream().use { output ->
                downloadToOutput(track.downloadUrl, output)
            }

            MediaScannerConnection.scanFile(
                context,
                arrayOf(file.absolutePath),
                arrayOf(mimeType(safeName)),
                null
            )

            Uri.fromFile(file)
        }
    }

    private fun downloadToOutput(
        url: String,
        output: java.io.OutputStream
    ) {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "LightMusic/1.0 (Android)")
            connection.connect()

            if (connection.responseCode !in 200..299) {
                error("Сервер вернул ошибку: ${connection.responseCode}")
            }

            BufferedInputStream(connection.inputStream).use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.flush()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun mimeType(fileName: String): String =
        when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "ogg", "oga" -> "audio/ogg"
            "opus" -> "audio/opus"
            "flac" -> "audio/flac"
            "wav" -> "audio/wav"
            else -> "audio/*"
        }
}

@Composable
fun InternetArchiveScreen(
    onBack: () -> Unit,
    onPlay: (InternetArchiveTrack) -> Unit,
    onSave: suspend (InternetArchiveTrack) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<InternetArchiveTrack>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var savingId by remember { mutableStateOf<String?>(null) }
    var playingId by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            TextButton(onClick = onBack) {
                Text("← Назад")
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Интернет-музыка",
                style = MaterialTheme.typography.titleLarge
            )
        }

        Spacer(Modifier.height(12.dp))

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Название или исполнитель") },
            trailingIcon = {
                Icon(Icons.Default.Search, contentDescription = "Поиск")
            }
        )

        Spacer(Modifier.height(8.dp))

        Button(
            onClick = {
                scope.launch {
                    isSearching = true
                    errorMessage = null
                    tracks = emptyList()

                    try {
                        tracks = InternetArchive.search(query)
                        if (tracks.isEmpty()) {
                            errorMessage = "Ничего не найдено."
                        }
                    } catch (e: Exception) {
                        errorMessage = e.message ?: "Не удалось выполнить поиск."
                    } finally {
                        isSearching = false
                    }
                }
            },
            enabled = query.isNotBlank() && !isSearching,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isSearching) "Поиск…" else "Найти музыку")
        }

        errorMessage?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        if (isSearching) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            )
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(tracks, key = { it.identifier }) { track ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            text = track.artist,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(Modifier.height(4.dp))

                        Text(
                            text = track.license,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    playingId = track.identifier
                                    onPlay(track)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Слушать")
                            }

                            if (track.canDownload) {
                                Button(
                                    onClick = {
                                        scope.launch {
                                            savingId = track.identifier
                                            try {
                                                onSave(track)
                                            } catch (e: Exception) {
                                                errorMessage =
                                                    e.message ?: "Не удалось сохранить файл."
                                            } finally {
                                                savingId = null
                                            }
                                        }
                                    },
                                    enabled = savingId != track.identifier,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (savingId == track.identifier) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                    } else {
                                        Icon(
                                            Icons.Default.Download,
                                            contentDescription = null
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        if (savingId == track.identifier) {
                                            "Сохранение…"
                                        } else {
                                            "Сохранить"
                                        }
                                    )
                                }
                            } else {
                                Text(
                                    "Скачивание недоступно",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
