package com.reelhouse.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import com.reelhouse.tv.Shelf
import com.reelhouse.tv.data.Details
import com.reelhouse.tv.data.Kind
import com.reelhouse.tv.data.Title
import kotlinx.coroutines.delay

@Composable
fun BrowseScreen(vm: AppViewModel, rows: List<Shelf>) {
    if (LocalIsTv.current) TvBrowse(vm, rows) else PhoneBrowse(vm, rows)
}

/** Netflix-style page: big hero for the focused title on top, rows of posters underneath. */
@Composable
private fun TvBrowse(vm: AppViewModel, rows: List<Shelf>) {
    val ctx = LocalContext.current
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        Hero(
            vm.heroTitle, vm.heroDetails,
            Modifier
                .fillMaxWidth()
                .weight(0.47f)
        )
        if (rows.isEmpty()) {
            Text(
                "Nothing here yet.",
                Modifier.padding(48.dp),
                color = Palette.Muted,
                fontSize = 18.sp,
            )
        }
        LazyColumn(
            Modifier
                .fillMaxWidth()
                .weight(0.53f),
            contentPadding = PaddingValues(bottom = 60.dp),
        ) {
            itemsIndexed(rows) { ri, row ->
                Text(
                    row.title,
                    Modifier.padding(start = 48.dp, top = 6.dp),
                    color = Palette.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 48.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (row.resumes.isNotEmpty()) {
                        itemsIndexed(row.resumes) { i, e ->
                            ContinueCard(
                                e,
                                onClick = { vm.resume(ctx, e) },
                                requester = if (ri == 0 && i == 0) first else null,
                                onFocus = { vm.onFocusResume(e) },
                            )
                        }
                    } else {
                        itemsIndexed(row.titles) { i, t ->
                            PosterCard(
                                t,
                                onClick = { vm.openDetails(t) },
                                progress = if (t.kind == Kind.MOVIE) vm.progress[t.key]?.let { (p, d) -> if (d > 0) p.toFloat() / d else null } else null,
                                requester = if (ri == 0 && i == 0) first else null,
                                onFocus = { vm.onFocusTitle(t) },
                            )
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        delay(200)
        runCatching { first.requestFocus() }
    }
}

@Composable
fun Hero(t: Title?, d: Details?, modifier: Modifier = Modifier) {
    Box(modifier.background(Palette.Bg)) {
        val img = t?.backdrop ?: d?.backdrop ?: t?.poster ?: d?.poster
        if (img != null) {
            AsyncImage(
                model = img,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.66f)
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
                        0.36f to Palette.Bg,
                        0.62f to Palette.Bg.copy(alpha = 0.55f),
                        1f to Color.Transparent,
                    )
                )
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Palette.Bg))
        )
        if (t != null) {
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth(0.5f)
                    .padding(start = 48.dp, bottom = 6.dp)
            ) {
                Text(
                    t.display,
                    color = Color.White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 34.sp,
                )
                Spacer(Modifier.height(6.dp))
                MetaLine(t, d)
                Spacer(Modifier.height(8.dp))
                val plot = d?.plot ?: t.plot
                if (!plot.isNullOrBlank()) {
                    Text(
                        plot,
                        color = Palette.Text.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun MetaLine(t: Title, d: Details?) {
    val rating = (d?.rating ?: t.rating).takeIf { it > 0 }
    val parts = listOfNotNull(
        if (t.kind == Kind.SERIES) "Series" else "Movie",
        d?.year ?: t.shownYear,
        rating?.let { "★ " + String.format("%.1f", it) },
        d?.duration?.takeIf { t.kind == Kind.MOVIE },
        d?.seasons?.size?.takeIf { it > 0 }?.let { if (it == 1) "1 Season" else "$it Seasons" },
        t.genres.take(3).joinToString(", ").ifEmpty { null } ?: d?.genre,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            parts.joinToString("   •   "),
            color = Palette.Muted,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Phone home: one featured title with buttons, then swipeable rows. Tapping a poster opens its page. */
@Composable
private fun PhoneBrowse(vm: AppViewModel, rows: List<Shelf>) {
    val ctx = LocalContext.current
    val featured = remember(rows) { rows.firstOrNull { it.titles.isNotEmpty() }?.titles?.firstOrNull() }
    LaunchedEffect(featured?.key) { featured?.let { vm.onFocusTitle(it) } }
    val wide = LocalConfiguration.current.screenWidthDp > 600
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            if (featured != null) {
                PhoneHero(vm, featured, if (vm.heroTitle?.key == featured.key) vm.heroDetails else null, wide)
            } else {
                Spacer(Modifier.height(64.dp))
                Text("Nothing here yet.", Modifier.padding(16.dp), color = Palette.Muted, fontSize = 16.sp)
            }
        }
        items(rows) { row ->
            Text(
                row.title,
                Modifier.padding(start = 16.dp, top = 14.dp),
                color = Palette.Text,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (row.resumes.isNotEmpty()) {
                    items(row.resumes) { e -> ContinueCard(e, onClick = { vm.resume(ctx, e) }, width = 200.dp) }
                } else {
                    items(row.titles) { t ->
                        PosterCard(
                            t,
                            onClick = { vm.openDetails(t) },
                            width = 106.dp,
                            progress = if (t.kind == Kind.MOVIE) vm.progress[t.key]?.let { (p, d) -> if (d > 0) p.toFloat() / d else null } else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhoneHero(vm: AppViewModel, t: Title, d: Details?, wide: Boolean) {
    val ctx = LocalContext.current
    val img = if (wide) t.backdrop ?: d?.backdrop ?: t.poster ?: d?.poster
    else t.poster ?: d?.poster ?: d?.backdrop ?: t.backdrop
    val isFav = t.key in vm.favorites
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(if (wide) 2.2f else 0.72f)
            .background(Palette.Surface)
    ) {
        if (img != null) {
            AsyncImage(model = img, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Palette.Bg.copy(alpha = 0.75f),
                        0.18f to Color.Transparent,
                        0.5f to Color.Transparent,
                        1f to Palette.Bg,
                    )
                )
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                t.display,
                color = Color.White,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 32.sp,
            )
            Spacer(Modifier.height(4.dp))
            MetaLine(t, d)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionButton(
                    if (t.kind == Kind.MOVIE) "▶  Play" else "▶  Episodes",
                    onClick = { if (t.kind == Kind.MOVIE) vm.playMovie(ctx, t, d, resume = true) else vm.openDetails(t) },
                    primary = true,
                    compact = true,
                )
                ActionButton(if (isFav) "✓  My List" else "+  My List", onClick = { vm.toggleFavorite(t.key) }, compact = true)
                ActionButton("ⓘ  Info", onClick = { vm.openDetails(t) }, compact = true)
            }
        }
    }
}
