package app.sunalarm.widget

import androidx.compose.ui.graphics.Color
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import app.sunalarm.MainActivity
import app.sunalarm.R
import app.sunalarm.alarm.AlarmScheduler
import app.sunalarm.data.LookChoice
import app.sunalarm.data.LookStore
import app.sunalarm.data.SettingsStore
import app.sunalarm.ui.SunColors
import app.sunalarm.ui.dateFormat
import app.sunalarm.ui.formatTime
import app.sunalarm.ui.locale
import app.sunalarm.ui.shortDate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

/**
 * The home screen widget: the next ring and the next sunrise.
 *
 * It only reads and never touches an alarm. Like the ringing screen it runs in its own process,
 * so a problem here cannot stop the sound. Nothing runs between two updates. An update comes
 * - from [refresh], after the app has set its system alarms: a restart, a new clock or time zone, an edited, skipped, snoozed or finished ring,
 * - from a system alarm that does not wake the phone, when the shown sunrise or ring is over,
 * - from Android, when the widget is added or resized, and when the language changes.
 */
class SunWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_REFRESH, Intent.ACTION_LOCALE_CHANGED -> quietly { update(context, widgetIds(context)) }
            else -> quietly { super.onReceive(context, intent) }
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context, ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) =
        update(context, intArrayOf(id))

    /** The last widget was removed. */
    override fun onDisabled(context: Context) = context.getSystemService(AlarmManager::class.java).cancel(refreshLater(context))

    private fun update(context: Context, ids: IntArray) {
        if (ids.isEmpty()) return
        val facts = readFacts(context)
        val manager = AppWidgetManager.getInstance(context)
        // First, so that a widget that cannot be drawn now is tried again.
        quietly { planNextUpdate(context, facts.outdatedAt) }
        ids.forEach { id ->
            try {
                manager.updateAppWidget(id, WidgetViews(context, facts).pictures(sizes(manager.getAppWidgetOptions(id))))
            } catch (_: Exception) {
                quietly { manager.updateAppWidget(id, WidgetViews(context, facts).wordsOnly()) }
            } catch (_: OutOfMemoryError) {
                quietly { manager.updateAppWidget(id, WidgetViews(context, facts).wordsOnly()) }
            }
        }
    }

    /** Not a wake-up alarm: while the screen is off nobody looks, and Android delivers it when the phone is awake again. */
    @SuppressLint("MissingPermission") // USE_EXACT_ALARM is in the manifest, and the line below asks first.
    private fun planNextUpdate(context: Context, at: Instant) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExact(AlarmManager.RTC, at.toEpochMilli(), refreshLater(context))
        } else {
            alarms.set(AlarmManager.RTC, at.toEpochMilli(), refreshLater(context))
        }
    }

    companion object {
        const val ACTION_REFRESH = "app.sunalarm.action.WIDGET_REFRESH"

        /**
         * Called after the system alarms are set. It only sends a message to the widget's process, and only if
         * there is a widget. Whatever goes wrong here stays here.
         */
        fun refresh(context: Context) = quietly {
            // Before the first unlock Android refuses this question. It updates all widgets itself after the unlock.
            if (widgetIds(context).isNotEmpty()) context.sendBroadcast(refreshIntent(context))
        }

        internal fun widgetIds(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, SunWidget::class.java))

        /** The only question to the scheduler. Home asks the same one. */
        internal fun readFacts(context: Context): WidgetFacts =
            WidgetFacts.of(AlarmScheduler(context).upcoming(), SettingsStore(context).load(), Instant.now(), ZoneId.systemDefault())

        private fun refreshIntent(context: Context) = Intent(context, SunWidget::class.java).setAction(ACTION_REFRESH)

        private fun refreshLater(context: Context): PendingIntent =
            PendingIntent.getBroadcast(context, 0, refreshIntent(context), PendingIntent.FLAG_IMMUTABLE)

        /** The sizes the launcher will show, such as upright and sideways. */
        internal fun sizes(options: Bundle?): List<SizeF> {
            val exact = options?.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java).orEmpty()
            fun size(width: String, height: String) = SizeF(options?.getInt(width)?.toFloat() ?: 0f, options?.getInt(height)?.toFloat() ?: 0f)
            // Launchers that do not list the sizes give the limits instead: upright is narrow and high, sideways wide and low.
            val limits = listOf(
                size(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                size(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
            )
            fun List<SizeF>.usable() = filter { it.width in 1f..4_000f && it.height in 1f..4_000f }.distinct().take(MOST_SIZES)
            return exact.usable().ifEmpty { limits.usable() }.ifEmpty { listOf(SizeF(320f, 150f)) }
        }

        /** Android takes at most 16. */
        private const val MOST_SIZES = 8

        private inline fun quietly(action: () -> Unit) {
            runCatching(action)
        }
    }
}

