package com.reelhouse.tv.data

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.reelhouse.tv.MainActivity
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Downloads the queue one item at a time with plain HTTP, resuming partial files with Range
 * requests. Runs as a foreground service so it keeps going with the app in the background.
 */
class DownloadService : Service() {
    private lateinit var downloads: Downloads
    private var worker: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    @Volatile private var stopping = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        downloads = Downloads(this)
        channel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(
            this, NOTIF_ID, notification("Preparing downloads…", null, null),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        startWorker()
        return START_STICKY
    }

    private fun startWorker() {
        if (worker?.isAlive == true) return
        stopping = false
        worker = Thread({ runQueue() }, "reelhouse-downloads").apply { start() }
    }

    /** Runs on the main thread when the worker runs dry: carry on if something was queued meanwhile. */
    private fun onWorkerDone() {
        if (!stopping && downloads.hasPending()) startWorker() else stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        worker?.interrupt()
        releaseLocks()
        super.onDestroy()
    }

    private fun runQueue() {
        acquireLocks()
        try {
            while (!stopping) {
                val item = downloads.next() ?: break
                if (!networkAllowed()) {
                    downloads.update(item.key) { it.copy(state = DlState.RUNNING, waiting = waitingReason()) }
                    notify(item.title, waitingReason(), null)
                    if (!idle(15_000)) break
                    continue
                }
                val store = downloads.store(item.target)
                if (!store.available) {
                    downloads.update(item.key) { it.copy(state = DlState.RUNNING, waiting = "Waiting for the drive to be connected") }
                    notify(item.title, "Waiting for the drive to be connected", null)
                    if (!idle(15_000)) break
                    continue
                }
                download(item, store)
            }
        } finally {
            releaseLocks()
            main.post { onWorkerDone() }
        }
    }

    /** Tries an item until it finishes, fails for good, or is cancelled. */
    private fun download(item: DownloadItem, store: DownloadStore) {
        var attempts = 0
        while (!stopping) {
            if (!downloads.update(item.key) { it.copy(state = DlState.RUNNING, waiting = null, error = null) }) return
            val before = store.length(item.fileName)
            try {
                when (transfer(item, store)) {
                    Result.DONE -> {
                        val size = store.length(item.fileName)
                        downloads.update(item.key) { it.copy(state = DlState.DONE, bytes = size, total = size, waiting = null) }
                        return
                    }
                    Result.CANCELLED -> { store.delete(item.fileName); return }
                    Result.HELD -> return // network or drive went away; the queue loop waits for it
                }
            } catch (e: HttpError) {
                downloads.update(item.key) { it.copy(state = DlState.FAILED, error = e.message, waiting = null) }
                return
            } catch (e: IOException) {
                if (stopping) return
                if (!store.available) return // drive unplugged mid-download: the queue loop waits for it
                if (store.length(item.fileName) > before) attempts = 0 // made progress: keep trying
                if (++attempts > 5) {
                    downloads.update(item.key) {
                        it.copy(state = DlState.FAILED, waiting = null, error = "The connection kept dropping (${e.message ?: "network error"}).")
                    }
                    return
                }
                val wait = 5_000L * attempts
                downloads.update(item.key) { it.copy(waiting = "Connection dropped, retrying in ${wait / 1000}s") }
                if (!pause(wait)) return
            }
        }
    }

    private enum class Result { DONE, CANCELLED, HELD }

    private class HttpError(message: String) : IOException(message)

    private fun transfer(item: DownloadItem, store: DownloadStore): Result {
        var have = store.length(item.fileName)
        val conn = open(item.url, if (have > 0) have else 0)
        try {
            val code = conn.responseCode
            var total: Long
            val append: Boolean
            when {
                code == 206 -> {
                    append = true
                    total = conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: (have + conn.contentLengthLong.coerceAtLeast(0))
                }
                code in 200..299 -> {
                    // Server ignored the Range header: start again from the beginning.
                    append = false
                    have = 0
                    total = conn.contentLengthLong.coerceAtLeast(0)
                }
                code == 416 && have > 0 -> return Result.DONE
                else -> throw HttpError(
                    "The server refused the download (HTTP $code)." +
                        if (code == 403 || code == 429 || code == 458 || code == 509) " Your plan may not allow another connection right now." else ""
                )
            }
            downloads.update(item.key) { it.copy(bytes = have, total = total) }
            var last = 0L
            store.open(item.fileName, append).use { out ->
                conn.inputStream.use { input ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        if (stopping) return Result.HELD
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        val now = System.currentTimeMillis()
                        if (now - last > 1_000) {
                            last = now
                            if (!downloads.update(item.key) { it.copy(bytes = have, total = maxOf(total, have)) }) return Result.CANCELLED
                            if (!networkAllowed()) return Result.HELD
                            val pct = if (total > 0) (have * 100 / total).toInt() else null
                            notify(listOfNotNull(item.title, item.subtitle).joinToString(" · "), progressText(have, total), pct)
                        }
                    }
                }
            }
            if (total <= 0 || have >= total) return Result.DONE
            throw IOException("Download ended early")
        } catch (e: InterruptedIOException) {
            if (stopping) return Result.HELD
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /** Opens the URL following redirects, including http↔https ones that HttpURLConnection won't follow. */
    private fun open(url: String, from: Long): HttpURLConnection {
        var current = url
        repeat(6) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc == null) throw HttpError("The server sent a broken redirect.")
                current = URL(URL(current), loc).toString()
            } else {
                return c
            }
        }
        throw HttpError("The server redirected too many times.")
    }

    private fun progressText(have: Long, total: Long) =
        if (total > 0) "${mb(have)} of ${mb(total)}" else mb(have)

    private fun mb(b: Long) = if (b >= 1L shl 30) String.format(java.util.Locale.US, "%.1f GB", b / (1L shl 30).toDouble())
    else "${b shr 20} MB"

    private fun networkAllowed(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        val connected = cm.activeNetworkInfo?.isConnected == true
        if (!connected) return false
        return downloads.allowMobileData || !cm.isActiveNetworkMetered
    }

    private fun waitingReason(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        @Suppress("DEPRECATION")
        return if (cm.activeNetworkInfo?.isConnected == true) "Waiting for Wi-Fi" else "Waiting for a connection"
    }

    /** Waits without holding the CPU or Wi-Fi awake (e.g. for Wi-Fi or a drive). False if it should stop. */
    private fun idle(ms: Long): Boolean {
        releaseLocks()
        val ok = pause(ms)
        if (ok) acquireLocks()
        return ok
    }

    /** Sleeps unless the service is stopping. False if it should stop. */
    private fun pause(ms: Long): Boolean = try {
        Thread.sleep(ms); !stopping
    } catch (_: InterruptedException) {
        false
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireLocks() {
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "reelhouse:downloads").apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION")
        wifi = (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "reelhouse:downloads")
            ?.apply { setReferenceCounted(false); acquire() }
    }

    private fun releaseLocks() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        runCatching { wifi?.takeIf { it.isHeld }?.release() }
        wake = null
        wifi = null
    }

    private fun channel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(title: String, text: String?, pct: Int?): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
            .setProgress(100, pct ?: 0, pct == null)
            .build()
    }

    private fun notify(title: String, text: String?, pct: Int?) {
        runCatching {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID, notification(title, text, pct))
        }
    }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIF_ID = 42

        /** Starts working through the queue if anything is waiting. Call from the app while it's on screen. */
        fun kick(ctx: Context) {
            if (!Downloads(ctx).hasPending()) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java)) }
        }
    }
}
