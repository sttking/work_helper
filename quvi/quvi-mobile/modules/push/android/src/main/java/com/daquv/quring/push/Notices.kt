package com.daquv.quring.push

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

internal object Notices {
  private const val CHANNEL = "quring"
  private const val LINK_CHANNEL = "quring-link"
  const val LINK_ID = 7
  private const val NEWS_ID = 1

  fun canShow(context: Context): Boolean {
    if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
    val channel = manager(context).getNotificationChannel(CHANNEL)
    return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
  }

  fun show(context: Context, kind: String, path: String) {
    if (!canShow(context)) return
    channel(context)
    val at = System.currentTimeMillis()
    // Read back by src/core/push.ts; `n` keeps one press from being followed twice.
    val open = Uri.Builder().scheme("quring").authority("open").appendQueryParameter("path", path)
      .appendQueryParameter("n", at.toString()).build()
    val press = PendingIntent.getActivity(
      context, 0,
      Intent(Intent.ACTION_VIEW, open).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
    )
    val words = Spoken.say(
      context,
      when (kind) {
        "waiting" -> R.string.quring_push_waiting
        "message" -> R.string.quring_push_message
        "answer" -> R.string.quring_push_answer
        "call" -> R.string.quring_push_call
        "test" -> R.string.quring_push_test
        else -> R.string.quring_push_other
      }
    )
    val notice = NotificationCompat.Builder(context, CHANNEL)
      .setSmallIcon(R.drawable.quring_push)
      .setContentTitle(context.applicationInfo.loadLabel(context.packageManager))
      .setContentText(words)
      .setContentIntent(press)
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setDefaults(NotificationCompat.DEFAULT_ALL)
      .build()
    // A later piece of news of the same conversation takes the place of the earlier one; an agent's call does not.
    manager(context).notify(if (kind == "call") "$path#$at" else path, NEWS_ID, notice)
  }

  /** News only; the link's own line stays. */
  fun clear(context: Context) = manager(context).activeNotifications.filter { it.id == NEWS_ID }.forEach { manager(context).cancel(it.tag, it.id) }

  /** The line Android wants shown while the link is held: silent, and the person may hide its channel. */
  fun link(context: Context): Notification {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(LINK_CHANNEL, Spoken.say(context, R.string.quring_link_channel), NotificationManager.IMPORTANCE_LOW)
      channel.setShowBadge(false)
      manager(context).createNotificationChannel(channel)
    }
    val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
      ?.let { PendingIntent.getActivity(context, 1, it, PendingIntent.FLAG_IMMUTABLE) }
    return NotificationCompat.Builder(context, LINK_CHANNEL)
      .setSmallIcon(R.drawable.quring_push)
      .setContentTitle(Spoken.say(context, R.string.quring_link))
      .setContentIntent(open)
      .setOngoing(true)
      .setSilent(true)
      .setShowWhen(false)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
      .build()
  }

  private fun channel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    manager(context).createNotificationChannel(
      NotificationChannel(CHANNEL, Spoken.say(context, R.string.quring_push_channel), NotificationManager.IMPORTANCE_HIGH)
    )
  }

  private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
}
