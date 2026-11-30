package com.reelhouse.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.reelhouse.tv.data.DlState
import com.reelhouse.tv.data.DownloadItem
import kotlinx.coroutines.delay
import java.util.Locale

/** Opens the system folder picker, or null on devices that don't have one. */
val LocalPickFolder = staticCompositionLocalOf<(() -> Unit)?> { null }

fun formatBytes(b: Long): String = when {
    b < 0 -> "unknown"
    b >= 1L shl 30 -> String.format(Locale.US, "%.1f GB", b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> String.format(Locale.US, "%.0f MB", b / (1L shl 20).toDouble())
    else -> "${b / 1024} KB"
}

/** Short status for a download button or badge. Null when the item isn't downloaded or queued. */
fun downloadLabel(d: DownloadItem?): String? = when (d?.state) {
    null -> null
    DlState.QUEUED -> "Queued"
    DlState.RUNNING -> d.waiting ?: if (d.total > 0) "${(d.fraction * 100).toInt()}%" else "Downloading"
    DlState.DONE -> "Downloaded"
    DlState.FAILED -> "Failed"
}

@Composable
fun DownloadsScreen(vm: AppViewModel, offline: Boolean = false) {
    val isTv = LocalIsTv.current
    val firstReq = remember { FocusRequester() }
    // Series grouped together in episode order; newest additions first otherwise.
    val items = remember(vm.downloadMap) {
        vm.downloadMap.values
            .groupBy { it.titleKey }
            .values
            .sortedByDescending { g -> g.maxOf { it.added } }
            .flatMap { g -> g.sortedWith(compareBy({ it.season }, { it.episode })) }
    }
    LaunchedEffect(offline) {
        if (offline && isTv) {
            delay(200)
            runCatching { firstReq.requestFocus() }
        }
    }

    LazyColumn(
        Modifier
            .fillMaxSize()
            .padding(start = sidePad(), end = sidePad()),
        contentPadding = PaddingValues(top = if (offline) 32.dp else if (isTv) 72.dp else 60.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else 10.dp),
    ) {
        item {
            Column {
                Text("Downloads", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (offline) {
                    Text(
                        "Your library couldn't load, but downloaded titles still play. Press Back to try the server again.",
                        color = Palette.Text,
                        fontSize = 15.sp,
                    )
                }
                if (!offline) {
                    Spacer(Modifier.height(10.dp))
                    LocationSection(vm)
                }
                if (vm.downloadUsed > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("${formatBytes(vm.downloadUsed)} downloaded", color = Palette.Muted, fontSize = 13.sp)
                }
                if (!offline && !isTv) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Download over", color = Palette.Muted, fontSize = 13.sp)
                        Chip("Wi-Fi only", selected = !vm.allowMobileDownloads, onClick = { vm.setMobileDownloads(false) })
                        Chip("Wi-Fi + mobile", selected = vm.allowMobileDownloads, onClick = { vm.setMobileDownloads(true) })
                    }
                }
                if (items.isEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Nothing downloaded yet. Use the ⬇ Download button on a movie or series page " +
                            "to keep a copy on this device, so it still plays if the stream stops working.",
                        color = Palette.Muted,
                        fontSize = 16.sp,
                    )
                }
            }
        }
        items(items, key = { it.key }) { d ->
            DownloadRow(vm, d, if (d.key == items.firstOrNull()?.key) firstReq else null)
        }
    }
}

