package app.sunalarm.data

import android.content.Context
import android.os.UserManager
import app.sunalarm.domain.RingPlan
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/**
 * A small text file that is replaced as a whole, so a crash or a flat battery cannot leave half a file.
 * Android's AtomicFile is not used here on purpose: its read deletes the new file of a write that is still
 * running in another thread or process, and that write is then lost without an error.
 */
class TextFile(private val file: File, private val reserve: Reserve?) {
    private val fresh = File(file.path + ".new")

    /** Null when the file does not exist. Throws when it exists but cannot be read. */
    fun read(): String? = try {
        file.readText()
    } catch (e: FileNotFoundException) {
        if (file.exists()) throw e
        null
    }

    fun write(text: String) = synchronized(WRITING) {
        try {
            replace(text)
        } catch (e: IOException) {
            // Most likely the storage is full. Give back the reserve and try once more.
            if (reserve?.release() != true) throw e
            replace(text)
        }
    }

    private fun replace(text: String) {
        file.parentFile?.mkdirs()
        FileOutputStream(fresh).use {
            it.write(text.encodeToByteArray())
            it.fd.sync()
        }
        // The system replaces the old file in one step. A reader sees the old text or the new text.
        if (!fresh.renameTo(file)) throw IOException("Could not replace the file")
    }

    fun delete() = synchronized(WRITING) {
        fresh.delete()
        file.delete()
    }

    private companion object {
        val WRITING = Any()
    }
}

/** Some storage that this app holds, so that it can still save an alarm when the phone is full. It holds no data. */
class Reserve(context: Context) {
    private val file = File(context.createDeviceProtectedStorageContext().filesDir, "reserve")

    fun release(): Boolean = file.delete()

    fun keep() {
        if (file.length() == SIZE.toLong() || (file.parentFile?.usableSpace ?: 0) < 20L * SIZE) return
        // Not zeros, because a file system may store those without using any space.
        runCatching { file.writeBytes(ByteArray(SIZE) { (it * 31 + it / 256).toByte() }) }.onFailure { file.delete() }
    }

    private companion object {
        const val SIZE = 65_536
    }
}

sealed interface Loaded<out T> {
    data class Value<T>(val value: T) : Loaded<T>
    data object Missing : Loaded<Nothing>

    /** Damaged, or locked because the phone has not been unlocked since it started. */
    data object Unavailable : Loaded<Nothing>
}

fun <T> Loaded<T>.valueOrNull(): T? = (this as? Loaded.Value)?.value

private fun <T> load(file: TextFile, decode: (String) -> T): Loaded<T> = try {
    file.read()?.let { Loaded.Value(decode(it)) } ?: Loaded.Missing
} catch (_: Exception) {
    Loaded.Unavailable
}

/**
 * Location, limits and offsets. Credential-protected: encrypted until the first unlock.
 * A second copy is kept, so one damaged file cannot lose the alarms.
 */
class SettingsStore(private val context: Context) {
    private val isUnlocked get() = context.getSystemService(UserManager::class.java).isUserUnlocked
    private val reserve = Reserve(context)
    private val file by lazy { TextFile(File(context.filesDir, "settings.json"), reserve) }
    private val copy by lazy { TextFile(File(context.filesDir, "settings_copy.json"), reserve) }

    fun load(): Loaded<AppSettings> {
        if (!isUnlocked) return Loaded.Unavailable
        val first = load(file, SettingsCodec::decode)
        if (first is Loaded.Value) return first
        return load(copy, SettingsCodec::decode).takeIf { it is Loaded.Value } ?: first
    }

    fun save(settings: AppSettings) {
        val text = SettingsCodec.encode(settings)
        file.write(text)
        runCatching { copy.write(text) }
    }

    /**
     * Reads, changes and saves in one step, so that the app and a button on a notification cannot undo each other's change.
     * [ifMissing] is used when nothing can be read. Returns null, and saves nothing, when there is nothing to change.
     */
    fun edit(ifMissing: AppSettings? = null, change: (AppSettings) -> AppSettings?): AppSettings? = synchronized(EDITING) {
        val current = load().valueOrNull() ?: ifMissing
        current?.let(change)?.also(::save)
    }

    fun delete() = synchronized(EDITING) {
        copy.delete()
        file.delete()
    }

    private companion object {
        val EDITING = Any()
    }
}

/**
 * Ring times and sound settings. Device-protected: readable right after a reboot.
 * If a write fails, the new value stays in memory. Otherwise the app would forget that an alarm already rang.
 */
class PlanStore(context: Context) {
    private val dir = context.createDeviceProtectedStorageContext().filesDir
    private val reserve = Reserve(context)
    private val plans = TextFile(File(dir, "ring_plan.json"), reserve)
    private val active = TextFile(File(dir, "active_ring.json"), reserve)

    fun load(): Loaded<List<RingPlan>> = unsavedPlans?.let { Loaded.Value(it) } ?: load(plans, PlanCodec::decode)

    fun save(value: List<RingPlan>) {
        unsavedPlans = value
        plans.write(PlanCodec.encode(value))
        unsavedPlans = null
    }

    fun loadActive(): ActiveRing? = unsavedActive ?: load(active, ActiveRingCodec::decode).valueOrNull()

    fun saveActive(ring: ActiveRing?) {
        unsavedActive = ring
        if (ring == null) active.delete() else active.write(ActiveRingCodec.encode(ring))
        unsavedActive = null
    }

    fun keepReserve() = reserve.keep()

    fun delete() {
        unsavedPlans = null
        unsavedActive = null
        plans.delete()
        active.delete()
        reserve.release()
    }

    private companion object {
        @Volatile
        var unsavedPlans: List<RingPlan>? = null

        @Volatile
        var unsavedActive: ActiveRing? = null
    }
}