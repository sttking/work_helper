package com.daquv.quring.update

import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/**
 * Receives a newer version of this app from the server it is signed in to and puts it in while the person is elsewhere. Android checks the
 * file's signature again as it installs, against the key of the app that is there.
 */
internal object Updater {
  /** What decides and installs: never kept waiting, for a broadcast stands behind it. */
  private val thread = Executors.newSingleThreadExecutor()
  /** What asks the server. */
  private val away = Executors.newSingleThreadExecutor()

  @Volatile private var page = Page.NONE
  @Volatile private var leftAt = 0L
  @Volatile private var screen = WeakReference<Activity>(null)
  /** Asked of the screen itself: React Native may tell of a coming to the front after the leaving that followed it. */
  private val inFront get() = (screen.get() as? LifecycleOwner)?.lifecycle?.currentState == Lifecycle.State.RESUMED
  /** The session whose question may be shown: one begun while the person was looking. */
  @Volatile private var askedIn = -1
  /** Android's question for that session, held until the page has said anew that it holds nothing. */
  @Volatile private var asking: Asking? = null
  /** The session taken back before its question was shown: its end is not the person's no. */
  @Volatile private var withdrawn = -1
  /** Has the app ask the page what it holds; the answer comes to [settled]. */
  @Volatile var asksPage: (() -> Unit)? = null

  private class Asking(val session: Int, val version: String, val screen: Intent)

  /** `then` is called whatever becomes of it. */
  fun run(context: Context, then: () -> Unit = {}, work: (Context, UpdateStore) -> Unit) = on(thread, context, then, work)

  private fun on(line: Executor, context: Context, then: () -> Unit = {}, work: (Context, UpdateStore) -> Unit) {
    val app = context.applicationContext
    line.execute {
      val store = UpdateStore(app)
      try {
        work(app, store)
      } catch (e: Exception) {
        store.say("WARN", "update: ${e.javaClass.simpleName} ${e.message ?: ""}".trim())
      } finally {
        then()
      }
    }
  }

  // ---- the app's screen ----

  fun cameToFront(activity: Activity?) {
    page = Page.HOLDS
    screen = WeakReference(activity)
  }

  fun wentBehind(context: Context) {
    leftAt = SystemClock.elapsedRealtime()
    // Asked anew: what the page said in front is old by now.
    page = Page.HOLDS
    run(context) { app, store ->
      asking?.let { withdraw(app, store, it.session, it.version) }
      if (store.ready != null) wakeIn(app, UpdateRules.AWAY_MS)
    }
  }

  /** The page's screen is gone, and what it held with it. */
  fun closed() {
    page = Page.NONE
    screen = WeakReference(null)
  }

  fun settled(context: Context, clear: Boolean) {
    page = if (clear) Page.CLEAR else Page.HOLDS
    if (asking != null || (clear && inFront)) run(context) { app, store -> asking?.let { show(app, store, it) } ?: ask(app, store) }
  }

  /** What the page said last may be older than what the person has begun since. */
  private fun askPage() {
    page = Page.HOLDS
    asksPage?.invoke()
  }

  // ---- receiving ----

  fun look(context: Context, server: String, user: String?) = on(away, context) { app, store -> look(app, store, server, user) }

  private fun look(app: Context, store: UpdateStore, server: String, user: String?) {
    store.belongsTo(server, user)
    val now = running(app)
    if (store.ran != now) {
      store.say("INFO", "running $now on Android ${Build.VERSION.RELEASE}")
      store.ran = now
    }
    val since = System.currentTimeMillis() - store.lookedAt
    if (app.packageName.endsWith(TRIAL) || since in 0 until UpdateRules.LOOK_EVERY_MS) return send(store)
    try {
      receive(app, store, server)
    } finally {
      send(store)
    }
    if (store.ready != null && inFront) askPage()
  }

