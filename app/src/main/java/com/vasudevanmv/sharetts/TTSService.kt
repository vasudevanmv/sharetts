package com.vasudevanmv.sharetts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat

interface TTSStateListener {
    fun onStateChanged(title: String, index: Int, total: Int, isPlaying: Boolean)
}

class TTSService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_LOAD = "com.vasudevanmv.sharetts.action.LOAD"
        const val ACTION_PLAY_PAUSE = "com.vasudevanmv.sharetts.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.vasudevanmv.sharetts.action.NEXT"
        const val ACTION_PREV = "com.vasudevanmv.sharetts.action.PREV"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PARAGRAPHS = "extra_paragraphs"

        private const val CHANNEL_ID = "share_tts_playback"
        private const val NOTIFICATION_ID = 1001
    }

    private val binder = LocalBinder()
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var title: String = ""
    private var paragraphs: List<String> = emptyList()
    private var currentIndex = 0
    private var isPlaying = false
    private var pendingSpeakAfterInit = false

    var listener: TTSStateListener? = null

    inner class LocalBinder : Binder() {
        fun getService(): TTSService = this@TTSService
    }

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        createNotificationChannel()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            // No language/voice override here — leaving this unset lets the
            // engine use whatever voice is selected in system TTS settings.
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (isPlaying) {
                        currentIndex++
                        if (currentIndex < paragraphs.size) {
                            speakCurrentParagraph()
                        } else {
                            isPlaying = false
                            publishState()
                            stopForeground(false)
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isPlaying = false
                    publishState()
                }
            })
            if (pendingSpeakAfterInit) {
                pendingSpeakAfterInit = false
                startPlayback()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_LOAD -> {
                title = intent.getStringExtra(EXTRA_TITLE) ?: "Untitled article"
                paragraphs = intent.getStringArrayListExtra(EXTRA_PARAGRAPHS) ?: emptyList()
                currentIndex = 0
                isPlaying = false
                publishState()
                startForeground(NOTIFICATION_ID, buildNotification())
            }
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT -> jump(1)
            ACTION_PREV -> jump(-1)
        }
        return START_NOT_STICKY
    }

    private fun togglePlayPause() {
        if (paragraphs.isEmpty()) return
        if (isPlaying) {
            isPlaying = false
            tts?.stop()
            publishState()
        } else {
            startPlayback()
        }
    }

    private fun startPlayback() {
        if (paragraphs.isEmpty()) return
        if (!ttsReady) {
            pendingSpeakAfterInit = true
            return
        }
        isPlaying = true
        publishState()
        startForeground(NOTIFICATION_ID, buildNotification())
        speakCurrentParagraph()
    }

    private fun speakCurrentParagraph() {
        if (currentIndex !in paragraphs.indices) return
        tts?.speak(paragraphs[currentIndex], TextToSpeech.QUEUE_FLUSH, null, "para_$currentIndex")
        publishState()
    }

    private fun jump(delta: Int) {
        if (paragraphs.isEmpty()) return
        val newIndex = (currentIndex + delta).coerceIn(0, paragraphs.size - 1)
        currentIndex = newIndex
        tts?.stop()
        if (isPlaying) {
            speakCurrentParagraph()
        } else {
            publishState()
        }
    }

    /** Called by MainActivity when the user drags the progress bar. */
    fun seekTo(index: Int) {
        if (index !in paragraphs.indices) return
        currentIndex = index
        tts?.stop()
        if (isPlaying) speakCurrentParagraph() else publishState()
    }

    fun getSnapshot(): Triple<String, Int, Int> = Triple(title, currentIndex, paragraphs.size)
    fun getParagraphs(): List<String> = paragraphs
    fun isCurrentlyPlaying(): Boolean = isPlaying

    private fun publishState() {
        listener?.onStateChanged(title, currentIndex, paragraphs.size, isPlaying)
        if (paragraphs.isNotEmpty()) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val playPauseIntent = servicePendingIntent(ACTION_PLAY_PAUSE)
        val nextIntent = servicePendingIntent(ACTION_NEXT)
        val prevIntent = servicePendingIntent(ACTION_PREV)

        val openAppIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val subtitle = if (paragraphs.isNotEmpty()) {
            val remaining = TimeEstimator.remainingLabel(paragraphs, currentIndex)
            "Paragraph ${currentIndex + 1} of ${paragraphs.size} · $remaining"
        } else {
            "No article loaded"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title.ifBlank { getString(R.string.app_name) })
            .setContentText(subtitle)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(openAppIntent)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .addAction(android.R.drawable.ic_media_previous, getString(R.string.prev_paragraph), prevIntent)
            .addAction(playPauseIcon, if (isPlaying) getString(R.string.pause) else getString(R.string.play), playPauseIntent)
            .addAction(android.R.drawable.ic_media_next, getString(R.string.next_paragraph), nextIntent)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle().setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun servicePendingIntent(action: String): PendingIntent {
        val intent = Intent(this, TTSService::class.java).setAction(action)
        return PendingIntent.getService(
            this, action.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Article playback", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
