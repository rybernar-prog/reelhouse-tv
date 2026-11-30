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
import android.widget.LinearLayout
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
    private var isTv = false

    // ---------- Up next (series) ----------
    private var seriesId = 0
    private val queue = ArrayList<QueueItem>()
    private lateinit var upNext: LinearLayout
    private lateinit var upNextTitle: TextView
    private lateinit var upNextCount: TextView
    private lateinit var upNextPlay: TextView
    private var upNextShown = false
    private var upNextDismissed = false
    private var countdown = 0
    /** Episodes started automatically in a row; after 3 with no button pressed, ask before playing on. */
    private var autoInRow = 0
    private var advancing = false

    /** Checks twice a second whether the credits have started, and runs the countdown. */
    private val monitor = object : Runnable {
        override fun run() {
            checkCredits()
            handler.postDelayed(this, 500)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!upNextShown) return
            countdown--
            if (countdown <= 0) advance(auto = true) else {
                upNextCount.text = "Starts in $countdown s"
                handler.postDelayed(this, 1_000)
            }
        }
    }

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
                    when {
                        queue.isEmpty() -> finish()
                        // Credits watched to the end: go on, unless we're checking they're still there.
                        autoInRow < 3 && prefs.autoplayNext -> advance(auto = true)
                        else -> showUpNext(countdownFrom = 0)
                    }
                }
            }
        })

        playerView = PlayerView(this).apply {
            player = this@PlayerActivity.player
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            controllerShowTimeoutMs = 3500
            keepScreenOn = true
            setBackgroundColor(Color.BLACK)
            setShowSubtitleButton(false) // replaced by the Audio & subtitles button below
            if (live) {
                setShowFastForwardButton(false)
                setShowRewindButton(false)
                setShowNextButton(false)
                setShowPreviousButton(false)
            }
        }
        addTrackButton()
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
        upNext = buildUpNext()
        root.addView(
            upNext,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
                .apply { setMargins(48, 0, 64, 140) }
        )
        setContentView(root)
        isTv = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) ||
            !packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)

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
                when {
                    upNextShown -> dismissUpNext()
                    playerView.isControllerFullyVisible && !errored -> playerView.hideController()
                    else -> { learnCreditsOnExit(); finish() }
                }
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
            seriesId = intent.getIntExtra(EXTRA_SERIES_ID, 0)
            queue.addAll(QueueItem.decode(intent.getStringExtra(EXTRA_QUEUE)))
            playVod(url, intent.getLongExtra(EXTRA_START, 0L))
            handler.postDelayed(autosave, 30_000)
            handler.postDelayed(monitor, 1_000)
        }
    }

    /** Starts the current VOD item: the downloaded copy if there is one (stream as fallback), with saved track choices. */
    private fun playVod(url: String, position: Long) {
        TrackMenu.applyPref(player, prefs.trackPref(intent.getStringExtra(EXTRA_TITLE_KEY) ?: ""))
        val local = intent.getStringExtra(EXTRA_KEY)?.let { Downloads(this).playUri(it) }
        if (local != null) start(local.toString(), url, position) else start(url, null, position)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val sub = intent.getStringExtra(EXTRA_SUBTITLE)
        val hint = if (isTv) "\n▲  Audio & subtitles" else ""
        flash((if (sub.isNullOrBlank()) title else "$title\n$sub") + hint)
    }

    // ---------- Up next ----------

    /** Milliseconds before the end where the credits start: learned for this series, else a guess from the length. */
    private fun creditsAt(duration: Long): Long {
        val key = intent.getStringExtra(EXTRA_TITLE_KEY) ?: ""
        return prefs.creditsLength(key) ?: (duration * 0.04).toLong().coerceIn(25_000L, 90_000L)
    }

    private fun checkCredits() {
        if (live || queue.isEmpty() || upNextShown || upNextDismissed || advancing) return
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur < 5 * 60_000) return
        val remaining = dur - player.currentPosition
        if (player.isPlaying && remaining <= creditsAt(dur)) {
            showUpNext(countdownFrom = if (prefs.autoplayNext && autoInRow < 3) 10 else 0)
        }
    }

    private fun showUpNext(countdownFrom: Int) {
        val next = queue.firstOrNull() ?: return
        upNextShown = true
        upNextTitle.text = next.subtitle
        countdown = countdownFrom
        upNextCount.text = when {
            countdownFrom > 0 -> "Starts in $countdownFrom s"
            autoInRow >= 3 -> "Still watching?"
            else -> "Up next"
        }
        upNext.visibility = View.VISIBLE
        playerView.hideController()
        upNextPlay.requestFocus()
        handler.removeCallbacks(tick)
        if (countdownFrom > 0) handler.postDelayed(tick, 1_000)
    }

    /** "Watch credits": hide the card for the rest of this episode. */
    private fun dismissUpNext() {
        handler.removeCallbacks(tick)
        upNextShown = false
        upNextDismissed = true
        upNext.visibility = View.GONE
        if (player.playbackState == Player.STATE_ENDED) finish()
    }

    /** Moves on to the next episode in the queue. [auto] when the countdown or the end of the file started it. */
    private fun advance(auto: Boolean) {
        val next = queue.removeFirstOrNull() ?: return finish()
        advancing = true
        handler.removeCallbacks(tick)
        intent.getStringExtra(EXTRA_KEY)?.let { prefs.markWatched(it) }
        SyncManager.syncSoon(prefs)
        autoInRow = if (auto) autoInRow + 1 else 0
        intent.putExtra(EXTRA_KEY, next.key)
            .putExtra(EXTRA_URL, next.url)
            .putExtra(EXTRA_SUBTITLE, next.subtitle)
            .putExtra(EXTRA_POSTER, next.poster)
        if (seriesId > 0) prefs.setLastEpisode(seriesId, next.episodeId)
        finishedSaved = false
        upNextShown = false
        upNextDismissed = false
        upNext.visibility = View.GONE
        playVod(next.url, prefs.allProgress()[next.key]?.first ?: 0L)
        advancing = false
    }

    /** Leaving an episode during what looks like the credits teaches us where this show's credits start. */
    private fun learnCreditsOnExit() {
        if (live || seriesId == 0 || upNextShown) return
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur < 10 * 60_000) return
        val remaining = dur - player.currentPosition
        if (remaining in 10_000L..360_000L) {
            intent.getStringExtra(EXTRA_TITLE_KEY)?.let { prefs.learnCredits(it, remaining) }
            intent.getStringExtra(EXTRA_KEY)?.let { prefs.markWatched(it) }
            finishedSaved = true
        }
    }

    private fun buildUpNext(): LinearLayout {
        val d = resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()
        fun button(label: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
            text = label
            textSize = 17f
            setPadding(px(18), px(10), px(18), px(10))
            isFocusable = true
            isClickable = true
            setTextColor(
                android.content.res.ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                    intArrayOf(Color.BLACK, Color.WHITE),
                )
            )
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), roundRect(Color.WHITE, px(8)))
                addState(intArrayOf(), roundRect(if (primary) 0xFFFF4D5A.toInt() else 0x33FFFFFF, px(8)))
            }
            setOnClickListener {
                autoInRow = 0
                onClick()
            }
        }
        upNextCount = TextView(this).apply { setTextColor(0xFF9C9CAB.toInt()); textSize = 14f }
        upNextTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            maxLines = 2
            maxWidth = px(380)
            setPadding(0, px(2), 0, px(12))
        }
        upNextPlay = button("▶  Next episode", true) { advance(auto = false) }
        val credits = button("Watch credits", false) { dismissUpNext() }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(upNextPlay)
            addView(credits, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { leftMargin = px(12) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(0xE60B0B10.toInt(), px(14))
            setPadding(px(20), px(16), px(20), px(18))
            addView(upNextCount)
            addView(upNextTitle)
            addView(buttons)
            visibility = View.GONE
        }
    }

    private fun roundRect(color: Int, r: Int) =
        android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = r.toFloat() }

    // ---------- Audio & subtitles ----------

    private fun openTrackMenu() {
        playerView.hideController()
        TrackMenu.show(this, player) { audio, subs ->
            val key = intent.getStringExtra(EXTRA_TITLE_KEY) ?: if (live) "_live" else return@show
            prefs.saveTrackPref(key, audio, subs)
        }
    }

    /** Adds an "Audio & subtitles" button to the player's control bar (next to its settings button). */
    private fun addTrackButton() {
        val bar = playerView.findViewById<ViewGroup>(androidx.media3.ui.R.id.exo_basic_controls) ?: return
        val d = resources.displayMetrics.density
        val b = TextView(this).apply {
            text = "Audio & subtitles"
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            isFocusable = true
            isClickable = true
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), roundRect(0x55FFFFFF, (6 * d).toInt()))
                addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            }
            setOnClickListener { openTrackMenu() }
        }
        runCatching { bar.addView(b, 0) }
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
        if (ev.action == MotionEvent.ACTION_DOWN) autoInRow = 0
        if (live && ::gestures.isInitialized) gestures.onTouchEvent(ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val code = event.keyCode
            autoInRow = 0 // someone's there
            // The up-next card has the buttons; let focus move between them.
            if (upNextShown) return super.dispatchKeyEvent(event)
            if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_CAPTIONS || code == KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK ||
                (!live && code == KeyEvent.KEYCODE_DPAD_UP && !playerView.isControllerFullyVisible)
            ) {
                openTrackMenu()
                return true
            }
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
        // An episode counts as watched once its credits have started.
        val creditsStarted = seriesId > 0 && dur - pos <= creditsAt(dur)
        if (pos >= dur * 0.93 || creditsStarted) {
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
        private const val EXTRA_SERIES_ID = "seriesId"
        private const val EXTRA_QUEUE = "queue"
        private const val EXTRA_NAMES = "names"
        private const val EXTRA_INDEX = "index"

        fun vod(
            ctx: Context, url: String, title: String, subtitle: String?, poster: String?,
            key: String, titleKey: String, start: Long,
            seriesId: Int = 0, queue: List<QueueItem> = emptyList(),
        ): Intent = Intent(ctx, PlayerActivity::class.java)
            .putExtra(EXTRA_SERIES_ID, seriesId)
            .putExtra(EXTRA_QUEUE, QueueItem.encode(queue))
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

/** An episode that plays after the current one. */
data class QueueItem(val key: String, val url: String, val subtitle: String, val poster: String?, val episodeId: String) {
    companion object {
        fun encode(list: List<QueueItem>): String = org.json.JSONArray().apply {
            list.forEach {
                put(
                    org.json.JSONObject().put("k", it.key).put("u", it.url).put("s", it.subtitle)
                        .put("p", it.poster ?: "").put("e", it.episodeId)
                )
            }
        }.toString()

        fun decode(s: String?): List<QueueItem> {
            val a = runCatching { org.json.JSONArray(s ?: "[]") }.getOrNull() ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                QueueItem(o.optString("k"), o.optString("u"), o.optString("s"), o.optString("p").ifEmpty { null }, o.optString("e"))
            }
        }
    }
}