  private fun receive(app: Context, store: UpdateStore, server: String) {
    val cookie = signIn(server) ?: return
    val index = open("$server$FEED/latest.json", cookie)
    val latest = try {
      if (index.responseCode == 404) return
      if (index.responseCode != 200) throw IOException("the server answered ${index.responseCode}")
      JSONObject(index.inputStream.use { it.readBytes().decodeToString() })
    } finally {
      index.disconnect()
    }
    store.lookedAt = System.currentTimeMillis()
    val version = latest.getString("version")
    val file = latest.getJSONObject("android")
    val size = file.getLong("size")
    val code = UpdateRules.codeOf(version) ?: return
    val dir = folder(app)
    if (code <= codeOf(own(app))) return clean(store, dir, null)
    clean(store, dir, version)
    if (store.at("known", version) == null) {
      store.mark("known", version)
      store.say("INFO", "$version is released, running ${running(app)}")
    }
    if (store.ready == version && whole(dir, version).isFile) return
    val refused = store.at("refused", version)
    if (refused != null && System.currentTimeMillis() - refused in 0 until UpdateRules.DAY_MS) return
    val metered = (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered
    UpdateRules.holdsDownload(metered, System.currentTimeMillis() - (store.at("known", version) ?: 0))?.let {
      return store.say("INFO", "$version is not received yet: $it")
    }
    dir.mkdirs()
    val part = File(dir, "$version.part")
    // Broken off, it goes on from there the next time the app is opened, not in an hour.
    store.lookedAt = 0
    download("$server$FEED/${java.net.URLEncoder.encode(file.getString("file"), "UTF-8").replace("+", "%20")}", cookie, part, size)
    store.lookedAt = System.currentTimeMillis()
    val wrong = refusal(app, part, code)
    if (wrong != null) {
      part.delete()
      store.mark("refused", version)
      return store.say("ERROR", "$version was received and refused: $wrong")
    }
    if (!part.renameTo(whole(dir, version))) throw IOException("the received file could not be kept")
    store.ready = version
    store.say("INFO", "$version received, waiting to go in")
    wakeIn(app, UpdateRules.AWAY_MS)
  }

  private fun download(address: String, cookie: String, part: File, size: Long) {
    if (part.length() > size) part.delete()
    if (part.length() == size) return
    val from = part.length()
    val answer = open(address, cookie, if (from > 0) "bytes=$from-" else null)
    try {
      val goesOn = answer.responseCode == 206 && answer.getHeaderField("Content-Range")?.startsWith("bytes $from-") == true
      if (answer.responseCode != 200 && !goesOn) throw IOException("the server answered ${answer.responseCode} for the file")
      RandomAccessFile(part, "rw").use { out ->
        out.setLength(if (goesOn) from else 0)
        out.seek(out.length())
        var left = size - out.length()
        val buffer = ByteArray(64 * 1024)
        answer.inputStream.use { body ->
          while (true) {
            val n = body.read(buffer)
            if (n < 0) break
            left -= n
            if (left < 0) break
            out.write(buffer, 0, n)
          }
        }
        out.fd.sync()
        if (left < 0) out.setLength(0)
        if (left != 0L) throw IOException("the file did not arrive whole")
      }
    } finally {
      answer.disconnect()
    }
  }

  // ---- going in ----

  /** The alarm: the version goes in now, or looks again later. */
  fun tryNow(app: Context, store: UpdateStore) {
    val version = waiting(app, store) ?: return
    wakeIn(app, UpdateRules.LOOK_AGAIN_MS)
    val why = holds(app, store, version)
    if (why != null) return store.say("INFO", "$version does not go in now: $why")
    store.say("INFO", "$version goes in by itself")
    commit(app, store, version, asks = false)
  }

  private fun ask(app: Context, store: UpdateStore) {
    val version = waiting(app, store) ?: return
    if (!UpdateRules.mayAsk(inFront, page, unasked(app, store, version), ago(store, "question", version), ago(store, "failed", version))) return
    store.mark("question", version)
    askedIn = commit(app, store, version, asks = true)
  }

  private fun show(app: Context, store: UpdateStore, held: Asking) {
    val from = screen.get()
    if (from == null || !UpdateRules.mayShow(inFront, page)) return withdraw(app, store, held.session, held.version)
    asking = null
    store.say("INFO", if (app.packageManager.canRequestPackageInstalls()) "${held.version}: Android asks the person"
      else "${held.version}: Android asks the person, and to allow this app to install apps")
    Handler(Looper.getMainLooper()).post { runCatching { from.startActivity(held.screen) } }
  }

  /** The question was not shown, so it may come up the next time the page holds nothing. */
  private fun withdraw(app: Context, store: UpdateStore, session: Int, version: String) {
    asking = null
    withdrawn = session
    runCatching { app.packageManager.packageInstaller.abandonSession(session) }
    store.unmark("question", version)
    store.say("INFO", "$version: Android's question waits: the page holds something not sent or saved, or the person left")
  }

  private fun waiting(app: Context, store: UpdateStore): String? {
    val version = store.ready ?: return null
    val code = UpdateRules.codeOf(version)
    if (code != null && code > codeOf(own(app)) && whole(folder(app), version).isFile) return version
    clean(store, folder(app), null)
    return null
  }

  private fun unasked(app: Context, store: UpdateStore, version: String) =
    UpdateRules.goesInUnasked(Build.VERSION.SDK_INT, app.packageManager.canRequestPackageInstalls(), store.at("asked", version) != null)

  private fun commit(app: Context, store: UpdateStore, version: String, asks: Boolean): Int {
    val file = whole(folder(app), version)
    val wrong = refusal(app, file, UpdateRules.codeOf(version)!!)
    if (wrong != null) {
      clean(store, folder(app), null)
      store.mark("refused", version)
      store.say("ERROR", "$version does not go in: $wrong")
      return -1
    }
    val installer = app.packageManager.packageInstaller
    for (old in installer.mySessions) runCatching { installer.abandonSession(old.sessionId) }
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(app.packageName)
    params.setSize(file.length())
    // In front of the person nothing goes in without their word, even where Android would let it.
    if (Build.VERSION.SDK_INT >= 31) {
      params.setRequireUserAction(if (asks) PackageInstaller.SessionParams.USER_ACTION_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    val id = installer.createSession(params)
    try {
      installer.openSession(id).use { session ->
        session.openWrite("app", 0, file.length()).use { out ->
          file.inputStream().use { it.copyTo(out) }
          session.fsync(out)
        }
        // The page may have been opened, or written in, while the file was copied.
        val still = if (asks) UpdateRules.mayShow(inFront, page) else holds(app, store, version) == null
        if (!still) {
          if (asks) store.unmark("question", version)
          throw IOException(if (asks) "the person left or began something" else "the person came back")
        }
        // Mutable, since Android writes the outcome into it; it names our own receiver, which nobody else reaches.
        val answer = Intent(app, UpdateResult::class.java).putExtra(VERSION, version)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        session.commit(PendingIntent.getBroadcast(app, 1, answer, flags).intentSender)
      }
    } catch (e: Exception) {
      runCatching { installer.abandonSession(id) }
      throw e
    }
    return id
  }

  private fun holds(app: Context, store: UpdateStore, version: String): String? = UpdateRules.holdsInstall(
    seen(), page, elsewhere(app), SystemClock.elapsedRealtime() - leftAt, unasked(app, store, version), ago(store, "failed", version))

  /** Android's answer to an install. A success is not heard here: the process is gone by then (see [replaced]). */
  fun result(app: Context, store: UpdateStore, intent: Intent) {
    val version = intent.getStringExtra(VERSION) ?: return
    val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
    when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
      PackageInstaller.STATUS_SUCCESS -> Unit
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        val question = question(app, intent)
        if (session == askedIn && question != null) {
          if (inFront) {
            asking = Asking(session, version, question)
            askPage()
          } else {
            withdraw(app, store, session, version)
          }
        } else {
          runCatching { app.packageManager.packageInstaller.abandonSession(session) }
          store.mark("asked", version)
          store.say("INFO", "$version did not go in unasked: Android wants the person, asked when the app is next opened")
        }
      }
      PackageInstaller.STATUS_FAILURE_ABORTED -> if (session != withdrawn) {
        // A no is kept: this version does not go in later without the person's word.
        store.mark("asked", version)
        store.say("INFO", "$version was declined, or its question closed")
      }
      else -> {
        store.mark("failed", version)
        store.say("ERROR", "$version did not go in: status $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""}".trim())
      }
    }
    on(away, app) { _, s -> send(s) }
  }

  /** Android's own screen and no other: only what the system answers with, and only when a part of the system opens it. */
  private fun question(app: Context, intent: Intent): Intent? {
    @Suppress("DEPRECATION")
    val given = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return null
    if (given.action !in CONFIRM) return null
    val opens = given.resolveActivityInfo(app.packageManager, 0) ?: return null
    if (opens.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0) return null
    return Intent(given.action).setClassName(opens.packageName, opens.name)
      .putExtra(PackageInstaller.EXTRA_SESSION_ID, given.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))
  }

