package com.daquv.quring.update

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONArray

/** What is known of the version waiting, and the lines about it not yet sent. Both outlive the process, which every install ends. */
internal class UpdateStore(context: Context) {
  private val kept: SharedPreferences = context.getSharedPreferences("quring-update", Context.MODE_PRIVATE)

  var server: String?
    get() = kept.getString("server", null)
    set(v) = put { putString("server", v) }
  var user: String?
    get() = kept.getString("user", null)
    set(v) = put { putString("user", v) }
  var lookedAt: Long
    get() = kept.getLong("lookedAt", 0)
    set(v) = put { putLong("lookedAt", v) }

  /** The version this phone ran when the app last looked. */
  var ran: String?
    get() = kept.getString("ran", null)
    set(v) = put { putString("ran", v) }

  /** The version received and checked. */
  var ready: String?
    get() = kept.getString("ready", null)
    set(v) = put { putString("ready", v) }

  /** When something happened to a version. */
  fun at(what: String, version: String): Long? = kept.getLong("$what-$version", 0).takeIf { it > 0 }
  fun mark(what: String, version: String) = put { putLong("$what-$version", System.currentTimeMillis()) }
  fun unmark(what: String, version: String) = put { remove("$what-$version") }

  /** Nothing of an older version is of use once another runs or is received. */
  fun forgetAllBut(version: String?) = put {
    for (key in kept.all.keys) if (MARKS.any { key.startsWith("$it-") } && !key.endsWith("-$version")) remove(key)
  }

  @Synchronized
  fun say(level: String, message: String) {
    // The same reason at every look is said once.
    if (kept.getString("said", null) == message) return
    val device = deviceName()
    val line = "${now()} $level [$device] phone app: ${message.replace(Regex("[\\r\\n]+"), " ").take(500)}"
    put { putString("said", message).putString("lines", JSONArray((lines() + line).takeLast(LINES_MAX)).toString()) }
  }

  @Synchronized
  fun lines(): List<String> = runCatching {
    JSONArray(kept.getString("lines", "[]")).let { a -> List(a.length()) { a.getString(it) } }
  }.getOrDefault(emptyList())

  @Synchronized
  fun sent(lines: List<String>) = put { putString("lines", JSONArray(lines().filter { it !in lines }).toString()) }

  /** Another person or server: what was written under one is never sent to the other. */
  @Synchronized
  fun belongsTo(server: String, user: String?) {
    if (this.server != null && (this.server != server || (user != null && this.user != null && this.user != user))) {
      put { remove("lines").remove("said").remove("user").remove("lookedAt") }
    }
    this.server = server
    if (user != null) this.user = user
  }

  private fun put(change: SharedPreferences.Editor.() -> Unit) { kept.edit().apply(change).commit() }

  companion object {
    private const val LINES_MAX = 100
    private val MARKS = listOf("known", "failed", "asked", "question", "refused")

    private fun now() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())

    /** The characters and the length the server takes for a device's name. */
    fun deviceName(): String = (Build.MODEL ?: "").replace(Regex("[^\\p{L}\\p{N} ._:()-]"), " ").trim().take(64).ifEmpty { "Android" }
  }
}