/**
 * Turns the facts into words and pictures for the launcher. When the [look] follows the phone, both the light and the dark
 * version go along and the launcher shows the right one. The app is not told when the phone changes between them.
 */
internal class WidgetViews(
    private val context: Context,
    private val facts: WidgetFacts,
    private val look: LookChoice = LookStore(context).load(),
) {
    private val zone = ZoneId.systemDefault()
    private val words = words()

    /** Weekday and date instead of "tomorrow", so the words stay true even if an update comes late. */
    private fun words(): WidgetWords {
        val (label, big) = when (val ring = facts.ring) {
            is NextRing.At -> {
                // "Rings again" is at most some minutes away, so it needs no date.
                val label = if (ring.again) R.string.rings_again else R.string.widget_alarm
                context.getString(label, shortDate(context, date(ring.time))) to formatTime(context, ring.time, zone)
            }
            NextRing.Off -> "" to context.getString(R.string.no_alarm_on)
            NextRing.Unknown -> "" to context.getString(R.string.widget_check)
        }
        val sunrise = when (val rise = facts.sunrise) {
            is NextSunrise.At -> context.getString(
                R.string.widget_sunrise, date(rise.time).dayOfWeek.getDisplayName(TextStyle.SHORT, locale(context)),
                formatTime(context, rise.time, zone),
            )
            NextSunrise.None -> context.getString(R.string.widget_no_sunrise)
            NextSunrise.NoPlace -> context.getString(R.string.no_place)
            NextSunrise.Hidden -> ""
        }
        return WidgetWords(label, big, sunrise)
    }

    /** For the screen reader. */
    private fun spoken(): String {
        val ring = when (val ring = facts.ring) {
            is NextRing.At -> {
                val time = formatTime(context, ring.time, zone)
                if (ring.again) {
                    context.getString(R.string.day_and_time, context.getString(R.string.rings_again), time)
                } else {
                    context.getString(R.string.next_alarm, context.getString(R.string.day_and_time, longDate(date(ring.time)), time))
                }
            }
            else -> words.big
        }
        return listOf(ring, words.sunrise).filter { it.isNotEmpty() }.joinToString(". ")
    }

    private fun date(time: Instant): LocalDate = time.atZone(zone).toLocalDate()

    private fun longDate(date: LocalDate): String {
        val locale = locale(context)
        return dateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM"), locale).format(date)
    }

    fun pictures(sizes: List<SizeF>): RemoteViews {
        val metrics = context.resources.displayMetrics
        val painter = WidgetPainter(context)
        val layouts = sizes.associateWith { painter.layout(it, words, facts.fromSunrise) }
        val screen = metrics.widthPixels.toLong() * metrics.heightPixels
        val scale = metrics.density *
            WidgetLayout.pictureScale(layouts.values.map { it.width to it.height }, metrics.density, screen, if (look == LookChoice.SYSTEM) 2 else 1)
        val views = layouts.mapValues { (_, layout) ->
            views().apply {
                if (look == LookChoice.SYSTEM) {
                    val (light, dark) = listOf(false, true).map { Icon.createWithBitmap(painter.paint(layout, facts.fromSunrise, scale, it)) }
                    setIcon(R.id.widget_picture, "setImageIcon", light, dark)
                } else {
                    setImageViewBitmap(R.id.widget_picture, painter.paint(layout, facts.fromSunrise, scale, look == LookChoice.DARK))
                }
            }
        }
        return views.values.singleOrNull() ?: RemoteViews(views)
    }

    /** Plain text in the font of the phone, if the picture cannot be made. */
    fun wordsOnly(): RemoteViews = views().apply {
        setViewVisibility(R.id.widget_picture, View.GONE)
        setViewVisibility(R.id.widget_words, View.VISIBLE)
        mapOf(R.id.widget_label to words.label, R.id.widget_big to words.big, R.id.widget_sunrise to words.sunrise).forEach { (id, text) ->
            setTextViewText(id, text)
            color(id, "setTextColor") { it.ink }
            setViewVisibility(id, if (text.isEmpty()) View.GONE else View.VISIBLE)
        }
    }

    private fun RemoteViews.color(id: Int, method: String, part: (SunColors) -> Color) {
        val (light, dark) = listOf(false, true).map { part(SunColors.at(facts.fromSunrise, look.isDark(phoneIsDark = it))).toArgb() }
        setColorInt(id, method, light, dark)
    }

    private fun views() = RemoteViews(context.packageName, R.layout.sun_widget).apply {
        color(android.R.id.background, "setBackgroundColor") { it.sky }
        setContentDescription(android.R.id.background, spoken())
        val open = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        setOnClickPendingIntent(
            android.R.id.background, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE),
        )
    }
}
