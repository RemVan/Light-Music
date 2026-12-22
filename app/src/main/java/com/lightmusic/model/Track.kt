package com.lightmusic.model

import android.net.Uri

data class Song(
    val title: String,
    val artist: String,
    val uri: Uri,
    val folder: String = "Без папки",
    val album: String = "Без альбома",
    val voice: Boolean = false,
    val other: Boolean = false,
    val sourceId: String? = null,
    val canDownload: Boolean = false,
    val downloadUrl: String? = null,
    val license: String = ""
)

data class Playlist(
    val id: String,
    val name: String,
    val songUris: List<String>
)

data class UpdateInfo(
    val available: Boolean,
    val version: String,
    val releaseUrl: String,
    val apkUrl: String = "",
    val apkSize: Long = 0L,
    val apkDigest: String = ""
)
