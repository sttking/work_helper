package com.daquv.quring.push

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import java.security.SecureRandom

/**
 * What the link needs when no page of the server is there: after a reboot, an update, or Android ending the process. The key opens
 * the notification link and nothing else; the server keeps only its digest, under the sign-in that registered it.
 */
internal object LinkSettings {
  const val EVERY_MAX_S = 240
  const val EVERY_MIN_S = 45
  private const val SHOWN_MAX = 200

  private fun kept(context: Context): SharedPreferences = context.getSharedPreferences("quring-link", Context.MODE_PRIVATE)

  /** The key for this server. Another server gets another key, so neither can ring in the other's name. */
  fun keyFor(context: Context, server: String): String {
    val prefs = kept(context)
    prefs.getString("key", null)?.let { if (prefs.getString("server", null) == server) return it }
    val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
    val key = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    prefs.edit().remove("on").remove("shown").putString("server", server).putString("key", key).commit()
    return key
  }

  fun server(context: Context): String? = kept(context).getString("server", null)
  fun key(context: Context): String? = kept(context).getString("key", null)

  /** Whether the server took the key and has not refused it since. */
  fun isOn(context: Context): Boolean = kept(context).getBoolean("on", false)
  fun turn(context: Context, on: Boolean) { kept(context).edit().putBoolean("on", on).commit() }

  fun forget(context: Context) { kept(context).edit().remove("on").remove("shown").remove("server").remove("key").commit() }

  /** The seconds between two words of the server on an idle link. Something in between may cut a link that is silent longer. */
  fun every(context: Context): Int = kept(context).getInt("every", EVERY_MAX_S)
  fun setEvery(context: Context, seconds: Int) { kept(context).edit().putInt("every", seconds.coerceIn(EVERY_MIN_S, EVERY_MAX_S)).apply() }

  /** Whether this notice is new here. The answer to the server may be lost on the way, and then the same one comes again. */
  @Synchronized
  fun firstTime(context: Context, id: String): Boolean {
    val shown = kept(context).getString("shown", "")!!.split(',').filter { it.isNotEmpty() }
    if (id in shown) return false
    kept(context).edit().putString("shown", (shown + id).takeLast(SHOWN_MAX).joinToString(",")).commit()
    return true
  }

  /** Once an installation: a person who refused is not asked again. */
  fun firstAsk(context: Context, what: String): Boolean {
    if (kept(context).getBoolean("asked-$what", false)) return false
    kept(context).edit().putBoolean("asked-$what", true).commit()
    return true
  }
}
