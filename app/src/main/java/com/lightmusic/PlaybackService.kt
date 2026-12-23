@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lightmusic

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.Equalizer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

class PlaybackService : MediaSessionService() {

    companion object {
        var audioSessionId = 0
        var equalizer: Equalizer? = null
    }

    private var session: MediaSession? = null
    private val saveHandler = Handler(Looper.getMainLooper())

    // Каждые 5 секунд запоминаем позицию, пока музыка играет
    private val saveTick = object : Runnable {
        override fun run() {
            session?.player?.let { if (it.isPlaying) savePosition(it) }
            saveHandler.postDelayed(this, 5000)
        }
    }

    private fun savePosition(player: Player) {
        if (player.mediaItemCount == 0) return
        val queue = JSONArray()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            queue.put(
                JSONObject()
                    .put("uri", item.mediaId)
                    .put("title", item.mediaMetadata.title?.toString().orEmpty())
                    .put("artist", item.mediaMetadata.artist?.toString().orEmpty())
            )
        }
        getSharedPreferences("last_playback", MODE_PRIVATE).edit()
            .putString("queue", queue.toString())
            .putInt("index", player.currentMediaItemIndex)
            .putLong("position", player.currentPosition)
            .apply()
    }

    private fun restorePosition(player: Player) {
        val prefs = getSharedPreferences("last_playback", MODE_PRIVATE)
        val saved = prefs.getString("queue", null) ?: return
        runCatching {
            val queue = JSONArray(saved)
            val items = (0 until queue.length()).map {
                val song = queue.getJSONObject(it)
                MediaItem.Builder()
                    .setMediaId(song.getString("uri"))
                    .setUri(song.getString("uri"))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(song.getString("title"))
                            .setArtist(song.getString("artist"))
                            .build()
                    )
                    .build()
            }
            val index = prefs.getInt("index", 0).coerceIn(0, items.lastIndex)
            player.setMediaItems(items, index, prefs.getLong("position", 0L))
            player.prepare() // без автозапуска
        }
    }

    override fun onCreate() {
        super.onCreate()

        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(attributes, true) // пауза при звонке
            .setHandleAudioBecomingNoisy(true)    // пауза, если выдернули наушники
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        audioSessionId = getSystemService(AudioManager::class.java).generateAudioSessionId()
        player.setAudioSessionId(audioSessionId)

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )

        restorePosition(player)
        player.addListener(object : Player.Listener {
            // пауза, смена трека, перемотка
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY
                    )
                ) savePosition(player)
            }
        })
        saveHandler.post(saveTick)

        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                // Контроллер не передаёт URI, поэтому восстанавливаем его из mediaId
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>
                ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                    mediaItems.map { it.buildUpon().setUri(it.mediaId).build() }.toMutableList()
                )
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        saveHandler.removeCallbacks(saveTick)
        session?.player?.let { savePosition(it) }
        equalizer?.release()
        equalizer = null
        session?.player?.release()
        session?.release()
        session = null
        super.onDestroy()
    }
}
