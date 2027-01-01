package com.daquv.quring.push

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import java.lang.ref.WeakReference

class PushModule : Module() {
  private val context: Context
    get() = appContext.reactContext ?: throw Exceptions.ReactContextLost()

  // The exemption is what the app is for where no push service can be used; Google Play, which forbids asking, is not used.
  @SuppressLint("BatteryLife")
  override fun definition() = ModuleDefinition {
    Name("QuringPush")

    Constant("phoneName") { Build.MODEL ?: "Android" }

    Function("canShow") { Notices.canShow(context) }

    Function("firstAsk") { what: String -> LinkSettings.firstAsk(context, what) }

    Function("keyFor") { server: String ->
      if (LinkSettings.server(context).let { it != null && it != server }) LinkService.stop(context)
      LinkSettings.keyFor(context, server)
    }

    Function("speak") { language: String ->
      // Said again in it: the line that stands while the link is held.
      if (Spoken.keep(context, language)) LinkService.start(context)
    }

    // The server took the key.
    Function("start") {
      LinkSettings.turn(context, true)
      LinkService.start(context)
    }

    // Another server: the key goes, so the old one cannot ring this phone.
    Function("stop") {
      LinkSettings.forget(context)
      LinkService.stop(context)
    }

    // Android's own question. Without the exemption the link sleeps with the phone and news comes when it wakes.
    Function("askToStayAwake") {
      val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
      if (!power.isIgnoringBatteryOptimizations(context.packageName)) {
        runCatching {
          (appContext.currentActivity ?: throw Exceptions.MissingActivity()).startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
          )
        }
      }
    }

    // The first coming to the front may be told before this module is there to hear it.
    OnCreate {
      if ((appContext.currentActivity as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.RESUMED) cameToFront()
    }
    OnActivityEntersForeground { cameToFront() }
    OnActivityDestroys { screen = WeakReference(null) }
  }

  private fun cameToFront() {
    screen = WeakReference(appContext.currentActivity)
    Notices.clear(context)
    LinkService.start(context)
  }

  companion object {
    @Volatile
    private var screen = WeakReference<Activity>(null)

    /** Asked of the screen itself: React Native may tell of a coming to the front after the leaving that followed it. */
    val inFront get() = (screen.get() as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.RESUMED
  }
}
