package com.daquv.quring.update

/** What of the app's page would be lost if the app were ended now. */
internal enum class Page {
  /** Nobody opened the app since Android started this process: there is no page. */
  NONE,
  /** It holds something, or has not said. */
  HOLDS,
  CLEAR,
}

/** When a received version goes in. No Android in here: UpdateRulesTest runs it on any JVM. */
internal object UpdateRules {
  const val LOOK_EVERY_MS = 60 * 60 * 1000L
  /** Behind other apps this long, the person is not on their way back from picking a file or reading a code. */
  const val AWAY_MS = 10 * 60 * 1000L
  const val LOOK_AGAIN_MS = 30 * 60 * 1000L
  const val DAY_MS = 24 * 60 * 60 * 1000L
  /** A phone that is never on an unmetered network still gets the version, after this long. */
  const val METERED_AFTER_MS = 3 * DAY_MS

  private val VERSION = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")

  /** As src/core/version.ts makes it. Null for what is not a version of this app. */
  fun codeOf(version: String): Long? {
    val (a, b, c) = VERSION.matchEntire(version)?.destructured ?: return null
    return maxOf(a.toLong() * 1_000_000 + b.toLong() * 1_000 + c.toLong(), 1)
  }

  /** Why the version may not be received yet, or null. */
  fun holdsDownload(metered: Boolean, knownForMs: Long): String? =
    if (metered && knownForMs < METERED_AFTER_MS) "waits for a network that is not metered" else null

  /** Whether the version can go in without Android asking the person. `refused`: Android asked although it should not have had to. */
  fun goesInUnasked(sdk: Int, mayInstall: Boolean, refused: Boolean): Boolean = sdk >= 31 && mayInstall && !refused

  /** Why the app may not be ended by an install behind the person's back, or null. */
  fun holdsInstall(inFront: Boolean, page: Page, elsewhere: Boolean, awayMs: Long, unasked: Boolean, sinceFailedMs: Long?): String? = when {
    sinceFailedMs != null && sinceFailedMs in 0 until DAY_MS -> "an earlier try did not install it"
    inFront -> "the app is in front"
    page == Page.HOLDS -> "the page holds something not sent or saved, or did not say"
    elsewhere -> "another app's screen was opened from this one and has not come back"
    page != Page.NONE && awayMs < AWAY_MS -> "the person left a moment ago"
    !unasked -> "Android asks the person first; asked when the app is next opened"
    else -> null
  }

  /** Whether Android's own question may come up now: once a day for a version, and never over something being written. */
  fun mayAsk(inFront: Boolean, page: Page, unasked: Boolean, sinceAskedMs: Long?, sinceFailedMs: Long?): Boolean =
    mayShow(inFront, page) && !unasked &&
      (sinceAskedMs == null || sinceAskedMs !in 0 until DAY_MS) && (sinceFailedMs == null || sinceFailedMs !in 0 until DAY_MS)

  /** Whether a question already prepared may still be shown: the person may have begun something, or left, since. */
  fun mayShow(inFront: Boolean, page: Page): Boolean = inFront && page == Page.CLEAR

  /** Whether the person is told that a newer version runs. `before` is null when the app was never opened to say what it was. */
  fun tells(before: String?, now: String): Boolean = (codeOf(now) ?: 0) > (before?.let { codeOf(it) } ?: Long.MAX_VALUE)

  /** Why a received file is not the newer version of this very app, or null. */
  fun refusal(app: String, code: Long, signers: Set<String>, fileApp: String?, fileCode: Long, fileSigners: Set<String>, wanted: Long): String? = when {
    fileApp == null -> "it is not an app's file"
    fileApp != app -> "it is another app"
    fileCode != wanted -> "it is not the version the server named"
    fileCode <= code -> "it is not newer than the running one"
    signers.isEmpty() || fileSigners != signers -> "it is signed with another key"
    else -> null
  }
}
