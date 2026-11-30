package com.reelhouse.tv.ui

import android.text.format.DateFormat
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.reelhouse.tv.AppViewModel
import com.reelhouse.tv.data.Channel
import com.reelhouse.tv.data.EpgEntry
import kotlinx.coroutines.delay
import java.util.Date

@Composable
fun LiveScreen(vm: AppViewModel) {
    if (LocalIsTv.current) TvLive(vm) else PhoneLive(vm)
}

/** TiviMate-style live TV: groups on the left, channels in the middle, now/next guide on the right. */
@Composable
private fun TvLive(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cats = remember(vm.liveCats) { vm.liveCategories() }
    val channels = vm.channelsFor(vm.liveCat)
    val firstChannel = remember { FocusRequester() }
    val listState = rememberLazyListState()

    LaunchedEffect(vm.liveCat) { listState.scrollToItem(0) }

    Row(
        Modifier
            .fillMaxSize()
            .padding(start = 40.dp, end = 40.dp, top = 68.dp)
    ) {
        LazyColumn(
            Modifier
                .width(250.dp)
                .fillMaxHeight(),
            contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(cats) { c ->
                val selected = c.id == vm.liveCat
                FocusBox(
                    onClick = {
                        vm.liveCat = c.id
                        runCatching { firstChannel.requestFocus() }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    focusedScale = 1.03f,
                    outline = false,
                ) { focused ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                when {
                                    focused -> Color.White
                                    selected -> Palette.Surface2
                                    else -> Color.Transparent
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (selected) {
                            Box(
                                Modifier
                                    .size(width = 3.dp, height = 18.dp)
                                    .background(Palette.Accent)
                            )
                            Spacer(Modifier.width(10.dp))
                        }
                        Text(
                            c.name,
                            color = if (focused) Color.Black else if (selected) Color.White else Palette.Muted,
                            fontSize = 15.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.width(20.dp))

        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            if (channels.isEmpty()) {
                Text(
                    if (vm.liveCat == com.reelhouse.tv.RECENT) "Channels you watch will show up here." else "No channels in this group.",
                    Modifier.padding(top = 16.dp),
                    color = Palette.Muted,
                    fontSize = 16.sp,
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = 8.dp, horizontal = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(channels) { i, ch ->
                    ChannelRow(
                        ch,
                        nowTitle = vm.epg[ch.id]?.let { nowOf(it)?.title },
                        requester = if (i == 0) firstChannel else null,
                        onFocus = { vm.onFocusChannel(ch) },
                        onClick = { vm.playLive(ctx, channels, i) },
                    )
                }
            }
        }

        Spacer(Modifier.width(24.dp))

        GuidePanel(vm)
    }
}

private fun nowOf(list: List<EpgEntry>): EpgEntry? {
    val now = System.currentTimeMillis()
    return list.firstOrNull { now >= it.start && now < it.end }
}

@Composable
private fun ChannelRow(
    ch: Channel,
    nowTitle: String?,
    requester: FocusRequester?,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    FocusBox(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp),
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1.02f,
        requester = requester,
        outline = false,
        onFocus = onFocus,
    ) { focused ->
        Row(
            Modifier
                .fillMaxSize()
                .background(if (focused) Color.White else Palette.Surface.copy(alpha = 0.7f))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (ch.num > 0) "${ch.num}" else "",
                Modifier.width(46.dp),
                color = if (focused) Color.DarkGray else Palette.Muted,
                fontSize = 14.sp,
            )
            Box(Modifier.size(width = 64.dp, height = 38.dp), contentAlignment = Alignment.Center) {
                if (!ch.logo.isNullOrBlank()) {
                    AsyncImage(
                        model = ch.logo,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    ch.name,
                    color = if (focused) Color.Black else Palette.Text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!nowTitle.isNullOrBlank()) {
                    Text(
                        nowTitle,
                        color = if (focused) Color.DarkGray else Palette.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun GuidePanel(vm: AppViewModel) {
    val ctx = LocalContext.current
    val fmt = remember { DateFormat.getTimeFormat(ctx) }
    Column(
        Modifier
            .width(300.dp)
            .fillMaxHeight()
            .padding(top = 8.dp)
    ) {
        val ch = vm.focusedChannel
        if (ch == null) {
            Text("Highlight a channel to see what's on.", color = Palette.Muted, fontSize = 15.sp)
            return@Column
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(150.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Palette.Surface),
            contentAlignment = Alignment.Center,
        ) {
            if (!ch.logo.isNullOrBlank()) {
                AsyncImage(
                    model = ch.logo,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(22.dp),
                    contentScale = ContentScale.Fit,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(ch.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2)
        Spacer(Modifier.height(12.dp))
        val list = vm.epg[ch.id]
        when {
            list == null -> Text("Loading guide…", color = Palette.Muted, fontSize = 14.sp)
            list.isEmpty() -> Text("No guide information for this channel.", color = Palette.Muted, fontSize = 14.sp)
            else -> {
                val now = nowOf(list)
                val next = list.firstOrNull { it.start >= (now?.end ?: System.currentTimeMillis()) }
                if (now != null) {
                    Text("NOW", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(now.title, color = Palette.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text(
                        "${fmt.format(Date(now.start))} – ${fmt.format(Date(now.end))}",
                        color = Palette.Muted,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.height(6.dp))
                    val span = (now.end - now.start).coerceAtLeast(1)
                    ProgressBar((System.currentTimeMillis() - now.start).toFloat() / span)
                    now.description?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = Palette.Muted, fontSize = 13.sp, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
                    }
                }
                if (next != null) {
                    Spacer(Modifier.height(14.dp))
                    Text("NEXT", color = Palette.Muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${fmt.format(Date(next.start))}   ${next.title}",
                        color = Palette.Text,
                        fontSize = 14.sp,
                        maxLines = 2,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Tip: while watching, press Up/Down to flip channels.",
            color = Palette.Muted.copy(alpha = 0.7f),
            fontSize = 12.sp,
        )
    }
}

/** Phone live TV: group chips across the top, a full-width channel list with what's on now. */
@Composable
private fun PhoneLive(vm: AppViewModel) {
    val ctx = LocalContext.current
    val cats = remember(vm.liveCats) { vm.liveCategories() }
    val channels = vm.channelsFor(vm.liveCat)
    val listState = rememberLazyListState()
    LaunchedEffect(vm.liveCat) { listState.scrollToItem(0) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 56.dp)
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(cats) { c -> Chip(c.name, selected = c.id == vm.liveCat, onClick = { vm.liveCat = c.id }) }
        }
        if (channels.isEmpty()) {
            Text(
                if (vm.liveCat == com.reelhouse.tv.RECENT) "Channels you watch will show up here." else "No channels in this group.",
                Modifier.padding(16.dp),
                color = Palette.Muted,
                fontSize = 15.sp,
            )
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            itemsIndexed(channels) { i, ch ->
                LaunchedEffect(ch.id) {
                    delay(400)
                    vm.ensureEpg(ch)
                }
                PhoneChannelRow(ch, vm.epg[ch.id], onClick = { vm.playLive(ctx, channels, i) })
            }
        }
    }
}

@Composable
private fun PhoneChannelRow(ch: Channel, guide: List<EpgEntry>?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val fmt = remember { DateFormat.getTimeFormat(ctx) }
    val now = guide?.let { nowOf(it) }
    FocusBox(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1f,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.Surface.copy(alpha = 0.8f))
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(width = 58.dp, height = 36.dp), contentAlignment = Alignment.Center) {
                    if (!ch.logo.isNullOrBlank()) {
                        AsyncImage(model = ch.logo, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        (if (ch.num > 0) "${ch.num}  " else "") + ch.name,
                        color = Palette.Text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        when {
                            now != null -> "${fmt.format(Date(now.start))}  ${now.title}"
                            guide == null -> " "
                            else -> "No guide info"
                        },
                        color = Palette.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("▶", color = Palette.Muted, fontSize = 16.sp, modifier = Modifier.padding(start = 8.dp))
            }
            if (now != null) {
                val span = (now.end - now.start).coerceAtLeast(1)
                ProgressBar((System.currentTimeMillis() - now.start).toFloat() / span, Modifier.height(2.dp))
            }
        }
    }
}
