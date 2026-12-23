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
// НАСТРОЙКИ
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    darkTheme: Boolean,
    textColor: Color,
    secondaryText: Color,
    accent: Color,
    accentName: String,
    onAccentChange: (String) -> Unit,
    folderLabel: String,
    updateStatus: String,
    checkingUpdate: Boolean,
    updateAvailable: Boolean,
    updateDownloading: Boolean,
    updateDownloadStatus: String,
    updateDownloadProgress: Float,
    canDownloadUpdate: Boolean,
    onDownloadUpdate: () -> Unit,
    onThemeChange: (Boolean) -> Unit,
    onChooseFolder: () -> Unit,
    onResetFolder: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdate: () -> Unit,
    onBack: () -> Unit
) {
    val background = if (darkTheme) Color(0xFF121212) else Color.White
    val surface = if (darkTheme) Color(0xFF202020) else Color(0xFFF4F4F4)

    Scaffold(
        containerColor = background,
        topBar = {
            TopAppBar(
                title = { Text("Настройки", color = textColor) },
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
                Text(
                    "ВНЕШНИЙ ВИД",
                    color = secondaryText,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp
                )
                Spacer(Modifier.height(12.dp))

                Row(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Тёмная тема", color = textColor)
                        Text(
                            if (darkTheme) "Включена" else "Выключена",
                            color = secondaryText,
                            fontSize = 12.sp
                        )
                    }
                    Switch(checked = darkTheme, onCheckedChange = onThemeChange)
                }

                Spacer(Modifier.height(24.dp))
                Text("ЦВЕТ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    accentColors.chunked(4).forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            line.forEach { (name, light, dark) ->
                                RadioButton(
                                    selected = name == accentName,
                                    onClick = { onAccentChange(name) },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = if (darkTheme) dark else light,
                                        unselectedColor = if (darkTheme) dark else light
                                    )
                                )
                            }
                        }
                    }
                    Text(accentName, color = textColor)
                }

                Spacer(Modifier.height(24.dp))
                Text("ЗВУК", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = onOpenEqualizer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Открыть эквалайзер")
                }

                Spacer(Modifier.height(24.dp))
                Text("ПАПКА С МУЗЫКОЙ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Источник музыки", color = textColor)
                    Spacer(Modifier.height(4.dp))
                    Text(folderLabel, color = secondaryText, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))

                    Button(
                        onClick = onChooseFolder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Выбрать папку")
                    }

                    OutlinedButton(
                        onClick = onResetFolder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Искать во всей музыке")
                    }
                }

                Spacer(Modifier.height(24.dp))
                Text("ОБНОВЛЕНИЯ", color = secondaryText, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))

                Column(
                    Modifier.fillMaxWidth()
                        .background(surface, RoundedCornerShape(14.dp))
                        .padding(16.dp)
                ) {
                    Text("Light Music", color = textColor, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(updateStatus, color = secondaryText, fontSize = 13.sp)
                    Spacer(Modifier.height(12.dp))

                    Button(
                        onClick = onCheckUpdates,
                        enabled = !checkingUpdate && !updateDownloading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (checkingUpdate) "Проверяем..."
                            else "Проверить обновления"
                        )
                    }

                    if (updateAvailable) {
                        if (canDownloadUpdate) {
                            Button(
                                onClick = onDownloadUpdate,
                                enabled = !updateDownloading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (updateDownloading) "Загружаем APK..."
                                    else "Скачать и установить обновление"
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onOpenUpdate,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Открыть страницу релиза")
                        }
                    }

                    if (updateDownloading) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = updateDownloadProgress,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (updateDownloadStatus.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            updateDownloadStatus,
                            color = secondaryText,
                            fontSize = 12.sp
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    "Минимализм в каждой детали.",
                    color = secondaryText,
                    fontSize = 13.sp
                )
            }
        }
    }
}
