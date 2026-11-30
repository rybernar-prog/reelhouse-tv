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
import com.reelhouse.tv.data.Episode
import com.reelhouse.tv.data.Kind
import com.reelhouse.tv.data.Title
import kotlinx.coroutines.delay

@Composable
fun DetailsScreen(vm: AppViewModel, t: Title) {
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
            }

            if (t.kind == Kind.SERIES && d != null && d.seasons.isNotEmpty()) {
                val seasons = d.seasons.keys.toList()
                val current = season ?: next?.season ?: seasons.first()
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
                        EpisodeCard(
                            ep,
                            fallbackImage = d.backdrop ?: t.backdrop ?: t.poster,
                            progress = vm.progress[ep.key]?.let { (p, dur) -> if (dur > 0) p.toFloat() / dur else null },
                            watched = ep.key in vm.watched,
                            onClick = { vm.playEpisode(ctx, t, ep, d, resume = true) },
                        )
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