/** Where downloads are saved, and the list of places to choose from. */
@Composable
fun LocationSection(vm: AppViewModel) {
    val isTv = LocalIsTv.current
    val pick = LocalPickFolder.current
    val choosing = vm.choosingLocation || vm.downloadTarget == null
    LaunchedEffect(choosing) { if (choosing) vm.loadDownloadLocations() }

    Text("SAVE DOWNLOADS TO", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    if (vm.downloadTarget != null) {
        Text(vm.downloadTargetLabel ?: "…", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("${formatBytes(vm.downloadFree)} free", color = Palette.Muted, fontSize = 13.sp)
    } else {
        Text(
            "Not chosen yet. Nothing is downloaded until you pick a place below. " +
                "Plug in a USB drive first if you want to save there.",
            color = Palette.Text,
            fontSize = 14.sp,
        )
    }
    vm.downloadNotice?.let { Text(it, color = Palette.Accent, fontSize = 13.sp) }
    Spacer(Modifier.height(8.dp))
    if (!choosing) {
        ActionButton("Change location", onClick = { vm.choosingLocation = true }, compact = !isTv)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        vm.downloadLocations.forEach { loc ->
            LocationRow(
                title = loc.label + if (loc.id == vm.downloadTarget) "  ✓" else "",
                detail = loc.detail + if (loc.freeBytes >= 0) " · ${formatBytes(loc.freeBytes)} free" else "",
                onClick = { vm.chooseDownloadLocation(loc.id) },
            )
        }
        if (pick != null) {
            LocationRow(
                title = "Choose a folder…",
                detail = "Pick any folder, including on a USB drive or SD card. Files stay if you uninstall Reelhouse.",
                onClick = pick,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionButton("Refresh drives", onClick = { vm.loadDownloadLocations() }, compact = !isTv)
            if (vm.downloadTarget != null) ActionButton("Cancel", onClick = { vm.choosingLocation = false }, compact = !isTv)
        }
        if (vm.downloadLocations.none { it.removable } && pick == null) {
            Text(
                "No external drive found. Plug one in, make sure the TV shows it under Settings › System › Storage, then tap Refresh drives.",
                color = Palette.Muted,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun LocationRow(title: String, detail: String, onClick: () -> Unit) {
    FocusBox(
        onClick = onClick,
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        focusedScale = 1.02f,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Palette.Surface2)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = Palette.Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun DownloadRow(vm: AppViewModel, d: DownloadItem, requester: FocusRequester?) {
    val ctx = LocalContext.current
    val isTv = LocalIsTv.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface, RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(if (isTv) 176.dp else 112.dp)
                .aspectRatio(16f / 9f)
                .background(Palette.Surface2, RoundedCornerShape(6.dp))
        ) {
            if (!d.poster.isNullOrBlank()) {
                AsyncImage(model = d.poster, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            val p = vm.progress[d.key]
            if (p != null && p.second > 0) ProgressBar(p.first.toFloat() / p.second, Modifier.align(Alignment.BottomCenter))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.title, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            d.subtitle?.let { Text(it, color = Palette.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val status = when (d.state) {
                DlState.DONE -> "✓ Downloaded" + if (d.total > 0) " · ${formatBytes(d.total)}" else ""
                DlState.RUNNING -> (d.waiting ?: "Downloading") +
                    if (d.total > 0) " · ${formatBytes(d.bytes)} of ${formatBytes(d.total)}" else ""
                DlState.QUEUED -> "Queued"
                DlState.FAILED -> d.error ?: "Failed"
            }
            Text(status, color = if (d.state == DlState.FAILED) Palette.Accent else Palette.Text, fontSize = 13.sp, maxLines = 2)
            if (d.state == DlState.RUNNING) {
                Spacer(Modifier.height(6.dp))
                ProgressBar(d.fraction)
            }
            if (!isTv) {
                Spacer(Modifier.height(8.dp))
                RowButtons(vm, d, requester, ctx)
            }
        }
        if (isTv) {
            Spacer(Modifier.width(16.dp))
            RowButtons(vm, d, requester, ctx)
        }
    }
}

@Composable
private fun RowButtons(vm: AppViewModel, d: DownloadItem, requester: FocusRequester?, ctx: android.content.Context) {
    val compact = !LocalIsTv.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        when (d.state) {
            DlState.DONE -> ActionButton("▶  Play", onClick = { vm.playDownload(ctx, d) }, primary = true, requester = requester, compact = compact)
            DlState.FAILED -> ActionButton("Retry", onClick = { vm.retryDownload(d.key) }, requester = requester, compact = compact)
            else -> {}
        }
        ActionButton(
            if (d.state == DlState.DONE) "Delete" else "Cancel",
            onClick = { vm.removeDownload(d.key) },
            requester = if (d.state == DlState.DONE || d.state == DlState.FAILED) null else requester,
            compact = compact,
        )
    }
}
