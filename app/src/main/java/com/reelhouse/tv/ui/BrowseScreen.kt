package com.reelhouse.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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

/** Netflix-style page: big hero for the focused title on top, rows of posters underneath. */
@Composable
fun BrowseScreen(vm: AppViewModel, rows: List<Shelf>) {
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
        val img = d?.backdrop ?: t?.backdrop ?: d?.poster ?: t?.poster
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
        d?.genre,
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
