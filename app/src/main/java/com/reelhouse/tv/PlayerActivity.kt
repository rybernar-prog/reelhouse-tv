package com.reelhouse.tv

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.reelhouse.tv.data.ContinueEntry
import com.reelhouse.tv.data.Downloads
import com.reelhouse.tv.data.Prefs
import com.reelhouse.tv.data.SyncManager
import com.reelhouse.tv.data.USER_AGENT
import com.reelhouse.tv.data.XtreamApi

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var overlay: TextView
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlay = Runnable { overlay.visibility = View.GONE }
    private var ticks = 0

    /** Saves the resume point every 30 s while playing, and syncs it every 2 minutes. */
    private val autosave = object : Runnable {
        override fun run() {
            if (player.isPlaying) {
                saveProgress()
                if (++ticks % 4 == 0) SyncManager.syncSoon(prefs)
            }
            handler.postDelayed(this, 30_000)
        }
    }

    private var live = false
    private var ids = IntArray(0)
    private var names: List<String> = emptyList()
    private var index = 0
    private var fallback: String? = null
    private var usedFallback = false
    private var errored = false
    private var finishedSaved = false
    private lateinit var gestures: GestureDetector

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = Prefs(this)
        live = intent.getBooleanExtra(EXTRA_LIVE, false)

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
        val sources = DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http))
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(sources)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = handleError(error)
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // Pausing is often "I'll finish this on the other screen", so push it straight away.
                if (!isPlaying && !live && player.playbackState == Player.STATE_READY) {
                    saveProgress()
                    SyncManager.syncSoon(prefs)
                }
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    errored = false
                    if (overlay.tag == "error") {
                        overlay.tag = null
                        overlay.visibility = View.GONE
                    }
                }
                if (playbackState == Player.STATE_ENDED && !live) {
                    intent.getStringExtra(EXTRA_KEY)?.let { prefs.markWatched(it) }
                    finishedSaved = true
                    SyncManager.syncSoon(prefs)
                    finish()
                }
            }
        })

        playerView = PlayerView(this).apply {
            player = this@PlayerActivity.player
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            controllerShowTimeoutMs = 3500
            keepScreenOn = true
            setBackgroundColor(Color.BLACK)
            if (live) {
                setShowFastForwardButton(false)
                setShowRewindButton(false)
                setShowNextButton(false)
                setShowPreviousButton(false)
            }
        }
        overlay = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 22f
            setBackgroundColor(0xCC000000.toInt())
            setPadding(40, 24, 40, 24)
            visibility = View.GONE
        }
        val root = FrameLayout(this)
        root.addView(playerView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(
            overlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
                .apply { setMargins(64, 48, 64, 0) }
        )
        setContentView(root)

        gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (!live || e1 == null) return false
                val dy = e2.y - e1.y
                val dx = e2.x - e1.x
                if (kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.5f && kotlin.math.abs(dy) > 120f) {
                    tune(if (dy < 0) index + 1 else index - 1)
                    return true
                }
                return false
            }
        })

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (playerView.isControllerFullyVisible && !errored) playerView.hideController() else finish()
            }
        })

        if (live) {
            ids = intent.getIntArrayExtra(EXTRA_IDS) ?: IntArray(0)
            names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: arrayListOf()
            if (ids.isEmpty()) {
                finish()
                return
            }
            tune(intent.getIntExtra(EXTRA_INDEX, 0))
        } else {
            val url = intent.getStringExtra(EXTRA_URL)
            if (url == null) {
                finish()
                return
            }
            // Play the downloaded copy when there is one; the stream is the fallback if the file won't play.
            val local = intent.getStringExtra(EXTRA_KEY)?.let { Downloads(this).localFile(it) }
            if (local != null) start(android.net.Uri.fromFile(local).toString(), url, intent.getLongExtra(EXTRA_START, 0L))
            else start(url, null, intent.getLongExtra(EXTRA_START, 0L))
            handler.postDelayed(autosave, 30_000)
            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
            val sub = intent.getStringExtra(EXTRA_SUBTITLE)
            flash(if (sub.isNullOrBlank()) title else "$title\n$sub")
        }
    }

    private fun tune(i: Int) {
        if (ids.isEmpty()) return
        index = ((i % ids.size) + ids.size) % ids.size
        val account = prefs.account ?: run { finish(); return }
        val api = XtreamApi(account)
        val fmt = prefs.liveFormat
        val other = if (fmt == "ts") "m3u8" else "ts"
        prefs.addRecentChannel(ids[index])
        start(api.liveUrl(ids[index], fmt), api.liveUrl(ids[index], other), C.TIME_UNSET)
        flash(names.getOrNull(index).orEmpty())
    }

    private fun start(url: String, fallbackUrl: String?, position: Long) {
        fallback = fallbackUrl
        usedFallback = false
        errored = false
        player.setMediaItem(MediaItem.fromUri(url), position)
        player.prepare()
        player.playWhenReady = true
    }

    private fun handleError(e: PlaybackException) {
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        val fb = fallback
        if (!usedFallback && fb != null) {
            usedFallback = true
            player.setMediaItem(MediaItem.fromUri(fb), if (live) C.TIME_UNSET else player.currentPosition)
            player.prepare()
            return
        }
        errored = true
        flash("Can't play this stream (${e.errorCodeName}).\nPress OK to retry, or Back to leave.", sticky = true)
        overlay.tag = "error"
    }

    private fun retry() {
        errored = false
        overlay.visibility = View.GONE
        if (live) {
            tune(index)
        } else {
            val pos = player.currentPosition
            player.prepare()
            if (pos > 0) player.seekTo(pos)
            player.playWhenReady = true
        }
    }

    private fun flash(text: String, sticky: Boolean = false) {
        if (text.isBlank()) return
        overlay.text = text
        overlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlay)
        if (!sticky) handler.postDelayed(hideOverlay, 3500)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (live && ::gestures.isInitialized) gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val code = event.keyCode
            if (errored && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER)) {
                retry()
                return true
            }
            if (live && (code == KeyEvent.KEYCODE_CHANNEL_UP || code == KeyEvent.KEYCODE_CHANNEL_DOWN)) {
                tune(if (code == KeyEvent.KEYCODE_CHANNEL_UP) index + 1 else index - 1)
                return true
            }
            if (!playerView.isControllerFullyVisible) {
                if (live) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_UP -> { tune(index + 1); return true }
                        KeyEvent.KEYCODE_DPAD_DOWN -> { tune(index - 1); return true }
                    }
                } else {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { player.seekBack(); playerView.showController(); return true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { player.seekForward(); playerView.showController(); return true }
                    }
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun saveProgress() {
        if (live || finishedSaved) return
        val key = intent.getStringExtra(EXTRA_KEY) ?: return
        val dur = player.duration
        val pos = player.currentPosition
        if (dur == C.TIME_UNSET || dur <= 0) return
        if (pos >= dur * 0.93) {
            prefs.markWatched(key)
        } else if (pos > 20_000) {
            prefs.saveProgress(
                ContinueEntry(
                    key = key,
                    title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                    subtitle = intent.getStringExtra(EXTRA_SUBTITLE),
                    poster = intent.getStringExtra(EXTRA_POSTER),
                    url = intent.getStringExtra(EXTRA_URL).orEmpty(),
                    position = pos,
                    duration = dur,
                    updated = System.currentTimeMillis(),
                    titleKey = intent.getStringExtra(EXTRA_TITLE_KEY) ?: key,
                )
            )
        }
    }

    override fun onPause() {
        super.onPause()
        // Save before the home screen comes back, so its Continue Watching row is current.
        saveProgress()
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        player.pause()
        if (!live) SyncManager.syncSoon(prefs)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        player.release()
    }

    companion object {
        private const val EXTRA_LIVE = "live"
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_SUBTITLE = "subtitle"
        private const val EXTRA_POSTER = "poster"
        private const val EXTRA_KEY = "key"
        private const val EXTRA_TITLE_KEY = "titleKey"
        private const val EXTRA_START = "start"
        private const val EXTRA_IDS = "ids"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_INDEX = "index"

        fun vod(
            ctx: Context, url: String, title: String, subtitle: String?, poster: String?,
            key: String, titleKey: String, start: Long,
        ): Intent = Intent(ctx, PlayerActivity::class.java)
            .putExtra(EXTRA_URL, url)
            .putExtra(EXTRA_TITLE, title)
            .putExtra(EXTRA_SUBTITLE, subtitle)
            .putExtra(EXTRA_POSTER, poster)
            .putExtra(EXTRA_KEY, key)
            .putExtra(EXTRA_TITLE_KEY, titleKey)
            .putExtra(EXTRA_START, start)

        fun live(ctx: Context, ids: IntArray, names: ArrayList<String>, index: Int): Intent =
            Intent(ctx, PlayerActivity::class.java)
                .putExtra(EXTRA_LIVE, true)
                .putExtra(EXTRA_IDS, ids)
                .putStringArrayListExtra(EXTRA_NAMES, names)
                .putExtra(EXTRA_INDEX, index)
    }
}
