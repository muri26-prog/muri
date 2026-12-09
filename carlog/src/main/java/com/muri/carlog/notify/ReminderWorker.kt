package com.muri.carlog.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.muri.carlog.MainActivity
import com.muri.carlog.core.ReminderEngine
import com.muri.carlog.core.ReminderSettings
import com.muri.carlog.core.Status
import com.muri.carlog.storage.Store
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/**
 * Checks every vehicle once a day and posts one notification per vehicle for reminders that are
 * overdue or due soon. The same reminder is repeated at most once a week, or when it becomes overdue.
 */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val store = Store(ctx)
        val data = store.load()
        val prefs = ctx.getSharedPreferences("carlog_notified", Context.MODE_PRIVATE)
        val today = LocalDate.now()
        val settings = ReminderSettings(store.soonDays, store.soonKm)
        val seen = mutableSetOf<String>()

        for (vehicle in data.vehicles) {
            val due = ReminderEngine.reminders(vehicle, data.records, today, settings)
                .filter { it.status == Status.OVERDUE || it.status == Status.DUE_SOON || isInsight(it.key) }
            val fresh = due.filter { r ->
                val key = "${vehicle.id}/${r.key}"
                seen += key
                val last = prefs.getString(key, null)?.split('|')
                // A recall or a known fault is announced once; it stays listed in the app until marked as checked.
                if (isInsight(r.key)) return@filter last == null
                val lastStatus = last?.getOrNull(0)
                val lastDate = last?.getOrNull(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                lastDate == null || lastStatus != r.status.name || ChronoUnit.DAYS.between(lastDate, today) >= REPEAT_DAYS
            }
            if (fresh.isEmpty()) continue
            if (postNotification(ctx, vehicle.id, vehicle.title, due.map { "${it.status.label}: ${it.title}" })) {
                prefs.edit().apply { fresh.forEach { putString("${vehicle.id}/${it.key}", "${it.status.name}|$today") } }.apply()
            }
        }
        // Forget reminders that are no longer due, so they notify again next time they come up.
        prefs.edit().apply { prefs.all.keys.filter { it !in seen }.forEach { remove(it) } }.apply()
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "reminders"
        private const val REPEAT_DAYS = 7L
        private const val PERIODIC = "daily-reminders"
        const val EXTRA_VEHICLE = "vehicleId"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Re-checks right away, e.g. after a new record or a km update. */
        fun runNow(context: Context) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork("reminders-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>().build())
        }

        fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(CHANNEL, "Opomniki za vzdrževanje", NotificationManager.IMPORTANCE_DEFAULT)
                channel.description = "Servis, menjave, pnevmatike, registracija in zavarovanje"
                context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            }
        }

        /** Returns false when notifications are not allowed. */
        fun postNotification(context: Context, vehicleId: String, title: String, lines: List<String>): Boolean {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return false
            createChannel(context)
            val intent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_VEHICLE, vehicleId)
            val pending = PendingIntent.getActivity(
                context, vehicleId.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val style = NotificationCompat.InboxStyle()
            lines.take(6).forEach { style.addLine(it) }
            val count = lines.size
            val summary = when (count) { 1 -> "1 opomnik"; 2 -> "2 opomnika"; 3, 4 -> "$count opomniki"; else -> "$count opomnikov" }
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("$title: $summary")
                .setContentText(lines.firstOrNull().orEmpty())
                .setStyle(style)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            return runCatching { NotificationManagerCompat.from(context).notify(vehicleId.hashCode(), notification) }.isSuccess
        }
    }

    private fun isInsight(key: String) = key.startsWith("recalls-") || key.startsWith("issue-")
}
