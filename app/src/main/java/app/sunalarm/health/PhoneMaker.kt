package app.sunalarm.health

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import app.sunalarm.R
import java.util.Locale

/** A settings screen that can be opened directly. */
data class PhoneScreen(val label: Int, val intent: Intent)

/** Phone makers with their own battery rules. No app can read those rules, so the person gets steps to follow. */
enum class PhoneMaker(
    val label: Int,
    val steps: Int,
    /** Guides report that a system update puts the settings of these makers back. */
    val resetByUpdates: Boolean,
    private vararg val names: String,
) {
    SAMSUNG(R.string.maker_samsung, R.array.steps_samsung, true, "samsung"),
    XIAOMI(R.string.maker_xiaomi, R.array.steps_xiaomi, true, "xiaomi", "redmi", "poco"),
    OPPO(R.string.maker_oppo, R.array.steps_oppo, true, "oppo", "oneplus", "realme"),
    VIVO(R.string.maker_vivo, R.array.steps_vivo, true, "vivo", "iqoo"),
    HONOR(R.string.maker_honor, R.array.steps_honor, true, "honor", "huawei"),
    TECNO(R.string.maker_tecno, R.array.steps_tecno, false, "tecno", "infinix", "itel"),
    OTHER(R.string.maker_other, R.array.steps_other, false),
    ;

    /** Setup shows the steps only for makers that are known to stop apps. */
    val stopsApps: Boolean get() = this != OTHER

    /** True once after a system update. [known] is null when no version has been stored yet. */
    fun asksAgain(known: String?, current: String): Boolean = resetByUpdates && known != null && known != current

    /** Screens of this maker. They are not promised to exist, so whoever opens them needs [appInfo] as a way out. */
    fun screens(packageName: String): List<PhoneScreen> = when (this) {
        // Documented by Samsung. 2 is the list of apps that never sleep.
        SAMSUNG -> listOf(
            PhoneScreen(
                R.string.open_never_sleeping,
                Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY").setPackage("com.samsung.android.lool")
                    .putExtra("activity_type", 2),
            ),
        )
        // Not documented, but used by other alarm clocks.
        XIAOMI -> listOf(
            PhoneScreen(
                R.string.open_autostart,
                Intent().setClassName(XIAOMI_SECURITY, "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ),
            PhoneScreen(
                R.string.open_other_permissions,
                Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setClassName(XIAOMI_SECURITY, "com.miui.permcenter.permissions.PermissionsEditorActivity")
                    .putExtra("extra_pkgname", packageName),
            ),
        )
        else -> emptyList()
    }

    companion object {
        private const val XIAOMI_SECURITY = "com.miui.securitycenter"

        /** The maker of this phone. A phone with a replaced system can still report its old maker. */
        fun own(): PhoneMaker = of(Build.MANUFACTURER)

        /** Some makers add more words, such as "INFINIX MOBILITY LIMITED". Only the first word counts. */
        fun of(manufacturer: String?): PhoneMaker {
            val name = manufacturer.orEmpty().trim().lowercase(Locale.ROOT).split(' ', '-', '_').first()
            return entries.firstOrNull { name in it.names } ?: OTHER
        }

        /** The page of this app in the system settings. Every Android phone has it. */
        fun appInfo(packageName: String): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    }
}
