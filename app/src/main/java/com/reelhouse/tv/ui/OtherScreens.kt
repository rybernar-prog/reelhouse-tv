package com.reelhouse.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelhouse.tv.AppViewModel
import com.reelhouse.tv.Tab
import android.text.format.DateUtils
import com.reelhouse.tv.data.SyncManager
import com.reelhouse.tv.data.Tmdb
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import com.reelhouse.tv.data.Title
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(vm: AppViewModel) {
    val fieldReq = remember { FocusRequester() }
    val results = remember(vm.query, vm.movies, vm.series) { vm.search(vm.query) }
    val isTv = LocalIsTv.current
    LaunchedEffect(Unit) {
        if (!isTv) return@LaunchedEffect
        delay(200)
        runCatching { fieldReq.requestFocus() }
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = sidePad(), end = sidePad(), top = if (isTv) 72.dp else 60.dp)
    ) {
        OutlinedTextField(
            value = vm.query,
            onValueChange = { vm.query = it },
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .focusRequester(fieldReq),
            enabled = LocalInteractive.current,
            singleLine = true,
            placeholder = { Text("Search movies and series by name") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = fieldColors(),
        )
        Spacer(Modifier.height(10.dp))
        if (vm.query.trim().length >= 2 && results.isEmpty()) {
            Text("No matches for \"${vm.query.trim()}\".", color = Palette.Muted, fontSize = 16.sp)
        }
        TitleGrid(vm, results)
    }
}

@Composable
fun MyListScreen(vm: AppViewModel) {
    val items = remember(vm.favorites, vm.movies, vm.series) { vm.favoriteTitles() }
    Column(
        Modifier
            .fillMaxSize()
            .padding(start = sidePad(), end = sidePad(), top = if (LocalIsTv.current) 72.dp else 60.dp)
    ) {
        Text("My List", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        if (items.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Add movies and series with the “+ My List” button on their page.",
                color = Palette.Muted,
                fontSize = 16.sp,
            )
        }
        TitleGrid(vm, items)
    }
}

@Composable
private fun TitleGrid(vm: AppViewModel, titles: List<Title>) {
    val isTv = LocalIsTv.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(if (isTv) 118.dp else 100.dp),
        contentPadding = PaddingValues(vertical = 14.dp, horizontal = if (isTv) 6.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(if (isTv) 16.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 12.dp),
    ) {
        items(titles) { t ->
            PosterCard(t, onClick = { vm.openDetails(t) }, width = if (isTv) 118.dp else null)
        }
    }
}

