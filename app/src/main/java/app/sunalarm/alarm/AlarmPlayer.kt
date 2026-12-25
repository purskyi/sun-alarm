package app.sunalarm.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/**
 * Plays the first sound that works, in a loop, with a fade-in. Each sound opens on its own thread,
 * so a slow or broken one is skipped after a few seconds instead of blocking the alarm.
 * All methods must be called on the main thread.
 */
class AlarmPlayer(
    private val context: Context,
    private val sounds: List<Uri>,
    private val fadeMs: Long,
    /** True when the sound may not be heard, so the phone must vibrate. */
    private val onAudioDoubtful: () -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        // An alarm keeps ringing when another app wants the speaker.
        .setOnAudioFocusChangeListener({ }, main)
        .build()
    private var index = -1
    private var attempt: Attempt? = null
    private var startedAt = 0L
    private var released = false

    fun start() {
        startedAt = SystemClock.elapsedRealtime()
        // Refused during a call and in the stricter Android 17 audio mode. Play anyway, and vibrate too.
        val granted = runCatching { audio.requestAudioFocus(focus) }.getOrNull()
        if (granted != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) onAudioDoubtful()
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) onAudioDoubtful()
        tryNext()
        fade()
        watch()
    }

    fun release() {
        released = true
        main.removeCallbacksAndMessages(null)
        attempt?.release()
        attempt = null
        runCatching { audio.abandonAudioFocusRequest(focus) }
    }

    private fun tryNext() {
        attempt?.release()
        attempt = null
        if (released) return
        index++
        val uri = sounds.getOrNull(index)
        if (uri == null) {
            onAudioDoubtful()
            // The sound system of the phone may only be restarting, so begin again with the first sound.
            main.postDelayed({
                index = -1
                tryNext()
            }, RETRY_MS)
            return
        }
        val current = Attempt(uri)
        attempt = current
        current.open()
        main.postDelayed({ if (attempt === current && !current.isPlaying) tryNext() }, OPEN_LIMIT_MS)
    }

    /** Once a second: is something really playing, and can it be heard? */
    private fun watch() {
        if (released) return
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) onAudioDoubtful()
        attempt?.let {
            if (it.isStalled) tryNext() else it.measure()
        }
        main.postDelayed(::watch, WATCH_MS)
    }

    private fun fade() {
        if (released) return
        attempt?.setVolume(volume())
        main.postDelayed(::fade, FADE_STEP_MS)
    }

    private fun volume(): Float {
        val inCall = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
        val level = fadeLevel(SystemClock.elapsedRealtime() - startedAt, fadeMs)
        return if (inCall) minOf(level, IN_CALL_VOLUME) else level
    }

    private inner class Attempt(private val uri: Uri) {
        private val thread = HandlerThread("alarm-sound").apply { start() }
        private val handler = Handler(thread.looper)

        @Volatile
        var isPlaying = false
            private set

        // Touched only on this attempt's thread.
        private var player: MediaPlayer? = null
        private var position = -1

        @Volatile
        private var movedAt = 0L

        /** True when the sound says it plays but has not moved for some seconds. */
        val isStalled: Boolean get() = isPlaying && SystemClock.elapsedRealtime() - movedAt > STALL_LIMIT_MS

        fun measure() {
            handler.post {
                val now = runCatching { player?.currentPosition }.getOrNull() ?: return@post
                if (now != position) movedAt = SystemClock.elapsedRealtime()
                position = now
            }
        }
        fun open() {
            handler.post {
                val media = MediaPlayer()
                player = media
                try {
                    media.setAudioAttributes(attributes)
                    media.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)
                    media.setOnErrorListener { _, _, _ ->
                        fail()
                        true
                    }
                    // MediaPlayer writes the address of a missing sound to the log, so look first if it opens.
                    if (uri.scheme == "content") checkNotNull(context.contentResolver.openAssetFileDescriptor(uri, "r")).close()
                    media.setDataSource(context, uri)
                    media.isLooping = true
                    media.prepare()
                    media.setVolume(0f, 0f)
                    media.start()
                    movedAt = SystemClock.elapsedRealtime()
                    isPlaying = true
                } catch (_: Exception) {
                    fail()
                }
            }
        }

        private fun fail() {
            isPlaying = false
            main.post { if (attempt === this) tryNext() }
        }

        fun setVolume(level: Float) {
            handler.post { if (isPlaying) runCatching { player?.setVolume(level, level) } }
        }

        fun release() {
            handler.post {
                isPlaying = false
                runCatching { player?.release() }
                player = null
                thread.quitSafely()
            }
        }
    }

    companion object {
        private const val OPEN_LIMIT_MS = 4_000L
        private const val FADE_STEP_MS = 200L
        private const val WATCH_MS = 1_000L
        private const val STALL_LIMIT_MS = 6_000L
        private const val RETRY_MS = 15_000L
        private const val IN_CALL_VOLUME = 0.2f
        private const val START_LEVEL = 0.03f

        /** Loudness is heard on a curve, so the level grows with the square of the elapsed time. */
        fun fadeLevel(elapsedMs: Long, fadeMs: Long): Float {
            if (fadeMs <= 0 || elapsedMs >= fadeMs) return 1f
            val part = elapsedMs.coerceAtLeast(0).toFloat() / fadeMs
            return START_LEVEL + (1 - START_LEVEL) * part * part
        }
    }
}
