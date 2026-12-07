package `is`.xyz.mpv.live

import `is`.xyz.mpv.MPVActivity
import `is`.xyz.mpv.R
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.text.DateFormat
import java.util.Date

/** Programme reminders: a notification a few minutes before a programme starts; tapping it plays the channel. */
object Reminder {
    private const val LEAD_MS = 2L * 60 * 1000

    /** @return false when the programme has already started */
    fun schedule(ctx: Context, ch: Channel, p: Programme): Boolean {
        val now = System.currentTimeMillis()
        if (p.start <= now) return false
        val at = maxOf(now + 3000, p.start - LEAD_MS)
        val i = Intent(ctx, ReminderReceiver::class.java)
            .putExtra("title", p.title)
            .putExtra("channel", ch.name)
            .putExtra("url", ch.url)
            .putExtra("start", p.start)
        val id = (ch.url + p.start).hashCode()
        val pi = PendingIntent.getBroadcast(ctx, id, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        return true
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: return
        val channel = intent.getStringExtra("channel") ?: ""
        val url = intent.getStringExtra("url") ?: return
        val start = intent.getLongExtra("start", 0L)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CH, ctx.getString(R.string.nazara_rem_channel), NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val play = Intent(ctx, MPVActivity::class.java)
        play.action = Intent.ACTION_VIEW
        play.data = Uri.parse(url)
        play.putExtra("title", channel)
        play.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            ctx, (url + start).hashCode(), play, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(start))
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_movie)
            .setContentTitle(ctx.getString(R.string.nazara_rem_title, title))
            .setContentText(ctx.getString(R.string.nazara_rem_text, channel, time))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify((url + start).hashCode(), n)
    }

    companion object {
        private const val CH = "nazara_reminders"
    }
}
