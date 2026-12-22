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
// СТРЕЛКА НАЗАД
// ============================================================

@Composable
fun BackArrow(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(26.dp)) {
        val middle = size.height / 2f
        val startX = size.width * 0.88f
        val endX = size.width * 0.18f

        drawLine(
            color = color,
            start = Offset(startX, middle),
            end = Offset(endX, middle),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(endX, middle),
            end = Offset(size.width * 0.48f, size.height * 0.20f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
        drawLine(
            color = color,
            start = Offset(endX, middle),
            end = Offset(size.width * 0.48f, size.height * 0.80f),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

// ============================================================
// ЕДИНЫЙ СТИЛЬ ЗНАЧКОВ ПЛЕЕРА
// ============================================================

@Composable
fun PlayerIcon(
    type: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.then(Modifier.size(26.dp))) {
        val w = size.width
        val h = size.height
        val strokeWidth = 2.1.dp.toPx()

        fun drawStroke(path: Path) {
            drawPath(
                path = path,
                color = color,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }

        fun line(path: Path, x1: Float, y1: Float, x2: Float, y2: Float) {
            path.moveTo(x1 * w, y1 * h)
            path.lineTo(x2 * w, y2 * h)
        }

        fun triangle(path: Path, left: Float, right: Float, direction: Int) {
            val top = 0.19f
            val bottom = 0.81f
            val middle = 0.5f

            if (direction > 0) {
                path.moveTo(left * w, top * h)
                path.lineTo(right * w, middle * h)
                path.lineTo(left * w, bottom * h)
            } else {
                path.moveTo(right * w, top * h)
                path.lineTo(left * w, middle * h)
                path.lineTo(right * w, bottom * h)
            }
            path.close()
        }

        when (type) {
            "play" -> {
                val path = Path()
                path.moveTo(0.30f * w, 0.16f * h)
                path.lineTo(0.82f * w, 0.50f * h)
                path.lineTo(0.30f * w, 0.84f * h)
                path.close()
                drawPath(path, color)
            }

            "pause" -> {
                val path = Path()
                path.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0.25f * w,
                        top = 0.18f * h,
                        right = 0.43f * w,
                        bottom = 0.82f * h,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
                    )
                )
                path.addRoundRect(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0.57f * w,
                        top = 0.18f * h,
                        right = 0.75f * w,
                        bottom = 0.82f * h,
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx())
                    )
                )
                drawPath(path, color)
            }

            "previous" -> {
                val path = Path()
                line(path, 0.20f, 0.18f, 0.20f, 0.82f)
                drawStroke(path)

                val triangles = Path()
                triangle(triangles, 0.25f, 0.56f, -1)
                triangle(triangles, 0.55f, 0.86f, -1)
                drawPath(triangles, color)
            }

            "next" -> {
                val path = Path()
                line(path, 0.80f, 0.18f, 0.80f, 0.82f)
                drawStroke(path)

                val triangles = Path()
                triangle(triangles, 0.14f, 0.45f, 1)
                triangle(triangles, 0.44f, 0.75f, 1)
                drawPath(triangles, color)
            }

            "shuffle" -> {
                val path = Path()
                line(path, 0.13f, 0.27f, 0.29f, 0.27f)
                line(path, 0.29f, 0.27f, 0.70f, 0.73f)
                line(path, 0.70f, 0.73f, 0.87f, 0.73f)
                line(path, 0.13f, 0.73f, 0.29f, 0.73f)
                line(path, 0.29f, 0.73f, 0.70f, 0.27f)
                line(path, 0.70f, 0.27f, 0.87f, 0.27f)
                line(path, 0.70f, 0.12f, 0.87f, 0.27f)
                line(path, 0.70f, 0.42f, 0.87f, 0.27f)
                line(path, 0.70f, 0.58f, 0.87f, 0.73f)
                line(path, 0.70f, 0.88f, 0.87f, 0.73f)
                drawStroke(path)
            }

            "repeat", "repeat_one", "repeat_off" -> {
                val path = Path()
                line(path, 0.77f, 0.28f, 0.30f, 0.28f)
                line(path, 0.30f, 0.28f, 0.20f, 0.39f)
                line(path, 0.20f, 0.39f, 0.20f, 0.48f)
                line(path, 0.64f, 0.15f, 0.77f, 0.28f)
                line(path, 0.64f, 0.41f, 0.77f, 0.28f)
                line(path, 0.23f, 0.72f, 0.70f, 0.72f)
                line(path, 0.70f, 0.72f, 0.80f, 0.61f)
                line(path, 0.80f, 0.61f, 0.80f, 0.52f)
                line(path, 0.36f, 0.59f, 0.23f, 0.72f)
                line(path, 0.36f, 0.85f, 0.23f, 0.72f)
                drawStroke(path)

                if (type == "repeat_one") {
                    val number = Path()
                    line(number, 0.48f, 0.43f, 0.55f, 0.36f)
                    line(number, 0.55f, 0.36f, 0.55f, 0.61f)
                    drawStroke(number)
                }

                if (type == "repeat_off") {
                    val slash = Path()
                    line(slash, 0.18f, 0.16f, 0.82f, 0.84f)
                    drawStroke(slash)
                }
            }
        }
    }
}
