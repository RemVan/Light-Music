package com.lightmusic

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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

    private const val BASE = "https://archive.org"

    private fun request(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = "GET"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.setRequestProperty("User-Agent", "LightMusic-Android")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Ошибка сервера: HTTP ${connection.responseCode}")
            }

            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, "UTF-8")

    suspend fun search(query: String): List<InternetArchiveTrack> =
        withContext(Dispatchers.IO) {
            val cleanQuery = query.trim()
            if (cleanQuery.isBlank()) return@withContext emptyList()

            val searchUrl =
                "$BASE/advancedsearch.php?q=${encode(cleanQuery)}" +
                "&fl[]=identifier,title,creator,mediatype" +
                "&rows=20&page=1&output=json"

            val response = JSONObject(request(searchUrl))
            val docs = response
                .optJSONObject("response")
                ?.optJSONArray("docs")
                ?: return@withContext emptyList()

            val result = mutableListOf<InternetArchiveTrack>()

            for (i in 0 until docs.length()) {
                val item = docs.optJSONObject(i) ?: continue
                val identifier = item.optString("identifier")
                if (identifier.isBlank()) continue

                try {
                    val track = loadTrack(
                        identifier = identifier,
                        title = item.optString("title", "Без названия"),
                        artist = item.optString("creator", "Неизвестный исполнитель")
                    )
                    if (track != null) result.add(track)
                } catch (_: Exception) {
                    // Пропускаем недоступные или неподходящие записи.
                }
            }

            result
        }

    private fun loadTrack(
        identifier: String,
        title: String,
        artist: String
    ): InternetArchiveTrack? {
        val metadata = JSONObject(
            request("$BASE/metadata/${encode(identifier)}")
        )

        val meta = metadata.optJSONObject("metadata") ?: JSONObject()
        val files = metadata.optJSONArray("files") ?: return null

        val licenseUrl = meta.optString("licenseurl")
            .ifBlank { meta.optString("license") }
            .trim()

        val license = recognizeLicense(licenseUrl)
        val allowed = license != null

        val candidates = mutableListOf<Pair<String, Long>>()

        for (i in 0 until files.length()) {
            val file = files.optJSONObject(i) ?: continue
            val name = file.optString("name")
            val source = file.optString("source")

            if (source == "original" && isAudioFile(name)) {
                candidates.add(
                    name to file.optLong("size", Long.MAX_VALUE)
                )
            }
        }

        val selected = candidates
            .sortedBy { it.second }
            .firstOrNull()
            ?: return null

        val encodedFile = selected.first
            .split("/")
            .joinToString("/") { encode(it) }

        val url = "$BASE/download/${encode(identifier)}/$encodedFile"

        return InternetArchiveTrack(
            identifier = identifier,
            title = title,
            artist = artist,
            fileName = selected.first,
            streamUrl = url,
            downloadUrl = if (allowed) url else null,
            license = license ?: "Лицензия не подтверждена",
            canDownload = allowed
        )
    }

    private fun isAudioFile(name: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension in setOf(
            "mp3", "m4a", "aac", "flac",
            "ogg", "wav", "opus"
        )
    }

    private fun recognizeLicense(value: String): String? {
        val license = value.lowercase()

        if (
            license.contains("creativecommons.org/publicdomain") ||
            license.contains("creativecommons.org/licenses/zero") ||
            license.contains("publicdomain")
        ) {
            return "Public Domain / CC0"
        }

        if (license.contains("creativecommons.org/licenses/")) {
            val known = listOf(
                "by-nc-nd", "by-nc-sa", "by-nc",
                "by-nd", "by-sa", "by"
            )

            val type = known.firstOrNull { license.contains("/$it/") }
                ?: return null

            return "Creative Commons ${type.uppercase()}"
        }

        return null
    }

    suspend fun download(
        context: Context,
        track: InternetArchiveTrack
    ): Uri = withContext(Dispatchers.IO) {
        val url = track.downloadUrl
            ?: throw IllegalStateException("Скачивание не разрешено лицензией")

        val safeName = track.fileName
            .substringAfterLast('/')
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "audio_${track.identifier}.mp3" }

        val connection = URL(url).openConnection() as HttpURLConnection

        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "LightMusic-Android")

            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Ошибка загрузки: HTTP ${connection.responseCode}")
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType(safeName))
                    put(
                        MediaStore.Audio.Media.RELATIVE_PATH,
                        "${Environment.DIRECTORY_MUSIC}/Light Music"
                    )
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }

                val resolver = context.contentResolver
                val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                val uri = resolver.insert(collection, values)
                    ?: throw IllegalStateException("Не удалось создать музыкальный файл")

                try {
                    resolver.openOutputStream(uri)?.use { output ->
                        connection.inputStream.use { input ->
                            input.copyTo(output)
                        }
                    } ?: throw IllegalStateException("Не удалось записать файл")

                    val finished = ContentValues().apply {
                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, finished, null, null)

                    uri
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            } else {
                val directory = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_MUSIC),
                    "Light Music"
                )
                if (!directory.exists()) directory.mkdirs()

                val file = File(directory, safeName)
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }

                Uri.fromFile(file)
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun mimeType(name: String): String =
        when (name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            else -> "application/octet-stream"
        }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InternetArchiveScreen(
    darkTheme: Boolean,
    onBack: () -> Unit,
    onPlay: (InternetArchiveTrack) -> Unit,
    onSave: (InternetArchiveTrack) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<InternetArchiveTrack>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Найди музыку в Internet Archive") }
    var savingId by remember { mutableStateOf<String?>(null) }

    val textColor = if (darkTheme) Color.White else Color(0xFF171717)
    val secondary = if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)
    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text("Интернет-музыка", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        BackArrow(textColor)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = background
                )
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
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
                onClick = {
                    scope.launch {
                        loading = true
                        status = "Ищем музыку..."
                        results = emptyList()

                        try {
                            results = InternetArchive.search(query)
                            status = if (results.isEmpty()) {
                                "Подходящие аудиозаписи не найдены"
                            } else {
                                "Найдено записей: ${results.size}"
                            }
                        } catch (e: Exception) {
                            status = "Ошибка поиска: ${e.message ?: "нет соединения"}"
                        }

                        loading = false
                    }
                },
                enabled = query.isNotBlank() && !loading,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (loading) "Поиск..." else "Найти")
            }

            Spacer(Modifier.height(8.dp))
            Text(status, color = secondary, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(results, key = { it.identifier }) { track ->
                    Column(
                        Modifier.fillMaxWidth()
                            .background(surface, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            track.title,
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            track.artist,
                            color = secondary,
                            fontSize = 12.sp
                        )

                        Spacer(Modifier.height(6.dp))

                        Text(
                            track.license,
                            color = secondary,
                            fontSize = 11.sp
                        )

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { onPlay(track) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Слушать")
                            }

                            OutlinedButton(
                                onClick = {
                                    if (track.canDownload && savingId == null) {
                                        savingId = track.identifier
                                        scope.launch {
                                            try {
                                                onSave(track)
                                            } finally {
                                                savingId = null
                                            }
                                        }
                                    }
                                },
                                enabled = track.canDownload &&
                                    savingId == null
                            ) {
                                Text(
                                    if (savingId == track.identifier) "..." else "Сохранить"
                                )
                            }
                        }

                        if (!track.canDownload) {
                            Text(
                                "Скачивание недоступно: права не подтверждены",
                                color = secondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
