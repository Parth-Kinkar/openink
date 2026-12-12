package io.github.parthkinkar.openink.tasks

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.MainActivity
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.storage.TaskStore

/**
 * Due-time reminders: one Android alarm per open task with a date (at its time, or 9:00 without
 * one). Alarms are set again after every change and when the tablet restarts. Exact alarms are used
 * when Android allows them; otherwise the reminder may come a few minutes late.
 */
object TaskReminders {
    private const val CHANNEL = "task_reminders"
    private const val PREFS = "task_reminders"
    const val ACTION_FIRE = "io.github.parthkinkar.openink.TASK_REMINDER"
    const val ACTION_DONE = "io.github.parthkinkar.openink.TASK_DONE"
    const val EXTRA_TASK = "taskId"
    /** MainActivity opens the Tasks page when started with this. */
    const val EXTRA_OPEN_TASKS = "openTasks"

    /** Whether Android lets us post notifications (Android 13+ asks the user). */
    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun schedule(context: Context, state: TaskStore.State) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val wanted = state.open.mapNotNull { t -> t.remindAt()?.takeIf { it > now }?.let { t.id to it } }.toMap()
        val before = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
        val edit = prefs.edit()
        // Cancel alarms of tasks that are done, deleted or moved.
        for ((id, at) in before) if (wanted[id] != at) {
            am.cancel(pending(context, id, ACTION_FIRE, PendingIntent.FLAG_NO_CREATE) ?: continue)
            edit.remove(id)
        }
        // Set every wanted alarm again (not only new ones): an app update, a force stop or a
        // restart clears Android's alarms without telling us. Setting the same one again replaces it.
        for ((id, at) in wanted) {
            val pi = pending(context, id, ACTION_FIRE, PendingIntent.FLAG_UPDATE_CURRENT) ?: continue
            val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60_000L, pi)
            edit.putLong(id, at)
        }
        edit.apply()
    }

    private fun pending(context: Context, taskId: String, action: String, flags: Int): PendingIntent? {
        val intent = Intent(context, TaskReminderReceiver::class.java).setAction(action).putExtra(EXTRA_TASK, taskId)
            .setData(android.net.Uri.parse("openink-task://$taskId")) // one alarm per task
        return PendingIntent.getBroadcast(context, 0, intent, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun show(context: Context, taskId: String) {
        val app = context.applicationContext as OpeninkApp
        val task = app.tasks.state.value.task(taskId)?.takeIf { !it.done } ?: return
        if (!allowed(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(
            context, taskId.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_TASKS, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val done = pending(context, taskId, ACTION_DONE, PendingIntent.FLAG_UPDATE_CURRENT)
        val text = buildList {
            task.dueMinute?.let { add(TaskFormat.time(it)) }
            task.link?.let { l -> app.library.state.value.notebook(l.notebookId)?.let { add(TaskFormat.linkLabel(it.title, l)) } }
        }.joinToString(" · ").ifEmpty { "Due today" }
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_task)
            .setContentTitle(task.title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .apply { if (done != null) addAction(0, "Mark done", done) }
            .build()
        nm.notify(taskId.hashCode(), n)
    }
}

/** Fires reminders, handles "Mark done", and sets the alarms again after a restart. */
class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as OpeninkApp
        val id = intent.getStringExtra(TaskReminders.EXTRA_TASK)
        when (intent.action) {
            TaskReminders.ACTION_FIRE -> if (id != null) TaskReminders.show(context, id)
            TaskReminders.ACTION_DONE -> if (id != null) {
                ContextCompat.getMainExecutor(context).execute { app.tasks.setDone(id, true) }
                context.getSystemService(NotificationManager::class.java).cancel(id.hashCode())
            }
            // Boot / app update: alarms are gone, set them again (OpeninkApp.onCreate already did).
            else -> TaskReminders.schedule(context, app.tasks.state.value)
        }
    }
}
