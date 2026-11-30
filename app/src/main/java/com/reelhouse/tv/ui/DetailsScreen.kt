package com.reelhouse.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.reelhouse.tv.AppViewModel
import com.reelhouse.tv.Tab
import com.reelhouse.tv.data.Details
import com.reelhouse.tv.data.DlState
import com.reelhouse.tv.data.Episode
import com.reelhouse.tv.data.Kind
import com.reelhouse.tv.data.Title
import kotlinx.coroutines.delay

@Composable
fun DetailsScreen(vm: AppViewModel, t: Title) {
    if (LocalIsTv.current) TvDetails(vm, t) else PhoneDetails(vm, t)
}

@Composable
private fun TvDetails(vm: AppViewModel, t: Title) {
    val ctx = LocalContext.current
    val d = vm.details
    val playReq = remember(t.key) { FocusRequester() }
    var season by remember(t.key) { mutableStateOf<Int?>(null) }
    val isFav = t.key in vm.favorites

    LaunchedEffect(t.key) {
        delay(150)
        runCatching { playReq.requestFocus() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
    ) {
        val img = d?.backdrop ?: t.backdrop ?: d?.poster ?: t.poster
        if (img != null) {
            AsyncImage(
                model = img,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .fillMaxHeight(0.78f)
                    .align(Alignment.TopEnd),
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Palette.Bg,
                        0.33f to Palette.Bg,
                        0.65f to Palette.Bg.copy(alpha = 0.45f),
                        1f to Color.Transparent,
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.45f to Color.Transparent, 0.78f to Palette.Bg))
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 48.dp, end = 48.dp, top = 44.dp, bottom = 40.dp)
        ) {
            Text(
                t.display,
                Modifier.fillMaxWidth(0.6f),
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Black,
                lineHeight = 38.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            MetaLine(t, d)
            Spacer(Modifier.height(12.dp))
            val plot = d?.plot ?: t.plot
            Text(
                plot ?: if (d == null && vm.detailsError == null) "Loading…" else "",
                Modifier.fillMaxWidth(0.55f),
                color = Palette.Text.copy(alpha = 0.88f),
                fontSize = 15.sp,
                lineHeight = 21.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            d?.cast?.let {
                Spacer(Modifier.height(8.dp))
                Text(
                    "Starring: $it",
                    Modifier.fillMaxWidth(0.55f),
                    color = Palette.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            d?.director?.let {
                Text(
                    "Director: $it",
                    Modifier.fillMaxWidth(0.55f),
                    color = Palette.Muted,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            vm.detailsError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = Palette.Accent, fontSize = 14.sp)
            }
            Spacer(Modifier.height(22.dp))

            val next: Episode? = if (t.kind == Kind.SERIES) vm.nextEpisode(t, d) else null
            val seasonList = d?.seasons?.keys?.toList().orEmpty()
            val current = season ?: next?.season ?: seasonList.firstOrNull()
            val seasonEps = current?.let { d?.seasons?.get(it) }.orEmpty()
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (t.kind == Kind.MOVIE) {
                    val hasProgress = vm.progress[t.key] != null
                    ActionButton(
                        if (hasProgress) "▶   Resume" else "▶   Play",
                        onClick = { vm.playMovie(ctx, t, d, resume = true) },
                        primary = true,
                        requester = playReq,
                    )
                    if (hasProgress) {
                        ActionButton("↺   Start Over", onClick = { vm.playMovie(ctx, t, d, resume = false) })
                    }
                } else {
                    val label = when {
                        next != null && vm.progress[next.key] != null -> "▶   Resume S${next.season}:E${next.num}"
                        next != null -> "▶   Play S${next.season}:E${next.num}"
                        d == null && vm.detailsError == null -> "Loading episodes…"
                        else -> "No episodes found"
                    }
                    ActionButton(
                        label,
                        onClick = { next?.let { vm.playEpisode(ctx, t, it, d, resume = true) } },
                        primary = true,
                        requester = playReq,
                    )
                }
                ActionButton(
                    if (isFav) "✓   My List" else "+   My List",
                    onClick = { vm.toggleFavorite(t.key) },
                )
                if (t.kind == Kind.MOVIE) {
                    MovieDownloadButton(vm, t, d) { label, onClick -> ActionButton(label, onClick = onClick) }
                } else if (current != null && seasonEps.isNotEmpty()) {
                    ActionButton(
                        vm.seasonDownloadLabel(seasonEps, current),
                        onClick = { vm.downloadEpisodes(t, seasonEps, d) },
                    )
                }
            }

            if (t.kind == Kind.SERIES && d != null && d.seasons.isNotEmpty() && current != null) {
                val seasons = seasonList
                Spacer(Modifier.height(26.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 6.dp),
                ) {
                    items(seasons) { s ->
                        Chip(
                            if (s == 0) "Specials" else "Season $s",
                            selected = s == current,
                            onClick = { season = s },
                            onFocus = { season = s },
                        )
                    }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(vertical = 12.dp, horizontal = 4.dp),
                ) {
                    items(d.seasons[current].orEmpty()) { ep ->
                        Column {
                            EpisodeCard(
                                ep,
                                fallbackImage = d.backdrop ?: t.backdrop ?: t.poster,
                                progress = vm.progress[ep.key]?.let { (p, dur) -> if (dur > 0) p.toFloat() / dur else null },
                                watched = ep.key in vm.watched,
                                downloaded = downloadLabel(vm.downloadMap[ep.key]),
                                onClick = { vm.playEpisode(ctx, t, ep, d, resume = true) },
                            )
                            Spacer(Modifier.height(6.dp))
                            EpisodeDownloadButton(vm, t, ep, d)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeCard(
    ep: Episode,
    fallbackImage: String?,
    progress: Float?,
    watched: Boolean,
    downloaded: String?,
    onClick: () -> Unit,
) {
    Column(Modifier.width(240.dp)) {
        FocusBox(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Palette.Surface)
            )
            val img = ep.image ?: fallbackImage
            if (img != null) {
                AsyncImage(
                    model = img,
                    contentDescription = ep.cleanTitle,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    alpha = if (ep.image == null) 0.35f else 1f,
                )
            }
            Text(
                "${ep.num}",
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp),
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Black,
            )
            if (watched) {
                Text(
                    "✓ Watched",
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color.Black.copy(alpha = 0.7f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    color = Color.White,
                    fontSize = 11.sp,
                )
            }
            downloaded?.let { DownloadBadge(it, Modifier.align(Alignment.TopStart)) }
            if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomCenter))
        }
        Text(
            ep.cleanTitle,
            Modifier.padding(top = 8.dp),
            color = Palette.Text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val meta = listOfNotNull(
            "E${ep.num}",
            ep.durationSecs.takeIf { it > 0 }?.let { "${it / 60} min" },
        ).joinToString(" · ")
        Text(meta, color = Palette.Muted, fontSize = 12.sp)
        ep.plot?.let {
            Text(it, color = Palette.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun PhoneDetails(vm: AppViewModel, t: Title) {
    val ctx = LocalContext.current
    val d = vm.details
    var season by remember(t.key) { mutableStateOf<Int?>(null) }
    val isFav = t.key in vm.favorites
    val next: Episode? = if (t.kind == Kind.SERIES) vm.nextEpisode(t, d) else null

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Bg)
            .verticalScroll(rememberScrollState())
            .padding(bottom = 32.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Palette.Surface)
        ) {
            val img = d?.backdrop ?: t.backdrop ?: d?.poster ?: t.poster
            if (img != null) {
                AsyncImage(model = img, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(0.6f to Color.Transparent, 1f to Palette.Bg))
            )
            FocusBox(
                onClick = { vm.closeDetails() },
                modifier = Modifier.padding(12.dp),
                shape = RoundedCornerShape(50),
                focusedScale = 1f,
                outline = false,
            ) {
                Text(
                    "←",
                    Modifier
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    color = Color.White,
                    fontSize = 22.sp,
                )
            }
        }

        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(
                t.display,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                lineHeight = 28.sp,
            )
            Spacer(Modifier.height(4.dp))
            MetaLine(t, d)
            Spacer(Modifier.height(14.dp))

            if (t.kind == Kind.MOVIE) {
                val hasProgress = vm.progress[t.key] != null
                WideButton(if (hasProgress) "▶  Resume" else "▶  Play", onClick = { vm.playMovie(ctx, t, d, resume = true) }, primary = true)
                if (hasProgress) {
                    Spacer(Modifier.height(8.dp))
                    WideButton("↺  Start Over", onClick = { vm.playMovie(ctx, t, d, resume = false) })
                }
            } else {
                val label = when {
                    next != null && vm.progress[next.key] != null -> "▶  Resume S${next.season}:E${next.num}"
                    next != null -> "▶  Play S${next.season}:E${next.num}"
                    d == null && vm.detailsError == null -> "Loading episodes…"
                    else -> "No episodes found"
                }
                WideButton(label, onClick = { next?.let { vm.playEpisode(ctx, t, it, d, resume = true) } }, primary = true)
            }
            Spacer(Modifier.height(8.dp))
            WideButton(if (isFav) "✓  In My List" else "+  My List", onClick = { vm.toggleFavorite(t.key) })
            if (t.kind == Kind.MOVIE) {
                Spacer(Modifier.height(8.dp))
                MovieDownloadButton(vm, t, d) { label, onClick -> WideButton(label, onClick = onClick) }
            }

            Spacer(Modifier.height(14.dp))
            val plot = d?.plot ?: t.plot
            Text(
                plot ?: if (d == null && vm.detailsError == null) "Loading…" else "",
                color = Palette.Text.copy(alpha = 0.9f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            d?.cast?.let {
                Spacer(Modifier.height(8.dp))
                Text("Starring: $it", color = Palette.Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            d?.director?.let {
                Text("Director: $it", color = Palette.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            vm.detailsError?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = Palette.Accent, fontSize = 14.sp)
            }
        }

        if (t.kind == Kind.SERIES && d != null && d.seasons.isNotEmpty()) {
            val seasons = d.seasons.keys.toList()
            val current = season ?: next?.season ?: seasons.first()
            Spacer(Modifier.height(18.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                items(seasons) { s ->
                    Chip(if (s == 0) "Specials" else "Season $s", selected = s == current, onClick = { season = s })
                }
            }
            val eps = d.seasons[current].orEmpty()
            if (eps.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.padding(horizontal = 16.dp)) {
                    WideButton(vm.seasonDownloadLabel(eps, current), onClick = { vm.downloadEpisodes(t, eps, d) })
                }
            }
            Spacer(Modifier.height(8.dp))
            eps.forEach { ep ->
                PhoneEpisodeRow(
                    ep,
                    fallbackImage = d.backdrop ?: t.backdrop ?: t.poster,
                    progress = vm.progress[ep.key]?.let { (p, dur) -> if (dur > 0) p.toFloat() / dur else null },
                    watched = ep.key in vm.watched,
                    onClick = { vm.playEpisode(ctx, t, ep, d, resume = true) },
                    download = { EpisodeDownloadButton(vm, t, ep, d) },
                )
            }
        }
    }
}

@Composable
private fun PhoneEpisodeRow(
    ep: Episode,
    fallbackImage: String?,
    progress: Float?,
    watched: Boolean,
    onClick: () -> Unit,
    download: @Composable () -> Unit,
) {
    FocusBox(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1f,
    ) {
        Row(Modifier.fillMaxWidth().padding(4.dp)) {
            Box(
                Modifier
                    .width(136.dp)
                    .aspectRatio(16f / 9f)
                    .background(Palette.Surface, RoundedCornerShape(6.dp))
            ) {
                val img = ep.image ?: fallbackImage
                if (img != null) {
                    AsyncImage(
                        model = img,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        alpha = if (ep.image == null) 0.35f else 1f,
                    )
                }
                Text(
                    "▶",
                    Modifier.align(Alignment.Center),
                    color = Color.White,
                    fontSize = 18.sp,
                )
                if (progress != null && progress > 0f) ProgressBar(progress, Modifier.align(Alignment.BottomCenter))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${ep.num}. ${ep.cleanTitle}",
                    color = Palette.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    ep.durationSecs.takeIf { it > 0 }?.let { "${it / 60} min" },
                    if (watched) "✓ Watched" else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, color = Palette.Muted, fontSize = 12.sp)
                ep.plot?.let {
                    Text(it, color = Palette.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp)
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().padding(start = 168.dp, end = 12.dp, bottom = 4.dp)) { download() }
}

/** Download / progress / downloaded button for a movie. Tapping it while saved or in progress opens Downloads. */
@Composable
private fun MovieDownloadButton(
    vm: AppViewModel,
    t: Title,
    d: Details?,
    button: @Composable (String, () -> Unit) -> Unit,
) {
    val item = vm.downloadMap[t.key]
    val label = when (item?.state) {
        null -> "⬇  Download"
        DlState.FAILED -> "⚠  Download failed · Retry"
        DlState.DONE -> "✓  Downloaded"
        else -> "⬇  " + downloadLabel(item)
    }
    button(label) {
        when (item?.state) {
            null -> vm.downloadMovie(t, d)
            DlState.FAILED -> vm.retryDownload(t.key)
            else -> { vm.closeDetails(); vm.tab = Tab.DOWNLOADS }
        }
    }
}

@Composable
private fun EpisodeDownloadButton(vm: AppViewModel, s: Title, ep: Episode, d: Details?) {
    val item = vm.downloadMap[ep.key]
    Chip(
        when (item?.state) {
            null -> "⬇ Download"
            DlState.FAILED -> "⚠ Retry"
            DlState.DONE -> "✓ Downloaded"
            else -> "⬇ " + downloadLabel(item)
        },
        selected = item?.state == DlState.DONE,
        onClick = {
            when (item?.state) {
                null -> vm.downloadEpisodes(s, listOf(ep), d)
                DlState.FAILED -> vm.retryDownload(ep.key)
                else -> { vm.closeDetails(); vm.tab = Tab.DOWNLOADS }
            }
        },
    )
}

@Composable
private fun DownloadBadge(text: String, modifier: Modifier) {
    Text(
        (if (text == "Downloaded") "✓ " else "⬇ ") + text,
        modifier
            .padding(8.dp)
            .background(Color.Black.copy(alpha = 0.7f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = Color.White,
        fontSize = 11.sp,
    )
}