  fun replaced(app: Context, store: UpdateStore) {
    val now = running(app)
    val before = store.ran
    store.say("INFO", "updated: running $now on Android ${Build.VERSION.RELEASE}${before?.let { ", before $it" } ?: ""}")
    store.ran = now
    if (UpdateRules.tells(before, now) && !seen()) UpdateNotice.show(app, now)
    clean(store, folder(app), null)
    on(away, app) { _, s -> send(s) }
  }

  fun started(app: Context, store: UpdateStore) {
    if (store.ready != null) wakeIn(app, UpdateRules.AWAY_MS)
  }

  // ---- the log ----

  /** To the person's own log, which their agent reads. Kept for the next time when the sign-in has ended or the server is away. */
  private fun send(store: UpdateStore) {
    val lines = store.lines()
    val server = store.server
    val user = store.user
    if (lines.isEmpty() || server == null || user == null) return
    runCatching {
      val cookie = signIn(server) ?: return
      val door = open("$server/relay/app-log", cookie)
      try {
        door.requestMethod = "POST"
        door.doOutput = true
        door.setRequestProperty("Content-Type", "application/json")
        door.setRequestProperty("Origin", server)
        val body = JSONObject().put("user", user).put("device", UpdateStore.deviceName()).put("lines", JSONArray(lines))
        door.outputStream.use { it.write(body.toString().toByteArray()) }
        if (door.responseCode == 200) store.sent(lines)
      } finally {
        door.disconnect()
      }
    }
  }

