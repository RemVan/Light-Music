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

internal fun MainActivity.attachEqualizer(audioSessionId: Int) {
    if (audioSessionId <= 0) return

    try {
        equalizer?.release()
        val effect = Equalizer(0, audioSessionId)
        val range = effect.bandLevelRange

        equalizerMinLevel = range[0].toInt()
        equalizerMaxLevel = range[1].toInt()

        equalizerBandLevels.clear()
        equalizerBandFrequencies.clear()

        val prefs = getSharedPreferences("light_music", Context.MODE_PRIVATE)

        for (i in 0 until effect.numberOfBands.toInt()) {
            val level = prefs.getInt("eq_band_$i", 0)
                .coerceIn(equalizerMinLevel, equalizerMaxLevel)

            equalizerBandLevels.add(level)
            equalizerBandFrequencies.add(effect.getCenterFreq(i.toShort()))
            effect.setBandLevel(i.toShort(), level.toShort())
        }

        equalizerEnabled = prefs.getBoolean("eq_enabled", false)
        effect.enabled = equalizerEnabled

        equalizer = effect
        equalizerAvailable = true
        equalizerStatus = "Эквалайзер доступен"
    } catch (_: Exception) {
        equalizer?.release()
        equalizer = null
        equalizerAvailable = false
        equalizerEnabled = false
        equalizerBandLevels.clear()
        equalizerBandFrequencies.clear()
        equalizerStatus = "Эквалайзер недоступен на устройстве"
    }
}

internal fun MainActivity.changeEqualizerEnabled(enabled: Boolean) {
    try {
        equalizer?.enabled = enabled
        equalizerEnabled = enabled
        getSharedPreferences("light_music", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("eq_enabled", enabled)
            .apply()
    } catch (_: Exception) {
        equalizerStatus = "Не удалось изменить настройку"
    }
}

internal fun MainActivity.setEqualizerBandLevel(index: Int, level: Int) {
    if (index !in equalizerBandLevels.indices) return

    val safeLevel = level.coerceIn(equalizerMinLevel, equalizerMaxLevel)

    try {
        equalizer?.setBandLevel(index.toShort(), safeLevel.toShort())
        equalizerBandLevels[index] = safeLevel

        getSharedPreferences("light_music", Context.MODE_PRIVATE)
            .edit()
            .putInt("eq_band_$index", safeLevel)
            .apply()
    } catch (_: Exception) {
        equalizerStatus = "Не удалось изменить частоту"
    }
}

// ========================================================
// ПЛЕЙЛИСТЫ
// ========================================================
