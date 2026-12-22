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
import androidx.media3.common.MediaMetadata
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

internal fun MainActivity.playSong(song: Song, queue: List<Song>) {
    if (queue.isEmpty()) return

    currentQueue.clear()
    currentQueue.addAll(queue)

    val startIndex = queue.indexOfFirst { it.uri == song.uri }.coerceAtLeast(0)

    selectedSong = song
    currentPosition = 0L
    duration = 0L

    player.setMediaItems(
        queue.map {
            MediaItem.Builder()
                .setMediaId(it.uri.toString())
                .setUri(it.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder().setTitle(it.title).setArtist(it.artist).build()
                )
                .build()
        },
        startIndex,
        0L
    )
    player.shuffleModeEnabled = shuffleEnabled
    player.repeatMode = repeatMode
    player.prepare()
    player.play()
}

internal fun MainActivity.togglePlayback() {
    if (selectedSong == null) {
        songs.firstOrNull()?.let { playSong(it, songs.toList()) }
    } else if (player.isPlaying) {
        player.pause()
    } else {
        player.play()
    }
}

internal fun MainActivity.changeSong(direction: Int) {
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

internal fun MainActivity.toggleShuffle() {
    shuffleEnabled = !shuffleEnabled
    player.shuffleModeEnabled = shuffleEnabled
}

internal fun MainActivity.cycleRepeat() {
    repeatMode = when (repeatMode) {
        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ONE
        Player.REPEAT_MODE_ONE -> Player.REPEAT_MODE_ALL
        else -> Player.REPEAT_MODE_OFF
    }
    player.repeatMode = repeatMode
}
