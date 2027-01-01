package com.daquv.quring.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** What became of an install. */
class UpdateResult : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val end = goAsync()
    Updater.run(context, end::finish) { app, store -> Updater.result(app, store, intent) }
  }
}

/** Time to see whether the version waiting may go in. */
class UpdateAlarm : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val end = goAsync()
    Updater.run(context, end::finish) { app, store -> Updater.tryNow(app, store) }
  }
}

/** The new version's first moment, or the phone started again and has forgotten the alarm. */
class UpdateStarter : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val replaced = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
    if (!replaced && intent.action != Intent.ACTION_BOOT_COMPLETED) return
    val end = goAsync()
    Updater.run(context, end::finish) { app, store -> if (replaced) Updater.replaced(app, store) else Updater.started(app, store) }
  }
}