@Composable
fun SettingsScreen(vm: AppViewModel) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = sidePad(), end = sidePad(), top = if (LocalIsTv.current) 72.dp else 60.dp)
    ) {
        Text("Settings", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(14.dp))
        Text("ACCOUNT", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        vm.accountInfo.forEach { Text(it, color = Palette.Text, fontSize = 15.sp) }
        Spacer(Modifier.height(22.dp))
        Text("LIVE TV STREAM FORMAT", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text(
            "If channels won't play, try the other format.",
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton(
                (if (vm.liveFormat == "ts") "✓  " else "") + "MPEG-TS",
                onClick = { vm.chooseLiveFormat("ts") },
                compact = !LocalIsTv.current,
            )
            ActionButton(
                (if (vm.liveFormat == "m3u8") "✓  " else "") + "HLS (m3u8)",
                onClick = { vm.chooseLiveFormat("m3u8") },
                compact = !LocalIsTv.current,
            )
        }
        Spacer(Modifier.height(22.dp))
        PlaybackSettings(vm)
        Spacer(Modifier.height(22.dp))
        BrowseSettings(vm)
        Spacer(Modifier.height(22.dp))
        LocationSection(vm)
        Spacer(Modifier.height(22.dp))
        SyncSettings(vm)
        Spacer(Modifier.height(22.dp))
        Text("LIBRARY", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Refresh library", onClick = { vm.load() })
            ActionButton("Sign out", onClick = { vm.logout() })
        }
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.White,
    unfocusedTextColor = Palette.Text,
    disabledTextColor = Palette.Muted,
    focusedBorderColor = Color.White,
    unfocusedBorderColor = Palette.Muted.copy(alpha = 0.6f),
    cursorColor = Palette.Accent,
    focusedLabelColor = Color.White,
    unfocusedLabelColor = Palette.Muted,
    focusedPlaceholderColor = Palette.Muted,
    unfocusedPlaceholderColor = Palette.Muted,
    focusedContainerColor = Palette.Surface,
    unfocusedContainerColor = Palette.Surface,
)

@Composable
private fun PlaybackSettings(vm: AppViewModel) {
    Text("PLAYBACK", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    Text(
        "When an episode's credits start, offer the next one and play it after 10 seconds. " +
            "Reelhouse learns where each show's credits begin from when you usually stop watching.",
        color = Palette.Muted,
        fontSize = 13.sp,
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("Autoplay next episode", selected = vm.autoplayNext, onClick = { vm.chooseAutoplayNext(true) })
        Chip("Ask first", selected = !vm.autoplayNext, onClick = { vm.chooseAutoplayNext(false) })
    }
    Spacer(Modifier.height(4.dp))
    Text(
        if (LocalIsTv.current) "In the player, press ▲ (or the Menu or Subtitles button) for audio language and subtitles. Your choice is remembered for each show."
        else "In the player, tap Audio & subtitles to change language. Your choice is remembered for each show.",
        color = Palette.Muted,
        fontSize = 13.sp,
    )
}

@Composable
private fun BrowseSettings(vm: AppViewModel) {
    Text("MOVIES & SERIES ROWS", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    if (!Tmdb.configured) {
        Text(
            "Rows follow your provider's categories. Add a TMDB key (see TMDB.md) for genre rows and better posters.",
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        return
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip("By genre", selected = vm.browseByGenre, onClick = { vm.chooseBrowseByGenre(true) })
        Chip("By provider category", selected = !vm.browseByGenre, onClick = { vm.chooseBrowseByGenre(false) })
    }
    Spacer(Modifier.height(6.dp))
    vm.tmdbStatus?.let { Text(it, color = Palette.Text, fontSize = 13.sp) }
    Text(
        "Genres, posters and ratings from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB.",
        color = Palette.Muted,
        fontSize = 12.sp,
    )
}

@Composable
private fun SyncSettings(vm: AppViewModel) {
    val isTv = LocalIsTv.current
    var draft by remember { mutableStateOf("") }
    Text("SYNC ACROSS DEVICES", color = Palette.Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    if (!SyncManager.configured) {
        Text(
            "Sync isn't set up in this build. Add the Firebase settings described in SYNC.md, then install the new build.",
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        return
    }
    val code = vm.syncCode
    if (code == null) {
        Text(
            "Keep your place, watched episodes and My List in step between your phone and TV.",
            color = Palette.Text,
            fontSize = 15.sp,
        )
        Text(
            "On your first device, create a code. On the others, enter that code. Both devices need the same Xtream login.",
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        ActionButton("Create sync code", onClick = { vm.createSyncCode() }, compact = !isTv)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it.uppercase().take(14) },
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth(),
            enabled = LocalInteractive.current,
            singleLine = true,
            placeholder = { Text("Code from your other device, e.g. RH-7K2Q-9XMD") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (vm.joinSync(draft)) draft = "" }),
            colors = fieldColors(),
        )
        Spacer(Modifier.height(8.dp))
        ActionButton("Join with this code", onClick = { if (vm.joinSync(draft)) draft = "" }, compact = !isTv)
    } else {
        Text("Sync code", color = Palette.Muted, fontSize = 13.sp)
        Text(code, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        val status = when {
            vm.syncing -> "Syncing…"
            vm.lastSync > 0 -> "Last synced " + DateUtils.getRelativeTimeSpanString(vm.lastSync, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            else -> "Not synced yet"
        }
        Text(status, color = Palette.Text, fontSize = 15.sp)
        Text(
            "Enter this code on your other devices. Anyone with the code can see and change what you've watched, so keep it private.",
            color = Palette.Muted,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Sync now", onClick = { vm.syncNow() }, compact = !isTv)
            ActionButton("Turn off sync", onClick = { vm.leaveSync() }, compact = !isTv)
        }
    }
    vm.syncError?.let {
        Spacer(Modifier.height(6.dp))
        Text(it, color = Palette.Accent, fontSize = 13.sp)
    }
}
