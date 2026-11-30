package com.reelhouse.tv

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.reelhouse.tv.data.Account
import com.reelhouse.tv.data.Category
import com.reelhouse.tv.data.Channel
import com.reelhouse.tv.data.ContinueEntry
import com.reelhouse.tv.data.Details
import com.reelhouse.tv.data.DlState
import com.reelhouse.tv.data.DownloadItem
import com.reelhouse.tv.data.Downloads
import com.reelhouse.tv.data.DownloadLocation
import com.reelhouse.tv.data.DownloadService
import com.reelhouse.tv.data.EpgEntry
import com.reelhouse.tv.data.Episode
import com.reelhouse.tv.data.Kind
import com.reelhouse.tv.data.Prefs
import com.reelhouse.tv.data.SyncManager
import com.reelhouse.tv.data.Title
import com.reelhouse.tv.data.Tmdb
import com.reelhouse.tv.data.XtreamApi
import com.reelhouse.tv.data.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.DateFormat
import java.util.Date

enum class Tab(val label: String) {
    HOME("Home"), MOVIES("Movies"), SERIES("Series"), LIVE("Live TV"),
    SEARCH("Search"), MYLIST("My List"), DOWNLOADS("Downloads"), SETTINGS("Settings")
}

sealed interface Phase {
    data object Login : Phase
    data object Loading : Phase
    data class Error(val message: String) : Phase
    data object Ready : Phase
}

data class Shelf(
    val title: String,
    val titles: List<Title> = emptyList(),
    val resumes: List<ContinueEntry> = emptyList(),
)

const val RECENT = "__recent"
const val ALL = "__all"

