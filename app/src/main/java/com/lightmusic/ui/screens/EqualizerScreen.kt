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

// ============================================================
// ЭКВАЛАЙЗЕР
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerScreen(
    darkTheme: Boolean,
    available: Boolean,
    enabled: Boolean,
    status: String,
    minLevel: Int,
    maxLevel: Int,
    levels: List<Int>,
    frequencies: List<Int>,
    onEnabledChange: (Boolean) -> Unit,
    onBandChange: (Int, Int) -> Unit,
    onBack: () -> Unit
) {
    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)
    val textColor = if (darkTheme) Color.White else Color(0xFF171717)
    val secondaryText = if (darkTheme) Color(0xFFAAAAAA) else Color(0xFF777777)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text("Эквалайзер", color = textColor) },
                navigationIcon = {
                    IconButton(onClick = onBack) { BackArrow(textColor) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp)
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Состояние", color = textColor, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text(status, color = secondaryText, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Эквалайзер", color = textColor, modifier = Modifier.weight(1f))
                        Switch(
                            checked = enabled,
                            onCheckedChange = onEnabledChange,
                            enabled = available
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text("ЧАСТОТЫ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
            }

            if (!available) {
                item {
                    Text(
                        "Запусти воспроизведение музыки. Если эквалайзер не появится, возможно, устройство не поддерживает этот аудиоэффект.",
                        color = secondaryText
                    )
                }
            } else {
                itemsIndexed(levels) { index, level ->
                    val frequency = frequencies.getOrNull(index) ?: 0
                    val label = if (frequency >= 1_000_000) {
                        "${frequency / 1_000_000} кГц"
                    } else {
                        "${frequency / 1000} Гц"
                    }

                    Column(
                        Modifier.fillMaxWidth()
                            .background(surface, RoundedCornerShape(14.dp))
                            .padding(14.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(label, color = textColor, fontWeight = FontWeight.Medium)
                            Text("%.1f дБ".format(level / 100f), color = secondaryText)
                        }

                        Slider(
                            value = level.toFloat(),
                            onValueChange = { onBandChange(index, it.toInt()) },
                            valueRange = minLevel.toFloat()..maxLevel.toFloat(),
                            enabled = enabled,
                            colors = SliderDefaults.colors(
                                thumbColor = textColor,
                                activeTrackColor = textColor,
                                inactiveTrackColor = background
                            )
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}
