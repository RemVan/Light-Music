@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.lightmusic

import android.app.PendingIntent
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.Equalizer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

class PlaybackService : MediaSessionService() {

    companion object {
        var audioSessionId = 0
        var equalizer: Equalizer? = null

        private var current: ExoPlayer? = null
        private val handler = Handler(Looper.getMainLooper())
        private var sleepEnd = 0L
        private var sleepChoice = 0
        private val sleep = Runnable { current?.pause() }

        fun sleepMinutes() =
            if (SystemClock.uptimeMillis() < sleepEnd) sleepChoice else 0

        fun setSleepTimer(minutes: Int) {
            handler.removeCallbacks(sleep)
            sleepChoice = minutes
            sleepEnd = SystemClock.uptimeMillis() + minutes * 60_000L
            if (minutes > 0) handler.postDelayed(sleep, minutes * 60_000L)
        }
    }

    private var session: MediaSession? = null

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
        current = player

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )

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
        setSleepTimer(0)
        current = null
        equalizer?.release()
        equalizer = null
        session?.player?.release()
        session?.release()
        session = null
        super.onDestroy()
    }
}
