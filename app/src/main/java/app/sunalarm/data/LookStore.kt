package app.sunalarm.data

import android.content.Context
import android.content.res.Configuration
import java.io.File

/** Light, dark, or whatever the phone uses at the moment. */
enum class LookChoice {
    SYSTEM, LIGHT, DARK;

    fun isDark(phoneIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> phoneIsDark
        LIGHT -> false
        DARK -> true
    }

    fun isDark(phone: Configuration): Boolean =
        isDark(phone.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)

    companion object {
        /** Anything unknown, such as a damaged file, follows the phone. */
        fun of(text: String?): LookChoice = entries.firstOrNull { it.name == text?.trim() } ?: SYSTEM
    }
}

/**
 * The choice between light and dark. Device-protected, because an alarm can ring before the first unlock.
 * A plain file, because the ringing screen and the widget read it in processes of their own.
 */
class LookStore(context: Context) {
    // No reserve: that storage is kept for alarms.
    private val file = TextFile(File(context.createDeviceProtectedStorageContext().filesDir, "look.txt"), reserve = null)

    /** Never fails, so that it cannot stop the ringing screen. */
    fun load(): LookChoice = LookChoice.of(runCatching { file.read() }.getOrNull())

    fun save(choice: LookChoice) = file.write(choice.name)

    fun delete() = file.delete()
}
