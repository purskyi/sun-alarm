package app.sunalarm.alarm

import android.content.Context
import android.media.AudioManager

/** Raises a low alarm volume for one ring and puts it back. If Android refuses, the volume stays as it is. */
object AlarmVolume {
    fun goodLevel(audio: AudioManager): Int =
        (audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 7 / 10).coerceAtLeast(1)

    /** Returns the level from before, or null when nothing had to change. */
    fun raise(context: Context): Int? = runCatching {
        val audio = context.getSystemService(AudioManager::class.java)
        val before = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val good = goodLevel(audio)
        if (before >= good) return null
        audio.setStreamVolume(AudioManager.STREAM_ALARM, good, 0)
        before
    }.getOrNull()

    fun restore(context: Context, before: Int?) {
        if (before == null) return
        runCatching {
            val audio = context.getSystemService(AudioManager::class.java)
            // A level that the person has set in the meantime is kept.
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == goodLevel(audio)) {
                audio.setStreamVolume(AudioManager.STREAM_ALARM, before, 0)
            }
        }
    }
}