  // ---- parts ----

  /** The page's sign-in, read from the web view's store as it is needed and kept nowhere. */
  private fun signIn(server: String): String? =
    CookieManager.getInstance().getCookie("$server/api/")?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("quvi_login=") }

  private fun open(address: String, cookie: String, range: String? = null): HttpURLConnection =
    (URL(address).openConnection() as HttpURLConnection).apply {
      // The sign-in goes to this server only.
      instanceFollowRedirects = false
      connectTimeout = 20_000
      readTimeout = 60_000
      setRequestProperty("Cookie", cookie)
      setRequestProperty("Accept-Encoding", "identity")
      if (range != null) setRequestProperty("Range", range)
    }

  /** In front, or just being opened: the module that says so is not there yet then. */
  private fun seen(): Boolean = inFront || ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
    .importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND

  private fun elsewhere(app: Context): Boolean = (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).appTasks.any {
    val top = runCatching { it.taskInfo?.topActivity }.getOrNull()
    top != null && top.packageName != app.packageName
  }

  private fun refusal(app: Context, file: File, wanted: Long): String? {
    val mine = own(app)
    @Suppress("DEPRECATION")
    val its = app.packageManager.getPackageArchiveInfo(file.path, SIGNERS)
    return UpdateRules.refusal(app.packageName, codeOf(mine), signers(mine), its?.packageName, its?.let { codeOf(it) } ?: 0, its?.let { signers(it) } ?: emptySet(), wanted)
  }

  @Suppress("DEPRECATION")
  private fun signers(p: PackageInfo): Set<String> {
    val all = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures
    return all.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
  }

  @Suppress("DEPRECATION")
  private fun own(app: Context): PackageInfo = app.packageManager.getPackageInfo(app.packageName, SIGNERS)
  @Suppress("DEPRECATION")
  private fun codeOf(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
  private fun running(app: Context): String = own(app).versionName ?: "?"
  private fun ago(store: UpdateStore, what: String, version: String) = store.at(what, version)?.let { System.currentTimeMillis() - it }

  private fun folder(app: Context) = File(app.noBackupFilesDir, "update")
  private fun whole(dir: File, version: String) = File(dir, "$version.apk")

  /** Nothing but `version` is of use any more. */
  private fun clean(store: UpdateStore, dir: File, version: String?) {
    dir.listFiles()?.filter { it.name != "$version.apk" && it.name != "$version.part" }?.forEach { it.delete() }
    if (store.ready != null && store.ready != version) store.ready = null
    store.forgetAllBut(version)
  }

  // Allowed while the phone sleeps, and not exact, so it needs no permission.
  private fun wakeIn(app: Context, ms: Long) = (app.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
    AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ms,
    PendingIntent.getBroadcast(app, 2, Intent(app, UpdateAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
  )

  @Suppress("DEPRECATION")
  private val SIGNERS = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
  private const val FEED = "/native/update/android"
  private const val TRIAL = ".trial"
  private const val VERSION = "version"
  // The second is what Android 9 and older call it.
  private val CONFIRM = listOf("android.content.pm.action.CONFIRM_INSTALL", "android.content.pm.action.CONFIRM_PERMISSIONS")
}
