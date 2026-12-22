@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lightmusic

import com.lightmusic.model.Song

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

internal fun MainActivity.requestAudioPermission() {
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

internal fun MainActivity.isVoiceFile(name: String, path: String): Boolean {
    val text = "$name $path".lowercase()
    val words = listOf(
        "recording", "record", "voice", "диктофон",
        "голосовая", "голосовые", "запись", "записи",
        "call recording", "звонок"
    )
    return words.any { it in text }
}

internal fun MainActivity.loadSongsFromMediaStore() {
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

internal fun MainActivity.loadSongsFromFolder(treeUri: Uri) {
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

        if (selectedSong?.uri?.scheme == "content" && songs.none { it.uri == selectedSong?.uri }) {
            player.stop()
            selectedSong = null
            isPlaying = false
            currentPosition = 0L
            duration = 0L
            currentQueue.clear()
        }
    }
}

internal fun MainActivity.scanFolder(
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

internal fun MainActivity.resetMusicFolder() {
    getSharedPreferences("light_music", Context.MODE_PRIVATE)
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
