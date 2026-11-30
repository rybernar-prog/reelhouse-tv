package com.reelhouse.tv

import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reelhouse.tv.ui.ActionButton
import com.reelhouse.tv.ui.AppTheme
import com.reelhouse.tv.ui.BrowseScreen
import com.reelhouse.tv.ui.DetailsScreen
import com.reelhouse.tv.ui.FocusBox
import com.reelhouse.tv.ui.FocusMemory
import com.reelhouse.tv.ui.LiveScreen
import com.reelhouse.tv.ui.LocalFocusMemory
import com.reelhouse.tv.ui.LocalInteractive
import com.reelhouse.tv.ui.LocalIsTv
import com.reelhouse.tv.ui.MyListScreen
import com.reelhouse.tv.ui.Palette
import com.reelhouse.tv.ui.SearchScreen
import com.reelhouse.tv.ui.SettingsScreen
import com.reelhouse.tv.ui.DownloadsScreen
import com.reelhouse.tv.ui.LocalPickFolder
import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import com.reelhouse.tv.data.DlState
import com.reelhouse.tv.ui.fieldColors
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    /** System folder picker, used to save downloads to a USB drive or SD card folder. */
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseDownloadFolder(uri)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isTv = (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        // Some TVs don't ship the system folder picker; only offer it where it exists.
        val canPick = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).resolveActivity(packageManager) != null
        val picker: (() -> Unit)? = if (canPick) {
            { runCatching { pickFolder.launch(null) } }
        } else null
        setContent {
            // Ask once to show download progress notifications (Android 13+), the first time something downloads.
            LaunchedEffect(vm.hasActiveDownloads) {
                if (vm.hasActiveDownloads && Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    val p = getPreferences(MODE_PRIVATE)
                    if (!p.getBoolean("asked_notif", false)) {
                        p.edit().putBoolean("asked_notif", true).apply()
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            CompositionLocalProvider(LocalIsTv provides isTv, LocalPickFolder provides picker) {
            AppTheme {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Palette.Bg)
                ) {
                    when (val p = vm.phase) {
                        Phase.Login -> LoginScreen(vm)
                        Phase.Loading -> LoadingScreen()
                        is Phase.Error -> if (vm.offlineDownloads) {
                            BackHandler { vm.offlineDownloads = false }
                            DownloadsScreen(vm, offline = true)
                        } else {
                            ErrorScreen(
                                p.message,
                                onRetry = { vm.load() },
                                onSignOut = { vm.logout() },
                                onDownloads = if (vm.downloadMap.values.any { it.state == DlState.DONE }) {
                                    { vm.offlineDownloads = true }
                                } else null,
                            )
                        }
                        Phase.Ready -> MainScreen(vm)
                    }
                }
            }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshLocal()
    }

    override fun onStart() {
        super.onStart()
        // Sync on open, on returning from the player, and every couple of minutes while on screen.
        syncLoop?.cancel()
        syncLoop = lifecycleScope.launch {
            while (true) {
                vm.syncNow()
                delay(120_000)
            }
        }
        vm.resumeDownloads()
        // Keeps download progress current; quick while something is downloading, slow otherwise.
        downloadLoop?.cancel()
        downloadLoop = lifecycleScope.launch {
            while (true) {
                vm.refreshDownloads()
                delay(if (vm.hasActiveDownloads) 1_500 else 15_000)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        syncLoop?.cancel()
        syncLoop = null
        downloadLoop?.cancel()
        downloadLoop = null
    }

    private var syncLoop: Job? = null
    private var downloadLoop: Job? = null
}

@Composable
private fun MainScreen(vm: AppViewModel) {
    val memory = remember { FocusMemory() }
    val detailsOpen = vm.detailsFor != null
    val isTv = LocalIsTv.current

    BackHandler(enabled = detailsOpen) { vm.closeDetails() }
    BackHandler(enabled = !detailsOpen && vm.tab != Tab.HOME) { vm.tab = Tab.HOME }

    LaunchedEffect(detailsOpen) {
        if (!detailsOpen && isTv) {
            delay(80)
            runCatching { memory.last?.requestFocus() }
        }
    }

    CompositionLocalProvider(LocalFocusMemory provides memory) {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalInteractive provides !detailsOpen) {
                key(vm.tab) {
                    when (vm.tab) {
                        Tab.HOME -> {
                            val rows = remember(vm.continueList, vm.favorites, vm.movieRows, vm.seriesRows) { vm.homeRows() }
                            BrowseScreen(vm, rows)
                        }
                        Tab.MOVIES -> BrowseScreen(vm, vm.movieRows)
                        Tab.SERIES -> BrowseScreen(vm, vm.seriesRows)
                        Tab.LIVE -> LiveScreen(vm)
                        Tab.SEARCH -> SearchScreen(vm)
                        Tab.MYLIST -> MyListScreen(vm)
                        Tab.DOWNLOADS -> DownloadsScreen(vm)
                        Tab.SETTINGS -> SettingsScreen(vm)
                    }
                }
                if (isTv) TopBar(vm.tab) { vm.tab = it } else PhoneTopBar(vm.tab) { vm.tab = it }
            }
            vm.detailsFor?.let { DetailsScreen(vm, it) }
        }
    }
}

@Composable
private fun TopBar(current: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Palette.Bg.copy(alpha = 0.92f), Color.Transparent)))
            .padding(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            "REELHOUSE",
            color = Palette.Accent,
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 3.sp,
        )
        Spacer(Modifier.width(22.dp))
        Tab.entries.forEach { t ->
            val selected = t == current
            FocusBox(
                onClick = { onSelect(t) },
                shape = RoundedCornerShape(50),
                focusedScale = 1.06f,
                outline = false,
            ) { focused ->
                Text(
                    t.label,
                    Modifier
                        .background(if (focused) Color.White else Color.Transparent)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    color = when {
                        focused -> Color.Black
                        selected -> Color.White
                        else -> Palette.Muted
                    },
                    fontSize = 15.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun PhoneTopBar(current: Tab, onSelect: (Tab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Palette.Bg.copy(alpha = 0.95f), Palette.Bg.copy(alpha = 0.6f), Color.Transparent)))
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("R", color = Palette.Accent, fontSize = 26.sp, fontWeight = FontWeight.Black)
        Spacer(Modifier.width(10.dp))
        Tab.entries.forEach { t ->
            val selected = t == current
            FocusBox(onClick = { onSelect(t) }, shape = RoundedCornerShape(50), focusedScale = 1f, outline = false) {
                Text(
                    t.label,
                    Modifier
                        .background(if (selected) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    color = if (selected) Color.White else Palette.Text.copy(alpha = 0.75f),
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun LoginScreen(vm: AppViewModel) {
    var server by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var pass by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val first = remember { FocusRequester() }
    val submit = { vm.login(server, user, pass) }
    val isTv = LocalIsTv.current

    LaunchedEffect(Unit) {
        if (!isTv) return@LaunchedEffect
        delay(200)
        runCatching { first.requestFocus() }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("REELHOUSE", color = Palette.Accent, fontSize = 36.sp, fontWeight = FontWeight.Black, letterSpacing = 4.sp)
            Spacer(Modifier.height(6.dp))
            Text("Sign in with your Xtream Codes details", color = Palette.Muted, fontSize = 16.sp)
            Spacer(Modifier.height(22.dp))
            LoginField("Server URL (e.g. http://provider.com:8080)", server, { server = it }, KeyboardType.Uri,
                Modifier.focusRequester(first)) { focus.moveFocus(FocusDirection.Down) }
            Spacer(Modifier.height(10.dp))
            LoginField("Username", user, { user = it }, KeyboardType.Text) { focus.moveFocus(FocusDirection.Down) }
            Spacer(Modifier.height(10.dp))
            LoginField("Password", pass, { pass = it }, KeyboardType.Password, password = true, imeAction = ImeAction.Done) {
                submit()
            }
            Spacer(Modifier.height(18.dp))
            vm.loginError?.let {
                Text(it, color = Palette.Accent, fontSize = 15.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
            }
            ActionButton(if (vm.loggingIn) "Signing in…" else "Sign in", onClick = { submit() }, primary = true)
            Spacer(Modifier.height(18.dp))
            Text(
                "Tip: you can paste a whole M3U link (…/get.php?username=…&password=…) into Server URL and leave the other two blank.",
                color = Palette.Muted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LoginField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    imeAction: ImeAction = ImeAction.Next,
    onIme: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type, imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onIme() }),
        colors = fieldColors(),
    )
}

@Composable
private fun LoadingScreen() {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("REELHOUSE", color = Palette.Accent, fontSize = 40.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp)
        Spacer(Modifier.height(24.dp))
        CircularProgressIndicator(color = Palette.Accent)
        Spacer(Modifier.height(16.dp))
        Text("Loading your library…", color = Palette.Muted, fontSize = 16.sp)
    }
}

@Composable
private fun ErrorScreen(message: String, onRetry: () -> Unit, onSignOut: () -> Unit, onDownloads: (() -> Unit)?) {
    val first = remember { FocusRequester() }
    val isTv = LocalIsTv.current
    LaunchedEffect(Unit) {
        if (!isTv) return@LaunchedEffect
        delay(200)
        runCatching { first.requestFocus() }
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Couldn't load your library", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(message, color = Palette.Muted, fontSize = 16.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        val buttons: @Composable () -> Unit = {
            ActionButton("Try again", onClick = onRetry, primary = true, requester = first)
            if (onDownloads != null) ActionButton("⬇  Watch downloads", onClick = onDownloads)
            ActionButton("Sign out", onClick = onSignOut)
        }
        if (isTv) {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { buttons() }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) { buttons() }
        }
    }
}
