package com.daquv.quring.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The phone started again, or the app was replaced by a newer one: the link comes back without the app being opened. */
class LinkStarter : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) LinkService.start(context)
  }
}

/** Wakes the link when it is time to look at it; an app's own timers stand still while the phone sleeps. */
class LinkAlarm : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) = LinkService.wake(context)
}
