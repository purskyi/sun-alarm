package app.sunalarm

import android.app.Application
import app.sunalarm.alarm.Notifications
import app.sunalarm.clock.TimerNotifications

class SunAlarmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Runs in both processes and before the first unlock, so it must not touch private storage.
        Notifications.createChannels(this)
        TimerNotifications.createChannels(this)
    }
}
