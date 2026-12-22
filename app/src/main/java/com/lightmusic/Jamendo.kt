package com.lightmusic

import android.net.Uri
import com.lightmusic.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object Jamendo {

    val enabled: Boolean get() = BuildConfig.JAMENDO_CLIENT_ID.isNotBlank()

    suspend fun search(query: String): List<Song> = withContext(Dispatchers.IO) {
        val url = "https://api.jamendo.com/v3.0/tracks/" +
            "?client_id=${BuildConfig.JAMENDO_CLIENT_ID.trim()}" +
            "&format=json&limit=40&audioformat=mp32" +
            "&search=" + URLEncoder.encode(query.trim(), "UTF-8")

        val connection = URL(url).openConnection() as HttpURLConnection
        val json = try {
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }

        // Jamendo сообщает об ошибках внутри ответа
        val headers = json.getJSONObject("headers")
        check(headers.optString("status") == "success") { headers.optString("error_message") }

        val results = json.getJSONArray("results")
        (0 until results.length()).mapNotNull { i ->
            val track = results.getJSONObject(i)
            val audio = track.optString("audio")
            if (audio.isBlank()) return@mapNotNull null

            val download = track.optString("audiodownload")
            val license = track.optString("license_ccurl")

            Song(
                title = track.optString("name"),
                artist = track.optString("artist_name"),
                uri = Uri.parse(audio),
                folder = "Jamendo",
                album = track.optString("album_name"),
                sourceId = "jamendo-" + track.optString("id"),
                canDownload = track.optBoolean("audiodownload_allowed") &&
                    download.isNotBlank() && InternetArchive.isLicenseAllowed(license),
                downloadUrl = download,
                license = license
            )
        }
    }
}
