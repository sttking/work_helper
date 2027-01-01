package com.daquv.quring.push

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Holds one link to the quring server the app is signed in to, and shows what comes over it. No push service of the phone's maker is
 * in between: a company's server may have no way out to one.
 *
 * The server speaks at an agreed interval and this side answers. That costs one wake of the radio for both directions, and works while
 * the phone sleeps, where this side's own timers do not run; an alarm that does run then looks whether the server went silent.
 *
 * Everything here runs on one thread of its own.
 */
class LinkService : Service() {
  private lateinit var thread: HandlerThread
  private lateinit var handler: Handler
  private lateinit var awake: PowerManager.WakeLock
  private lateinit var client: OkHttpClient
  private val network = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) { handler.post { onNetwork(network) } }
    override fun onLost(network: Network) { handler.post { if (on == network) on = null } }
  }

  private var on: Network? = null
  private var socket: WebSocket? = null
  private var open = false
  private var tries = 0
  private var heardAt = 0L
  private var every = 0
  private var stopping = false

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onCreate() {
    super.onCreate()
    running = this
    thread = HandlerThread("quring-link").apply { start() }
    handler = Handler(thread.looper)
    awake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "quring:link")
    awake.setReferenceCounted(false)
    client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS)
      .writeTimeout(20, TimeUnit.SECONDS).build()
    runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).registerDefaultNetworkCallback(network) }
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    // Android ends an app that asked for a foreground service and did not become one in time, whatever follows.
    val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
    val stands = runCatching { ServiceCompat.startForeground(this, Notices.LINK_ID, Notices.link(this), type) }
      .onFailure { Log.w(TAG, "not in the foreground: ${it.javaClass.simpleName}") }.isSuccess
    if (!stands || !wanted(this)) {
      stopSelf()
      return START_NOT_STICKY
    }
    hold(START_HOLD_MS)
    handler.post { look() }
    return START_STICKY
  }

  override fun onDestroy() {
    stopping = true
    running = null
    runCatching { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(network) }
    alarm(this).cancel(alarmIntent(this))
    handler.removeCallbacksAndMessages(null)
    socket?.close(1000, null)
    socket = null
    thread.quitSafely()
    client.dispatcher.executorService.shutdown()
    if (awake.isHeld) awake.release()
    super.onDestroy()
  }

  private fun onNetwork(now: Network) {
    val before = on
    on = now
    if (before == now) return
    // The old link stood on the network that is gone, and nothing tells it so.
    LinkSettings.setEvery(this, LinkSettings.EVERY_MAX_S)
    tries = 0
    hold(START_HOLD_MS)
    connect()
  }

  /** Started again, or the alarm: is the link still what it should be. */
  private fun look() {
    val silent = SystemClock.elapsedRealtime() - heardAt
    when {
      socket == null -> connect()
      open && silent > (every + SILENT_GRACE_S) * 1000L -> lost("the server went silent")
      !open && silent > CONNECT_LIMIT_MS -> lost("no answer")
      else -> wakeIn((every + SILENT_GRACE_S) * 1000L - silent)
    }
  }

  private fun connect() {
    handler.removeCallbacks(again)
    socket?.cancel()
    socket = null
    open = false
    val server = LinkSettings.server(this)
    val key = LinkSettings.key(this)
    if (stopping || server == null || key == null || !LinkSettings.isOn(this)) return stopSelf()
    every = LinkSettings.every(this)
    heardAt = SystemClock.elapsedRealtime()
    val request = runCatching {
      Request.Builder().url("$server/native/phone?every=$every").header("Authorization", "Bearer $key").build()
    }.getOrNull() ?: return stopSelf()
    socket = client.newWebSocket(request, Listener())
    wakeIn(CONNECT_LIMIT_MS)
  }

  private inner class Listener : WebSocketListener() {
    // What an earlier link still says is nobody's.
    private fun mine(ws: WebSocket, then: () -> Unit) {
      hold(MESSAGE_HOLD_MS)
      handler.post { if (ws === socket) then() }
    }

    override fun onOpen(webSocket: WebSocket, response: Response) = mine(webSocket) {
      open = true
      heard()
      Log.i(TAG, "linked, every ${every}s")
    }

    override fun onMessage(webSocket: WebSocket, text: String) = mine(webSocket) {
      heard()
      // A link that lives through its first silences is a good one.
      tries = 0
      val m = runCatching { JSONObject(text) }.getOrNull() ?: return@mine
      if (m.optString("type") == "notice") webSocket.send(received(m)) else webSocket.send("{\"type\":\"beat\"}")
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = mine(webSocket) {
      webSocket.close(1000, null)
      when (code) {
        REFUSED -> refused()
        // The server moves phones to its new version, and is there already.
        RESTARTED -> { tries = 0; lost("the server is being replaced") }
        else -> lost("closed $code")
      }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = mine(webSocket) {
      val silent = SystemClock.elapsedRealtime() - heardAt
      when {
        response?.code == 401 -> refused()
        else -> {
          // Cut in the middle of a silence on a network that is still there: something in between allows less of it.
          if (open && on != null && silent > CUT_S * 1000L && silent < every * 1000L) LinkSettings.setEvery(this@LinkService, every / 2)
          lost(if (response == null) t.javaClass.simpleName else "answered ${response.code}")
        }
      }
    }
  }

  private fun received(m: JSONObject): String {
    val id = m.optString("id")
    val kind = m.optString("kind")
    val outcome = when {
      !Notices.canShow(this) -> "off"
      PushModule.inFront && kind != "test" -> "front"
      else -> "shown"
    }
    if (LinkSettings.firstTime(this, id) && outcome == "shown") Notices.show(this, kind, m.optString("path"))
    return JSONObject().put("type", "received").put("id", id).put("outcome", outcome).toString()
  }

  private fun heard() {
    heardAt = SystemClock.elapsedRealtime()
    wakeIn((every + SILENT_GRACE_S) * 1000L)
  }

  /** Signed out, taken over by another sign-in, or a closed account. The app registers again when the person next opens it. */
  private fun refused() {
    Log.i(TAG, "the server no longer knows this phone")
    LinkSettings.turn(this, false)
    stopSelf()
  }

  private fun lost(why: String) {
    socket?.cancel()
    socket = null
    open = false
    val base = WAITS_S[tries.coerceAtMost(WAITS_S.size - 1)] * 1000L
    // Not all phones at once after a restart of the server.
    val wait = base / 2 + Random.nextLong(base)
    tries++
    Log.i(TAG, "link lost ($why), again in ${wait / 1000}s")
    handler.removeCallbacks(again)
    handler.postDelayed(again, wait)
    hold(if (wait <= SHORT_WAIT_MS) wait + START_HOLD_MS else MESSAGE_HOLD_MS)
    wakeIn(wait)
  }

  private val again = Runnable { if (socket == null) connect() }

  private fun hold(ms: Long) = awake.acquire(ms)

  // Allowed while the phone sleeps, at most every nine minutes or so then; not exact, so it needs no permission.
  private fun wakeIn(ms: Long) = alarm(this).setAndAllowWhileIdle(
    AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + ms.coerceAtLeast(1000), alarmIntent(this)
  )

  companion object {
    private const val TAG = "quring-link"

    @Volatile
    private var running: LinkService? = null

    /** The alarm: a service that runs is looked at where it is; one that Android ended is started again if it may be. */
    fun wake(context: Context) {
      val here = running ?: return start(context)
      here.hold(START_HOLD_MS)
      here.handler.post { here.look() }
    }

    private const val REFUSED = 1008
    private const val RESTARTED = 1012
    private const val SILENT_GRACE_S = 60
    private const val CUT_S = 30
    private const val CONNECT_LIMIT_MS = 45_000L
    private const val MESSAGE_HOLD_MS = 5_000L
    private const val START_HOLD_MS = 25_000L
    private const val SHORT_WAIT_MS = 15_000L
    private val WAITS_S = intArrayOf(2, 5, 15, 30, 60, 120, 300, 600)

    /** Without a notification to show there is nothing to stay linked for. */
    fun wanted(context: Context) = LinkSettings.isOn(context) && Notices.canShow(context)

    fun start(context: Context) {
      if (!wanted(context)) return
      // Refused where Android lets no app start one from the background; opening the app starts it.
      runCatching { ContextCompat.startForegroundService(context, Intent(context, LinkService::class.java)) }
        .onFailure { Log.w(TAG, "not started: ${it.javaClass.simpleName}") }
    }

    fun stop(context: Context) { context.stopService(Intent(context, LinkService::class.java)) }

    private fun alarm(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(
      context, 0, Intent(context, LinkAlarm::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
  }
}
