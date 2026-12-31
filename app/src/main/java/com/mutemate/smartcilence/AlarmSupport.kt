package com.mutemate.smartsilence

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** A user-created alarm. days use Calendar.MONDAY..Calendar.SUNDAY (2..1). */
data class UserAlarm(
    val id: Long,
    val name: String,
    val minutes: Int,
    val days: Set<Int>,
    val enabled: Boolean = true,
    val snoozeMinutes: Int = 5
)

object AlarmStore {
    private const val PREF = "mutemate_alarm_list"
    private const val KEY = "items"

    fun load(context: Context): MutableList<UserAlarm> {
        val prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
        if (raw == null) {
            val old = context.getSharedPreferences("mutemate_alarm", Context.MODE_PRIVATE)
            if (old.getBoolean("enabled", false)) {
                val migrated = mutableListOf(UserAlarm(7400L, "Daily alarm", old.getInt("minutes", 420),
                    setOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)))
                save(context, migrated)
                old.edit().putBoolean("enabled", false).apply()
                return migrated
            }
            return mutableListOf()
        }
        return try {
            val a = JSONArray(raw)
            MutableList(a.length()) { i ->
                val o = a.getJSONObject(i)
                val d = o.getJSONArray("days")
                UserAlarm(o.getLong("id"), o.optString("name", "Alarm"), o.getInt("minutes"),
                    (0 until d.length()).map { d.getInt(it) }.toSet(), o.optBoolean("enabled", true), o.optInt("snooze", 5))
            }
        } catch (_: Exception) { mutableListOf() }
    }

    fun save(context: Context, alarms: List<UserAlarm>) {
        val a = JSONArray()
        alarms.forEach { alarm ->
            val d = JSONArray(); alarm.days.sorted().forEach { d.put(it) }
            a.put(JSONObject().put("id", alarm.id).put("name", alarm.name).put("minutes", alarm.minutes)
                .put("days", d).put("enabled", alarm.enabled).put("snooze", alarm.snoozeMinutes))
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY, a.toString()).apply()
    }
}

object AlarmNotifications {
    const val CHANNEL_ID = "mutemate_alarm_channel_v2"

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            val channel = NotificationChannel(CHANNEL_ID, "MuteMate alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alarm notifications from MuteMate"
                setSound(sound, attrs)
                enableVibration(true)
            }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    fun show(context: Context, alarm: UserAlarm, snooze: Boolean = true) {
        createChannel(context)
        val stop = PendingIntent.getBroadcast(context, alarm.id.hashCode(),
            Intent(context, AlarmDismissReceiver::class.java).putExtra("notification_id", alarm.id.hashCode()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(alarm.name.ifBlank { "MuteMate alarm" })
            .setContentText("Alarm is ringing")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(false)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stop)
        if (snooze) {
            val snoozePi = PendingIntent.getBroadcast(context, alarm.id.hashCode() + 100000,
                Intent(context, AlarmSnoozeReceiver::class.java).putExtra("alarm_id", alarm.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_lock_idle_alarm, "Snooze ${alarm.snoozeMinutes} min", snoozePi)
        }
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(alarm.id.hashCode(), builder.build())
    }
}

object AlarmScheduler {
    private fun requestCode(id: Long) = (id xor (id ushr 32)).toInt()
    private fun pending(context: Context, id: Long): PendingIntent = PendingIntent.getBroadcast(context, requestCode(id),
        Intent(context, AlarmReceiver::class.java).putExtra("alarm_id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun refresh(context: Context, alarm: UserAlarm) {
        cancel(context, alarm.id)
        if (!alarm.enabled || alarm.days.isEmpty()) return
        scheduleNext(context, alarm)
    }

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, id)
        am.cancel(pi); pi.cancel()
        val snoozePi = PendingIntent.getBroadcast(context, requestCode(id) + 200000,
            Intent(context, AlarmSnoozeReceiver::class.java).putExtra("alarm_id", id).putExtra("fire_snooze", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        am.cancel(snoozePi); snoozePi.cancel()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id.hashCode())
    }

    private fun nextTime(alarm: UserAlarm): Long? {
        val now = Calendar.getInstance()
        for (offset in 0..7) {
            val c = Calendar.getInstance().apply {
                timeInMillis = now.timeInMillis
                add(Calendar.DAY_OF_YEAR, offset)
                set(Calendar.HOUR_OF_DAY, alarm.minutes / 60)
                set(Calendar.MINUTE, alarm.minutes % 60)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            if (c.get(Calendar.DAY_OF_WEEK) in alarm.days && c.timeInMillis > now.timeInMillis) return c.timeInMillis
        }
        return null
    }

    fun scheduleNext(context: Context, alarm: UserAlarm) {
        val time = nextTime(alarm) ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        try {
            if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, pending(context, alarm.id))
            else am.setExact(AlarmManager.RTC_WAKEUP, time, pending(context, alarm.id))
        } catch (_: SecurityException) { }
    }

    fun snooze(context: Context, alarm: UserAlarm) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(context, requestCode(alarm.id) + 200000,
            Intent(context, AlarmSnoozeReceiver::class.java).putExtra("alarm_id", alarm.id).putExtra("fire_snooze", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val at = System.currentTimeMillis() + alarm.snoozeMinutes * 60_000L
        try {
            if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setExact(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (_: SecurityException) { }
    }

    fun restore(context: Context) { AlarmStore.load(context).forEach { refresh(context, it) } }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getLongExtra("alarm_id", -1L) ?: -1L
        val alarm = AlarmStore.load(context).firstOrNull { it.id == id && it.enabled } ?: return
        AlarmNotifications.show(context, alarm)
        AlarmScheduler.scheduleNext(context, alarm)
    }
}

class AlarmSnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getLongExtra("alarm_id", -1L) ?: -1L
        val alarm = AlarmStore.load(context).firstOrNull { it.id == id } ?: return
        if (intent?.getBooleanExtra("fire_snooze", false) == true) AlarmNotifications.show(context, alarm, snooze = false)
        else {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(alarm.id.hashCode())
            AlarmScheduler.snooze(context, alarm)
        }
    }
}

class AlarmDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getIntExtra("notification_id", -1) ?: -1
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
    }
}
