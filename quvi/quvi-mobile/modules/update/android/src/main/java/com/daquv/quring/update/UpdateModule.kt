package com.daquv.quring.update

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import expo.modules.kotlin.exception.Exceptions
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class UpdateModule : Module() {
  private val context: Context
    get() = appContext.reactContext ?: throw Exceptions.ReactContextLost()

  override fun definition() = ModuleDefinition {
    Name("QuringUpdate")

    // The page is to be asked again what it holds.
    Events("askPage")

    Function("look") { server: String, user: String? ->
      Updater.look(context, server, user)
    }

    Function("settled") { clear: Boolean -> Updater.settled(context, clear) }

    // The first coming to the front may be told before this module is there to hear it.
    OnCreate {
      Updater.asksPage = { sendEvent("askPage", emptyMap<String, Any?>()) }
      val activity = appContext.currentActivity
      if ((activity as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.RESUMED) cameToFront()
    }
    OnActivityEntersForeground { cameToFront() }
    OnActivityEntersBackground { Updater.wentBehind(context) }
    OnActivityDestroys { Updater.closed() }
  }

  private fun cameToFront() {
    Updater.cameToFront(appContext.currentActivity)
    UpdateNotice.clear(context)
  }
}
