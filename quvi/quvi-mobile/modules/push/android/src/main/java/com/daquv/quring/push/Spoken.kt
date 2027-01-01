package com.daquv.quring.push

import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/** The language the person set on the server, for what is said while no page of it is there. The phone's own until one was told. */
object Spoken {
  private fun kept(context: Context) = context.getSharedPreferences("quring-language", Context.MODE_PRIVATE)

  /** Whether it is another than before. */
  internal fun keep(context: Context, language: String): Boolean {
    if (kept(context).getString("language", null) == language) return false
    kept(context).edit().putString("language", language).commit()
    return true
  }

  fun say(context: Context, sentence: Int, vararg values: Any): String {
    val language = kept(context).getString("language", null) ?: return context.getString(sentence, *values)
    val spoken = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
    return context.createConfigurationContext(spoken).getString(sentence, *values)
  }
}
