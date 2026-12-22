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

// ============================================================
// ЭКРАН INTERNET ARCHIVE
// ============================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InternetArchiveScreen(
    songs: List<Song>,
    status: String,
    searching: Boolean,
    savingId: String?,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onSearch: (String) -> Unit,
    onPlay: (Song) -> Unit,
    onSave: (Song) -> Unit,
    onBack: () -> Unit
) {
    var query by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text("Поиск музыки", color = textColor)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        BackArrow(textColor)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Название или исполнитель") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                    onSearch = { if (query.isNotBlank() && !searching) onSearch(query.trim()) }
                )
            )

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = { onSearch(query.trim()) },
                enabled = query.isNotBlank() && !searching,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (searching) "Поиск..." else "Искать музыку")
            }

            // Эти сервисы открываются в своих приложениях или в браузере
            val context = androidx.compose.ui.platform.LocalContext.current
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Яндекс" to "https://music.yandex.ru/search?text=",
                    "YouTube" to "https://music.youtube.com/search?q=",
                    "VK" to "https://vk.com/audio?q="
                ).forEach { (name, address) ->
                    OutlinedButton(
                        onClick = {
                            val url = address + android.net.Uri.encode(query.trim())
                            try {
                                context.startActivity(
                                    android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        android.net.Uri.parse(url)
                                    )
                                )
                            } catch (_: android.content.ActivityNotFoundException) {
                                // нет ни приложения, ни браузера
                            }
                        },
                        enabled = query.isNotBlank(),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(name) }
                }
            }

            if (status.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(status, color = secondaryText, fontSize = 13.sp)
            }

            Spacer(Modifier.height(12.dp))

            LazyColumn {
                items(songs, key = { it.uri.toString() }) { song ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 7.dp)
                            .background(surface, RoundedCornerShape(12.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            song.title,
                            color = textColor,
                            fontWeight = FontWeight.SemiBold
                        )

                        Spacer(Modifier.height(3.dp))

                        Text(
                            "${song.artist} • ${song.folder}",
                            color = secondaryText,
                            fontSize = 12.sp
                        )

                        Spacer(Modifier.height(8.dp))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onPlay(song) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Слушать")
                            }

                            if (song.canDownload) {
                                OutlinedButton(
                                    onClick = { onSave(song) },
                                    enabled = savingId == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        if (savingId == song.uri.toString()) {
                                            "Скачиваем..."
                                        } else {
                                            "Сохранить"
                                        }
                                    )
                                }
                            }
                        }

                        Text(
                            if (song.license.isNotBlank()) {
                                "Лицензия: ${song.license}"
                            } else {
                                "Лицензия не указана"
                            },
                            color = secondaryText,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}
