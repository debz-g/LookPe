package dev.redfox.lookpe.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Checks every ten minutes that LookPe is still reading PhonePe, and starts it again if HyperOS
 * stopped it. It is an exact alarm, not WorkManager: HyperOS delayed the hourly WorkManager check by
 * hours (a stop at 6:32 PM was only noticed at 9:09 PM), while alarms still fire.
 *
 * Alarms are wiped by an app update, a reboot and a force-stop, so it is re-armed on app open, on
 * boot, after an update (MidnightReceiver) and whenever the listener connects.
 */
object ListenerWatchdog {
    const val INTERVAL_MS = 10 * 60_000L

    fun schedule(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = System.currentTimeMillis() + INTERVAL_MS
        val intent = pendingIntent(context)
        if (alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    private fun pendingIntent(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, ListenerWatchdogReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

class ListenerWatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        ListenerWatchdog.schedule(app) // first, so one failed check never ends the chain
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                // A shorter wait than the hourly check: a receiver has to finish within seconds.
                ListenerHealth.check(app, settleMs = 8_000)
            } finally {
                pending.finish()
            }
        }
    }
}
