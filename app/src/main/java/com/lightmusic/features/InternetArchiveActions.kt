@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lightmusic

import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope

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

// ========================================================
// INTERNET ARCHIVE
// ========================================================

internal suspend fun MainActivity.searchInternetArchive(query: String) {
    if (query.isBlank() || internetSearching) return

    internetSearching = true
    internetSearchStatus = "Ищем музыку..."
    internetResults = emptyList()

    try {
        // Оба источника опрашиваются одновременно; сбой одного не мешает другому
        val (jamendo, archive) = supervisorScope {
            val first = async { if (Jamendo.enabled) Jamendo.search(query) else emptyList() }
            val second = async { InternetArchive.search(query) }
            runCatching { first.await() } to runCatching { second.await() }
        }

        internetResults = (jamendo.getOrDefault(emptyList()) +
            archive.getOrDefault(emptyList())).distinctBy { it.uri }

        val failed = listOfNotNull(
            jamendo.exceptionOrNull()?.let { "Jamendo (${it.message})" },
            "Internet Archive".takeIf { archive.isFailure }
        )
        internetSearchStatus = (if (internetResults.isEmpty()) {
            "Ничего не найдено"
        } else {
            "Найдено треков: ${internetResults.size}"
        }) + if (failed.isEmpty()) "" else ". Не отвечает: ${failed.joinToString()}"
    } catch (e: Exception) {
        internetSearchStatus = "Ошибка поиска: ${e.message ?: "проверь подключение"}"
    } finally {
        internetSearching = false
    }
}

internal suspend fun MainActivity.saveInternetSong(song: Song) {
    if (internetSavingId != null) return

    internetSavingId = song.uri.toString()
    internetSearchStatus = "Скачиваем: ${song.title}"

    try {
        songs.add(InternetArchive.save(this, song))
        internetSearchStatus = "Сохранено в Music/Light Music: ${song.title}"
    } catch (e: Exception) {
        internetSearchStatus = "Ошибка сохранения: ${e.message ?: "неизвестная ошибка"}"
    } finally {
        internetSavingId = null
    }
}
