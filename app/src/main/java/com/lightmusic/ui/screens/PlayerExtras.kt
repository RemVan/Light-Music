package com.lightmusic

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lightmusic.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

fun loadFavorites(context: Context): Set<String> =
    context.getSharedPreferences("favorites", Context.MODE_PRIVATE)
        .getStringSet("uris", emptySet()).orEmpty().toSet()

fun saveFavorites(context: Context, uris: Set<String>) {
    context.getSharedPreferences("favorites", Context.MODE_PRIVATE)
        .edit().putStringSet("uris", uris).apply()
}

@Composable
fun Heart(active: Boolean, accent: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            if (active) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
            contentDescription = "Избранное",
            tint = accent
        )
    }
}

// Обложка из тегов файла или с Internet Archive, иначе нота
@Composable
fun CoverArt(song: Song?, accent: Color, surface: Color, modifier: Modifier) {
    val context = LocalContext.current
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, song?.uri) {
        value = null
        val uri = song?.uri ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (uri.host == "archive.org") {
                    URL("https://archive.org/services/img/" + uri.pathSegments[1])
                        .openStream().use { BitmapFactory.decodeStream(it) }
                } else {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        retriever.embeddedPicture?.let {
                            BitmapFactory.decodeByteArray(it, 0, it.size)
                        }
                    } finally {
                        retriever.release()
                    }
                }
            }.getOrNull()?.asImageBitmap()
        }
    }

    Box(
        modifier.clip(RoundedCornerShape(18.dp)).background(surface),
        contentAlignment = Alignment.Center
    ) {
        val cover = image
        if (cover != null) {
            Image(cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text("♫", color = accent, fontSize = 32.sp)
        }
    }
}

@Composable
fun SleepTimer() {
    var minutes by remember { mutableStateOf(PlaybackService.sleepMinutes()) }
    Text("Таймер сна")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0, 15, 30, 60).forEach { value ->
            FilterChip(
                selected = minutes == value,
                onClick = {
                    minutes = value
                    PlaybackService.setSleepTimer(value)
                },
                label = { Text(if (value == 0) "Выкл" else "$value мин") }
            )
        }
    }
}
