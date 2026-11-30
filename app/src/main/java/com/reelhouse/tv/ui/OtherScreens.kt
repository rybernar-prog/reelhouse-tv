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
            .padding(start = sidePad(), end = sidePad(), top = if (LocalIsTv.current) 72.dp else 60.dp)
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
            placeholder = { Text("Search movies and series") },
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
