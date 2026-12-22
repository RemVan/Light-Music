@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lightmusic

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

internal fun MainActivity.loadPlaylists() {
    val saved = getSharedPreferences(
        "light_music",
        Context.MODE_PRIVATE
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

internal fun MainActivity.savePlaylists() {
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

    getSharedPreferences("light_music", Context.MODE_PRIVATE)
        .edit()
        .putString("playlists", array.toString())
        .apply()
}

// ========================================================
// ЗАГРУЗКА МУЗЫКИ
// ========================================================
