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

internal fun MainActivity.downloadAndInstallUpdate(
    apkUrl: String,
    expectedSize: Long,
    expectedDigest: String
) {
    if (updateDownloading) return

    lifecycleScope.launch {
        updateDownloading = true
        updateDownloadProgress = 0f
        updateDownloadStatus = "Подготовка загрузки..."

        try {
            val apkFile = withContext(Dispatchers.IO) {
                val connection = URL(apkUrl).openConnection()
                    as HttpURLConnection

                connection.requestMethod = "GET"
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.instanceFollowRedirects = true
                connection.setRequestProperty(
                    "User-Agent",
                    "LightMusic-Android"
                )

                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException(
                            "Не удалось скачать APK: HTTP ${connection.responseCode}"
                        )
                    }

                    val totalSize = if (expectedSize > 0L) {
                        expectedSize
                    } else {
                        connection.contentLengthLong
                    }

                    val tempFile = File(cacheDir, "app-release.apk.part")
                    val finalFile = File(cacheDir, "app-release.apk")

                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastProgressUpdate = 0L

                    connection.inputStream.use { input ->
                        FileOutputStream(tempFile).use { output ->
                            val buffer = ByteArray(64 * 1024)

                            while (true) {
                                val count = input.read(buffer)
                                if (count == -1) break

                                output.write(buffer, 0, count)
                                digest.update(buffer, 0, count)
                                downloaded += count

                                val now = System.currentTimeMillis()
                                if (now - lastProgressUpdate >= 300) {
                                    lastProgressUpdate = now

                                    val progress = if (totalSize > 0L) {
                                        downloaded.toFloat() / totalSize
                                    } else {
                                        0f
                                    }

                                    withContext(Dispatchers.Main) {
                                        updateDownloadProgress =
                                            progress.coerceIn(0f, 1f)

                                        updateDownloadStatus =
                                            if (totalSize > 0L) {
                                                "Загрузка: ${downloaded / 1024} КБ из ${totalSize / 1024} КБ"
                                            } else {
                                                "Загружено: ${downloaded / 1024} КБ"
                                            }
                                    }
                                }
                            }

                            output.fd.sync()
                        }
                    }

                    if (expectedSize > 0L && downloaded != expectedSize) {
                        tempFile.delete()
                        throw IllegalStateException(
                            "Размер APK не совпадает с размером релиза"
                        )
                    }

                    val actualDigest = digest.digest().joinToString("") {
                        "%02x".format(it)
                    }

                    val normalizedExpectedDigest = expectedDigest
                        .removePrefix("sha256:")
                        .trim()
                        .lowercase()

                    if (
                        normalizedExpectedDigest.isNotBlank() &&
                        actualDigest != normalizedExpectedDigest
                    ) {
                        tempFile.delete()
                        throw IllegalStateException(
                            "Проверка SHA-256 не пройдена"
                        )
                    }

                    if (finalFile.exists()) finalFile.delete()

                    if (!tempFile.renameTo(finalFile)) {
                        tempFile.copyTo(finalFile, overwrite = true)
                        tempFile.delete()
                    }

                    finalFile
                } finally {
                    connection.disconnect()
                }
            }

            updateDownloadProgress = 1f
            updateDownloadStatus =
                "Загрузка завершена. Подготовка установки..."
            installDownloadedApk(apkFile)

        } catch (e: Exception) {
            updateDownloadStatus =
                "Ошибка загрузки: ${e.message ?: "неизвестная ошибка"}"
        } finally {
            updateDownloading = false
        }
    }
}

internal fun MainActivity.installDownloadedApk(file: File) {
    if (!file.exists() || file.length() == 0L) {
        updateDownloadStatus = "Файл обновления не найден или пуст"
        return
    }

    if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        !packageManager.canRequestPackageInstalls()
    ) {
        pendingInstallFile = file
        awaitingInstallPermission = true

        updateDownloadStatus =
            "Разреши установку приложений для Light Music"

        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
        return
    }

    try {
        val apkUri = FileProvider.getUriForFile(
            this,
            "$packageName.fileprovider",
            file
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                apkUri,
                "application/vnd.android.package-archive"
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            clipData = ClipData.newUri(
                contentResolver,
                "Обновление Light Music",
                apkUri
            )
        }

        startActivity(installIntent)
        updateDownloadStatus = "Открылся установщик Android"

    } catch (e: Exception) {
        updateDownloadStatus =
            "Не удалось открыть установщик: ${e.message ?: "ошибка"}"
    }
}

// ========================================================
// ЭКВАЛАЙЗЕР
// ========================================================
