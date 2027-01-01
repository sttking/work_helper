package com.daquv.quring.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.daquv.quring.push.R as PushR
import com.daquv.quring.push.Spoken

/** Tells the person that the app is a newer one than they left. Silent, on a channel of its own: only news rings (MOB-C7). */
internal object UpdateNotice {
  private const val CHANNEL = "quring-update"
  // Beside the ids of the push module's Notices.
  private const val ID = 8

  fun show(context: Context, version: String) {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(CHANNEL, Spoken.say(context, R.string.quring_update_channel), NotificationManager.IMPORTANCE_LOW)
      channel.setShowBadge(false)
      manager(context).createNotificationChannel(channel)
    }
    val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
      ?.let { PendingIntent.getActivity(context, 3, it, PendingIntent.FLAG_IMMUTABLE) }
    val name = context.applicationInfo.loadLabel(context.packageManager)
    manager(context).notify(ID, NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(PushR.drawable.quring_push)
      .setContentTitle(Spoken.say(context, R.string.quring_updated, name, version))
      .setContentIntent(open)
      .setAutoCancel(true)
      .setSilent(true)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .build())
  }

  fun clear(context: Context) = manager(context).cancel(ID)

  private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
