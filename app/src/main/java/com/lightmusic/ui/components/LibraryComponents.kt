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

@Composable
fun LibraryGroup(
    title: String,
    subtitle: String,
    color: Color,
    secondary: Color,
    surface: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(title, color = color, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = secondary, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
fun LibraryRow(
    title: String,
    subtitle: String,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(surface, RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = textColor, fontWeight = FontWeight.Medium)
            Text(subtitle, color = secondaryText, fontSize = 12.sp)
        }
        Text("›", color = textColor, fontSize = 25.sp)
    }
}

@Composable
fun SongRow(
    song: Song,
    number: Int,
    selectedSong: Song?,
    textColor: Color,
    secondaryText: Color,
    surface: Color,
    onClick: () -> Unit
) {
    Column {
        Row(
            Modifier.fillMaxWidth()
                .clickable { onClick() }
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("$number", color = secondaryText, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    color = textColor,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(song.artist, color = secondaryText, fontSize = 12.sp, maxLines = 1)
            }
            if (song == selectedSong) {
                Text("♫", color = textColor, fontSize = 20.sp)
            }
        }
        HorizontalDivider(color = surface)
    }
}