private data class Library(
    val auth: JSONObject,
    val movieCats: List<Category>,
    val seriesCats: List<Category>,
    val liveCats: List<Category>,
    val movies: List<Title>,
    val series: List<Title>,
    val channels: List<Channel>,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    private var api: XtreamApi? = null

    var phase by mutableStateOf<Phase>(Phase.Login)
        private set
    var tab by mutableStateOf(Tab.HOME)
    var loginError by mutableStateOf<String?>(null)
        private set
    var loggingIn by mutableStateOf(false)
        private set

    var movies by mutableStateOf(emptyList<Title>())
        private set
    var series by mutableStateOf(emptyList<Title>())
        private set
    var liveCats by mutableStateOf(emptyList<Category>())
        private set
    var movieRows by mutableStateOf(emptyList<Shelf>())
        private set
    var seriesRows by mutableStateOf(emptyList<Shelf>())
        private set
    private var recentMovies = emptyList<Title>()
    private var recentSeries = emptyList<Title>()
    private var ratedMovies = emptyList<Title>()
    private var ratedSeries = emptyList<Title>()
    private var titleIndex: Map<String, Title> = emptyMap()
    private var allChannels: List<Channel> = emptyList()
    private var channelIndex: Map<Int, Channel> = emptyMap()
    private var channelsByCat: Map<String, List<Channel>> = emptyMap()

    var continueList by mutableStateOf(prefs.continueList())
        private set
    var progress by mutableStateOf(prefs.allProgress())
        private set
    var watched by mutableStateOf(prefs.watched())
        private set
    var favorites by mutableStateOf(prefs.favorites())
        private set
    var recentChannels by mutableStateOf(prefs.recentChannels())
        private set

    var heroTitle by mutableStateOf<Title?>(null)
        private set
    var heroDetails by mutableStateOf<Details?>(null)
        private set
    var detailsFor by mutableStateOf<Title?>(null)
        private set
    var details by mutableStateOf<Details?>(null)
        private set
    var detailsError by mutableStateOf<String?>(null)
        private set

    var liveCat by mutableStateOf(if (prefs.recentChannels().isEmpty()) ALL else RECENT)
    var focusedChannel by mutableStateOf<Channel?>(null)
        private set
    val epg = mutableStateMapOf<Int, List<EpgEntry>>()
    private val epgFetched = HashMap<Int, Long>()

    var query by mutableStateOf("")
    var accountInfo by mutableStateOf(emptyList<String>())
        private set
    var liveFormat by mutableStateOf(prefs.liveFormat)
        private set

    // ---------- Downloads state ----------
    val downloads = Downloads(app)
    /** Downloads by item key (movie "M:id" or episode "E:id"). */
    var downloadMap by mutableStateOf(emptyMap<String, DownloadItem>())
        private set
    var downloadFree by mutableStateOf(0L)
        private set
    var downloadUsed by mutableStateOf(0L)
        private set
    var allowMobileDownloads by mutableStateOf(downloads.allowMobileData)
        private set
    /** Where new downloads go ("file:…" or "tree:…"); null until the person chooses. */
    var downloadTarget by mutableStateOf(downloads.target)
        private set
    var downloadTargetLabel by mutableStateOf<String?>(null)
        private set
    var downloadLocations by mutableStateOf(emptyList<DownloadLocation>())
        private set
    var choosingLocation by mutableStateOf(false)
    var downloadNotice by mutableStateOf<String?>(null)
    private var pendingDownloads: List<DownloadItem> = emptyList()
    /** Shows the Downloads list when the library can't load (e.g. the server is down). */
    var offlineDownloads by mutableStateOf(false)

    // ---------- Sync state ----------
    var syncCode by mutableStateOf(prefs.syncCode)
        private set
    var syncing by mutableStateOf(false)
        private set
    var syncError by mutableStateOf<String?>(null)
        private set
    var lastSync by mutableStateOf(prefs.lastSync)
        private set
    private var syncJob: Job? = null

    // ---------- TMDB (genres, posters) ----------
    private val tmdb by lazy { Tmdb(app.filesDir) }
    /** The library as the provider sent it; TMDB data is layered on top of this. */
    private var baseLib: Library? = null
    private var tmdbJob: Job? = null
    var autoplayNext by mutableStateOf(prefs.autoplayNext)
        private set
    var browseByGenre by mutableStateOf(prefs.browseByGenre)
        private set
    /** e.g. "Matched 8,123 of 9,400 titles", or null when TMDB isn't set up. */
    var tmdbStatus by mutableStateOf<String?>(null)
        private set

    private val detailCache = HashMap<String, Details>()
    private var heroJob: Job? = null
    private var epgJob: Job? = null

    init {
        prefs.account?.let {
            api = XtreamApi(it)
            load()
        }
    }

    // ---------- Login & loading ----------

    fun login(serverIn: String, userIn: String, passIn: String) {
        if (loggingIn) return
        var server = serverIn.trim()
        var user = userIn.trim()
        var pass = passIn.trim()
        if (server.contains("username=", ignoreCase = true)) {
            val uri = Uri.parse(if (server.contains("://")) server else "http://$server")
            if (user.isEmpty()) user = uri.getQueryParameter("username").orEmpty()
            if (pass.isEmpty()) pass = uri.getQueryParameter("password").orEmpty()
            server = "${uri.scheme}://${uri.encodedAuthority}"
        }
        if (server.isBlank() || user.isBlank() || pass.isBlank()) {
            loginError = "Please fill in the server, username and password"
            return
        }
        val account = Account(XtreamApi.normalizeServer(server), user, pass)
        loggingIn = true
        loginError = null
        viewModelScope.launch {
            try {
                val a = XtreamApi(account)
                withContext(Dispatchers.IO) { a.authenticate() }
                prefs.account = account
                api = a
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loginError = friendly(e)
            } finally {
                loggingIn = false
            }
        }
    }

    fun load() {
        val a = api ?: run { phase = Phase.Login; return }
        offlineDownloads = false
        phase = Phase.Loading
        viewModelScope.launch {
            try {
                val lib = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val auth = async { a.authenticate() }
                        val mc = async { runCatching { a.categories("get_vod_categories") }.getOrDefault(emptyList()) }
                        val sc = async { runCatching { a.categories("get_series_categories") }.getOrDefault(emptyList()) }
                        val lc = async { runCatching { a.categories("get_live_categories") }.getOrDefault(emptyList()) }
                        val m = async { runCatching { a.movies() }.getOrDefault(emptyList()) }
                        val s = async { runCatching { a.series() }.getOrDefault(emptyList()) }
                        val l = async { runCatching { a.channels() }.getOrDefault(emptyList()) }
                        Library(auth.await(), mc.await(), sc.await(), lc.await(), m.await(), s.await(), l.await())
                    }
                }
                baseLib = lib
                withContext(Dispatchers.Default) { index(enriched(lib)) }
                applyAuth(a.account, lib.auth)
                liveCats = lib.liveCats
                startTmdb()
                if (lib.movies.isEmpty() && lib.series.isEmpty() && lib.channels.isEmpty()) {
                    phase = Phase.Error("Signed in, but the server returned no movies, series or channels.")
                } else {
                    phase = Phase.Ready
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                phase = Phase.Error(friendly(e))
            }
        }
    }

    private fun index(lib: Library) {
        val moviesByCat = lib.movies.groupBy { it.categoryId }
        val seriesByCat = lib.series.groupBy { it.categoryId }
        recentMovies = lib.movies.sortedByDescending { it.added }.take(40)
        recentSeries = lib.series.sortedByDescending { it.added }.take(40)
        ratedMovies = lib.movies.filter { it.rating in 7.0..10.0 }.sortedByDescending { it.added }.take(40)
        ratedSeries = lib.series.filter { it.rating in 7.0..10.0 }.sortedByDescending { it.added }.take(40)
        val byGenre = browseByGenre && Tmdb.configured
        movieRows = listOf(Shelf("Recently Added", recentMovies)) +
            if (byGenre) genreRows(lib.movies) else catRows(lib.movieCats, moviesByCat)
        seriesRows = listOf(Shelf("Recently Updated", recentSeries)) +
            if (byGenre) genreRows(lib.series) else catRows(lib.seriesCats, seriesByCat)
        movies = lib.movies
        series = lib.series
        titleIndex = (lib.movies + lib.series).associateBy { it.key }
        allChannels = lib.channels
        channelIndex = lib.channels.associateBy { it.id }
        channelsByCat = lib.channels.groupBy { it.categoryId }
    }

    /** One row per TMDB genre, biggest first, newest titles first; unmatched titles go in "Other". */
    private fun genreRows(titles: List<Title>): List<Shelf> {
        val byGenre = HashMap<String, MutableList<Title>>()
        val other = ArrayList<Title>()
        for (t in titles.sortedByDescending { it.added }) {
            if (t.genres.isEmpty()) other += t else t.genres.forEach { byGenre.getOrPut(it) { ArrayList() } += t }
        }
        val rows = byGenre.entries.sortedByDescending { it.value.size }.map { Shelf(it.key, it.value) }
        return if (other.isEmpty()) rows else rows + Shelf("Other", other)
    }

    private fun enriched(lib: Library): Library =
        if (!Tmdb.configured) lib
        else lib.copy(movies = lib.movies.map { tmdb.enrich(it) }, series = lib.series.map { tmdb.enrich(it) })

    /** Looks up titles not yet on file at TMDB in the background, refreshing rows as results come in. */
    private fun startTmdb() {
        if (!Tmdb.configured) return
        tmdbJob?.cancel()
        tmdbJob = viewModelScope.launch {
            val lib = baseLib ?: return@launch
            val favs = favorites
            val cont = continueList.map { it.titleKey }.toSet()
            // What's on screen first: My List and Continue Watching, then newest additions.
            val order = (lib.movies + lib.series).sortedWith(
                compareByDescending<Title> { it.key in favs || it.key in cont }.thenByDescending { it.added }
            )
            updateTmdbStatus(lib)
            runCatching {
                tmdb.update(order) {
                    val e = withContext(Dispatchers.Default) { enriched(lib) }
                    withContext(Dispatchers.Main) {
                        if (baseLib === lib) {
                            withContext(Dispatchers.Default) { index(e) }
                            refreshTitleState()
                            updateTmdbStatus(lib)
                        }
                    }
                }
            }
        }
    }

    private suspend fun updateTmdbStatus(lib: Library) {
        val all = lib.movies + lib.series
        val n = withContext(Dispatchers.Default) { tmdb.matchedCount(all) }
        tmdbStatus = String.format(java.util.Locale.US, "Matched %,d of %,d titles", n, all.size)
    }

    /** Re-points open screens at the enriched copies of their titles. */
    private fun refreshTitleState() {
        heroTitle = heroTitle?.let { titleIndex[it.key] ?: it }
        detailsFor = detailsFor?.let { titleIndex[it.key] ?: it }
    }

    fun chooseBrowseByGenre(on: Boolean) {
        prefs.browseByGenre = on
        browseByGenre = on
        val lib = baseLib ?: return
        viewModelScope.launch { withContext(Dispatchers.Default) { index(enriched(lib)) } }
    }

    private fun catRows(cats: List<Category>, byCat: Map<String, List<Title>>): List<Shelf> {
        val known = cats.mapNotNull { c -> byCat[c.id]?.takeIf { it.isNotEmpty() }?.let { Shelf(c.name, it) } }
        val knownIds = cats.map { it.id }.toSet()
        val other = byCat.filterKeys { it !in knownIds }.values.flatten()
        return if (other.isEmpty()) known else known + Shelf("More", other)
    }

    private fun applyAuth(account: Account, auth: JSONObject) {
        val ui = auth.optJSONObject("user_info")
        val exp = ui?.str("exp_date")?.toLongOrNull()?.let { DateFormat.getDateInstance().format(Date(it * 1000)) }
        val formats = ui?.optJSONArray("allowed_output_formats")?.let { a -> (0 until a.length()).map { a.optString(it) } }
            ?: emptyList()
        if (formats.isNotEmpty() && "ts" !in formats && "m3u8" in formats) prefs.setLiveFormat("m3u8", userChosen = false)
        liveFormat = prefs.liveFormat
        accountInfo = listOfNotNull(
            "Server: ${account.server}",
            "Username: ${account.user}",
            ui?.str("status")?.let { "Status: $it" },
            "Expires: ${exp ?: "Never"}",
            ui?.str("max_connections")?.let { "Connections: ${ui.str("active_cons") ?: "0"} of $it in use" },
        )
    }

    fun logout() {
        tmdbJob?.cancel()
        baseLib = null
        prefs.account = null
        api = null
        movies = emptyList(); series = emptyList(); liveCats = emptyList()
        movieRows = emptyList(); seriesRows = emptyList()
        titleIndex = emptyMap(); allChannels = emptyList(); channelIndex = emptyMap(); channelsByCat = emptyMap()
        detailCache.clear(); epg.clear(); epgFetched.clear()
        heroTitle = null; heroDetails = null; detailsFor = null
        tab = Tab.HOME
        phase = Phase.Login
    }

    private fun friendly(e: Exception): String = when (e) {
        is UnknownHostException -> "Can't find that server — check the URL"
        is SocketTimeoutException -> "The server took too long to respond. Try again."
        is java.net.ConnectException -> "Couldn't connect — check the URL and port"
        else -> e.message ?: "Something went wrong (${e.javaClass.simpleName})"
    }

    // ---------- Browse ----------

    fun homeRows(): List<Shelf> {
        val rows = mutableListOf<Shelf>()
        if (continueList.isNotEmpty()) rows += Shelf("Continue Watching", resumes = continueList)
        val favs = favorites.mapNotNull { titleIndex[it] }
        if (favs.isNotEmpty()) rows += Shelf("My List", favs)
        rows += Shelf("New Movies", recentMovies)
        rows += Shelf("New & Updated Series", recentSeries)
        rows += Shelf("Highly Rated Movies", ratedMovies)
        rows += Shelf("Highly Rated Series", ratedSeries)
        val mr = movieRows.drop(1)
        val sr = seriesRows.drop(1)
        for (i in 0 until minOf(maxOf(mr.size, sr.size), 6)) {
            mr.getOrNull(i)?.let { rows += it.copy(title = "Movies · ${it.title}") }
            sr.getOrNull(i)?.let { rows += it.copy(title = "Series · ${it.title}") }
        }
        return rows.filter { it.titles.isNotEmpty() || it.resumes.isNotEmpty() }
    }

    fun favoriteTitles(): List<Title> = favorites.mapNotNull { titleIndex[it] }.sortedBy { it.display }

    fun search(q: String): List<Title> {
        val s = q.trim().lowercase()
        if (s.length < 2) return emptyList()
        return (movies.asSequence() + series.asSequence())
            .filter { it.display.lowercase().contains(s) }
            .take(400)
            .sortedBy { if (it.display.lowercase().startsWith(s)) 0 else 1 }
            .take(150)
            .toList()
    }

    fun onFocusTitle(t: Title) {
        if (heroTitle?.key == t.key) return
        heroTitle = t
        heroDetails = detailCache[t.key]
        heroJob?.cancel()
        if (heroDetails == null) {
            heroJob = viewModelScope.launch {
                delay(500)
                val d = fetchDetails(t)
                if (heroTitle?.key == t.key) heroDetails = d
            }
        }
    }

    fun onFocusResume(e: ContinueEntry) {
        titleIndex[e.titleKey]?.let { onFocusTitle(it) }
    }

    private suspend fun fetchDetails(t: Title): Details? {
        detailCache[t.key]?.let { return it }
        val a = api ?: return null
        val d = withContext(Dispatchers.IO) {
            runCatching { if (t.kind == Kind.MOVIE) a.movieInfo(t.id) else a.seriesInfo(t.id) }.getOrNull()
        }
        if (d != null) detailCache[t.key] = d
        return d
    }

    fun openDetails(t: Title) {
        detailsFor = t
        details = detailCache[t.key]
        detailsError = null
        if (details == null) {
            viewModelScope.launch {
                val d = fetchDetails(t)
                if (detailsFor?.key == t.key) {
                    details = d
                    if (d == null) detailsError = "Couldn't load details from the server."
                }
            }
        }
    }

    fun openDetails(e: ContinueEntry) {
        titleIndex[e.titleKey]?.let { openDetails(it) }
    }

    fun closeDetails() {
        detailsFor = null
    }

    fun toggleFavorite(key: String) {
        prefs.toggleFavorite(key)
        favorites = prefs.favorites()
        syncNow()
    }

    fun refreshLocal() {
        continueList = prefs.continueList()
        progress = prefs.allProgress()
        watched = prefs.watched()
        favorites = prefs.favorites()
        recentChannels = prefs.recentChannels()
    }

    // ---------- Playback ----------

    fun playMovie(ctx: Context, t: Title, d: Details?, resume: Boolean) {
        val a = api ?: return
        val start = if (resume) progress[t.key]?.first ?: 0L else 0L
        val sub = listOfNotNull(d?.year ?: t.shownYear, d?.genre).joinToString(" · ").ifBlank { null }
        ctx.startActivity(
            PlayerActivity.vod(
                ctx, a.movieUrl(t.id, d?.ext ?: t.ext), t.display, sub,
                t.backdrop ?: d?.backdrop ?: t.poster, t.key, t.key, start,
            )
        )
    }

    fun nextEpisode(t: Title, d: Details?): Episode? {
        val all = d?.seasons?.values?.flatten() ?: return null
        if (all.isEmpty()) return null
        val lastId = prefs.lastEpisode(t.id)
        val idx = if (lastId == null) -1 else all.indexOfFirst { it.id == lastId }
        if (idx < 0) return all.first()
        val ep = all[idx]
        return if (ep.key in watched) all.getOrNull(idx + 1) ?: ep else ep
    }

    fun playEpisode(ctx: Context, s: Title, ep: Episode, d: Details?, resume: Boolean) {
        val a = api ?: return
        prefs.setLastEpisode(s.id, ep.id)
        val start = if (resume) progress[ep.key]?.first ?: 0L else 0L
        ctx.startActivity(
            PlayerActivity.vod(
                ctx, a.episodeUrl(ep.id, ep.ext), s.display,
                "S${ep.season}:E${ep.num} · ${ep.cleanTitle}",
                ep.image ?: s.backdrop ?: d?.backdrop ?: s.poster, ep.key, s.key, start,
                seriesId = s.id, queue = episodeQueue(s, ep, d),
            )
        )
    }

    /** The episodes after [ep], in order (specials only if we're already in them), for autoplay. */
    private fun episodeQueue(s: Title, ep: Episode, d: Details?): List<QueueItem> {
        val a = api ?: return emptyList()
        val seasons = d?.seasons ?: return emptyList()
        val all = seasons.keys.sortedWith(compareBy({ it == 0 }, { it }))
            .flatMap { k -> seasons[k].orEmpty().sortedBy { it.num } }
        val i = all.indexOfFirst { it.id == ep.id }
        if (i < 0) return emptyList()
        return all.drop(i + 1)
            .filter { it.season != 0 || ep.season == 0 }
            .take(30)
            .map { e ->
                QueueItem(
                    e.key, a.episodeUrl(e.id, e.ext), "S${e.season}:E${e.num} · ${e.cleanTitle}",
                    e.image ?: s.backdrop ?: d.backdrop ?: s.poster, e.id,
                )
            }
    }

    fun resume(ctx: Context, e: ContinueEntry) {
        val series = titleIndex[e.titleKey]?.takeIf { it.kind == Kind.SERIES }
        if (series == null) {
            ctx.startActivity(PlayerActivity.vod(ctx, e.url, e.title, e.subtitle, e.poster, e.key, e.titleKey, e.position))
            return
        }
        // An episode: load the series' episode list first (briefly) so the next one can autoplay.
        viewModelScope.launch {
            val d = withTimeoutOrNull(5_000) { fetchDetails(series) }
            val epId = e.key.removePrefix("E:")
            val ep = d?.seasons?.values?.flatten()?.firstOrNull { it.id == epId }
            ctx.startActivity(
                PlayerActivity.vod(
                    ctx, e.url, e.title, e.subtitle, e.poster, e.key, e.titleKey, e.position,
                    seriesId = series.id, queue = if (ep != null) episodeQueue(series, ep, d) else emptyList(),
                )
            )
        }
    }

    fun chooseAutoplayNext(on: Boolean) {
        prefs.autoplayNext = on
        autoplayNext = on
    }

    // ---------- Live TV ----------

    fun liveCategories(): List<Category> =
        listOf(Category(RECENT, "Recently Watched"), Category(ALL, "All Channels")) + liveCats

    fun channelsFor(catId: String): List<Channel> = when (catId) {
        RECENT -> recentChannels.mapNotNull { channelIndex[it] }
        ALL -> allChannels
        else -> channelsByCat[catId].orEmpty()
    }

    fun onFocusChannel(ch: Channel) {
        focusedChannel = ch
        epgJob?.cancel()
        val fetched = epgFetched[ch.id]
        if (fetched != null && System.currentTimeMillis() - fetched < 10 * 60_000) return
        val a = api ?: return
        epgJob = viewModelScope.launch {
            delay(350)
            val list = withContext(Dispatchers.IO) { runCatching { a.shortEpg(ch.id) }.getOrNull() } ?: emptyList()
            epg[ch.id] = list
            epgFetched[ch.id] = System.currentTimeMillis()
        }
    }

    private val epgGate = Semaphore(3)

    /** Loads now/next for a channel that's on screen (phone list). Cancelled if it scrolls away first. */
    suspend fun ensureEpg(ch: Channel) {
        val fetched = epgFetched[ch.id]
        if (fetched != null && System.currentTimeMillis() - fetched < 10 * 60_000) return
        val a = api ?: return
        val list = epgGate.withPermit {
            withContext(Dispatchers.IO) { runCatching { a.shortEpg(ch.id) }.getOrNull() }
        } ?: emptyList()
        epg[ch.id] = list
        epgFetched[ch.id] = System.currentTimeMillis()
    }

    fun playLive(ctx: Context, list: List<Channel>, index: Int) {
        if (list.isEmpty()) return
        prefs.addRecentChannel(list[index].id)
        val from = (index - 750).coerceAtLeast(0)
        val to = (from + 1500).coerceAtMost(list.size)
        val window = list.subList(from, to)
        ctx.startActivity(
            PlayerActivity.live(
                ctx,
                window.map { it.id }.toIntArray(),
                ArrayList(window.map { if (it.num > 0) "${it.num}   ${it.name}" else it.name }),
                index - from,
            )
        )
    }

    // ---------- Cross-device sync ----------

    /** Pulls and pushes watch progress, watched marks, My List and last-played episodes. */
    fun syncNow() {
        if (syncCode == null || !SyncManager.configured || syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            syncing = true
            try {
                SyncManager.sync(prefs)
                syncError = null
                lastSync = prefs.lastSync
                refreshLocal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                syncError = when (e) {
                    is UnknownHostException, is java.net.ConnectException, is SocketTimeoutException ->
                        "Couldn't reach the sync server. Check your internet connection."
                    else -> e.message ?: "Sync failed."
                }
            } finally {
                syncing = false
            }
        }
    }

    fun createSyncCode() {
        startSync(SyncManager.newCode())
    }

    /** Returns false if the code isn't valid. Nothing on this device is lost: both sides are merged. */
    fun joinSync(input: String): Boolean {
        val code = SyncManager.normalize(input) ?: run {
            syncError = "That code doesn't look right. It's 8 letters and numbers, like RH-7K2Q-9XMD."
            return false
        }
        startSync(code)
        return true
    }

    private fun startSync(code: String) {
        prefs.syncCode = code
        syncCode = code
        syncError = null
        syncNow()
    }

    fun leaveSync() {
        syncJob?.cancel()
        prefs.syncCode = null
        syncCode = null
        syncError = null
    }

    // ---------- Downloads ----------

    val hasActiveDownloads: Boolean
        get() = downloadMap.values.any { it.state == DlState.QUEUED || it.state == DlState.RUNNING }

    fun refreshDownloads() {
        viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                val target = downloads.target
                DlSnapshot(
                    downloads.all(), downloads.usedBytes(), target, downloads.label(target),
                    target?.let { runCatching { downloads.store(it).freeBytes() }.getOrDefault(-1L) } ?: -1L,
                )
            }
            downloadMap = r.items.associateBy { it.key }
            downloadUsed = r.used
            downloadTarget = r.target
            downloadTargetLabel = r.label
            downloadFree = r.free
        }
    }

    private class DlSnapshot(val items: List<DownloadItem>, val used: Long, val target: String?, val label: String?, val free: Long)

    fun loadDownloadLocations() {
        viewModelScope.launch {
            downloadLocations = withContext(Dispatchers.IO) { downloads.locations() }
        }
    }

    /** Opens the Downloads tab with the location list showing. */
    fun openLocationChooser() {
        closeDetails()
        tab = Tab.DOWNLOADS
        choosingLocation = true
        loadDownloadLocations()
    }

    fun chooseDownloadLocation(id: String) {
        downloads.setTarget(id)
        afterLocationChosen()
    }

    fun chooseDownloadFolder(uri: Uri) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.setTreeTarget(uri) }
            afterLocationChosen()
        }
    }

    private fun afterLocationChosen() {
        choosingLocation = false
        downloadTarget = downloads.target
        val pending = pendingDownloads
        pendingDownloads = emptyList()
        if (pending.isNotEmpty()) queueDownloads(pending) else refreshDownloads()
    }

    private fun queueDownloads(items: List<DownloadItem>) {
        if (downloads.target == null) {
            // Nothing is saved until the person says where: ask first, then queue these.
            pendingDownloads = items
            downloadNotice = "Choose where to save downloads first."
            openLocationChooser()
            return
        }
        downloadNotice = null
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.enqueue(items) }
            DownloadService.kick(getApplication())
            refreshDownloads()
        }
    }

    /** Called when the app comes to the foreground: picks up downloads left unfinished. */
    fun resumeDownloads() {
        viewModelScope.launch(Dispatchers.IO) { DownloadService.kick(getApplication()) }
    }

    private fun fileBase(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), " ").replace(Regex("\\s+"), " ").trim().take(80)

    fun downloadMovie(t: Title, d: Details?) {
        val a = api ?: return
        val url = a.movieUrl(t.id, d?.ext ?: t.ext)
        val year = d?.year ?: t.shownYear
        val base = fileBase(t.display + if (year != null && !t.display.contains(year)) " ($year)" else "")
        queueDownloads(
            listOf(
                DownloadItem(
                    key = t.key, titleKey = t.key, title = t.display,
                    subtitle = listOfNotNull(year, d?.genre).joinToString(" · ").ifBlank { null },
                    poster = t.backdrop ?: d?.backdrop ?: t.poster, url = url,
                    fileName = Downloads.fileNameFor("$base [${t.id}]", url), season = 0, episode = 0,
                    added = System.currentTimeMillis(), target = "",
                )
            )
        )
    }

    fun downloadEpisodes(s: Title, eps: List<Episode>, d: Details?) {
        val a = api ?: return
        val now = System.currentTimeMillis()
        queueDownloads(
            eps.sortedWith(compareBy({ it.season }, { it.num })).mapIndexed { i, ep ->
                val url = a.episodeUrl(ep.id, ep.ext)
                val tag = "S%02dE%02d".format(ep.season, ep.num)
                DownloadItem(
                    key = ep.key, titleKey = s.key, title = s.display,
                    subtitle = "S${ep.season}:E${ep.num} · ${ep.cleanTitle}",
                    poster = ep.image ?: s.backdrop ?: d?.backdrop ?: s.poster, url = url,
                    fileName = Downloads.fileNameFor("${fileBase(s.display)} $tag [${ep.id}]", url),
                    season = ep.season, episode = ep.num, added = now + i, target = "",
                )
            }
        )
    }

    fun removeDownload(key: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.remove(key) }
            refreshDownloads()
        }
    }

    fun retryDownload(key: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { downloads.retry(key) }
            DownloadService.kick(getApplication())
            refreshDownloads()
        }
    }

    fun setMobileDownloads(on: Boolean) {
        downloads.allowMobileData = on
        allowMobileDownloads = on
    }

    /** Status text for a whole season's download button, e.g. "⬇  Download Season 2" or "3 of 8 downloaded". */
    fun seasonDownloadLabel(eps: List<Episode>, season: Int): String {
        val name = if (season == 0) "Specials" else "Season $season"
        val states = eps.map { downloadMap[it.key]?.state }
        return when {
            eps.isEmpty() -> "⬇  Download $name"
            states.all { it == DlState.DONE } -> "✓  $name downloaded"
            states.any { it == DlState.QUEUED || it == DlState.RUNNING } ->
                "⬇  $name: ${states.count { it == DlState.DONE }} of ${eps.size}"
            states.any { it == DlState.DONE } -> "⬇  Download rest of $name"
            else -> "⬇  Download $name"
        }
    }

    fun playDownload(ctx: Context, item: DownloadItem) {
        // For an episode, the following downloaded episodes of the same show play next (works offline).
        val queue = if (!item.titleKey.startsWith("S:")) emptyList() else downloadMap.values
            .filter { it.titleKey == item.titleKey && it.state == DlState.DONE }
            .sortedWith(compareBy({ it.season == 0 }, { it.season }, { it.episode }))
            .dropWhile { it.key != item.key }
            .drop(1)
            .map { QueueItem(it.key, it.url, it.subtitle ?: "", it.poster, it.key.removePrefix("E:")) }
        ctx.startActivity(
            PlayerActivity.vod(
                ctx, item.url, item.title, item.subtitle, item.poster, item.key, item.titleKey,
                progress[item.key]?.first ?: 0L,
                seriesId = item.titleKey.removePrefix("S:").toIntOrNull() ?: 0, queue = queue,
            )
        )
    }

    fun chooseLiveFormat(format: String) {
        prefs.setLiveFormat(format, userChosen = true)
        liveFormat = format
    }
}
