package dev.tempus.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.tempus.core.Progress
import dev.tempus.core.SessionTracker
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clipToBounds
import dev.tempus.app.ui.Dot
import dev.tempus.app.ui.Hairline
import dev.tempus.app.ui.Mono
import dev.tempus.app.ui.Proof
import dev.tempus.app.ui.StatusDot
import dev.tempus.app.ui.StepCard
import dev.tempus.app.ui.TempusTheme
import dev.tempus.app.ui.TempusType
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import dev.tempus.core.Pairing
import android.net.Uri
import android.os.PowerManager
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

/**
 * Shows and Setup. Tracking itself runs in [SessionListener]; the app only lists
 * what's there, opens episodes in VLC and configures the tracker.
 */
/** True inside the introduction: setup cards drop their "1." style numbers there. */
private val LocalPlainTitles = compositionLocalOf { false }

class MainActivity : ComponentActivity() {
    companion object {
        /** Seen by the sync service: battery-saver mode keeps syncing while the app is open. */
        @Volatile var visible = false
    }

    // Bumped on every resume so access checks and folder listings refresh after visiting Settings.
    private val resumeTick = mutableIntStateOf(0)
    // Held here so changing Look in Options restyles the whole app straight away.
    private val look = mutableStateOf(AppPrefs.Look.CINEMATIC)
    private val wallpaper = mutableStateOf(false)
    private val themeMode = mutableStateOf(AppPrefs.ThemeMode.SYSTEM)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashCapture()
        val lastCrash = crashFile.takeIf { it.exists() }?.readText()
        // Only on a real start: a rotation or theme change would otherwise lose it before it was copied.
        if (savedInstanceState == null) crashFile.delete()
        val prefs = AppPrefs(this)
        look.value = prefs.look(this)
        wallpaper.value = prefs.wallpaperColours
        themeMode.value = prefs.themeMode
        setContent {
            val dark = when (themeMode.value) {
                AppPrefs.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppPrefs.ThemeMode.LIGHT -> false
                AppPrefs.ThemeMode.DARK -> true
            }
            // Status and navigation bar icons follow the app's choice, not only the system's.
            LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                    if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t),
                )
            }
            TempusTheme(look.value, wallpaper.value, themeMode.value) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) { App(lastCrash) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        resumeTick.intValue++
        EngineService.ensureRunning(this)
        Updates.checkIfDue(this)
    }

    override fun onPause() {
        visible = false
        super.onPause()
    }

    @Composable
    private fun App(lastCrash: String?) {
        val tick = resumeTick.intValue
        val prefs = remember { AppPrefs(this) }
        val status by TrackerHub.status.collectAsState()
        var screen by rememberSaveable { mutableStateOf(if (lastCrash != null) Screen.HELP else Screen.SHOWS) }

        // Existing installs that are already set up skip the introduction.
        var onboarding by rememberSaveable {
            if (!prefs.onboardingDone && VlcSession.hasAccess(this) && ProgressFolders.isReady(prefs) && prefs.deviceIdConfirmed) {
                prefs.onboardingDone = true
            }
            mutableStateOf(!prefs.onboardingDone)
        }
        if (onboarding) {
            Onboarding(prefs, tick, onFinish = {
                prefs.onboardingDone = true
                onboarding = false
                screen = Screen.SHOWS
            })
            return
        }

        val drawer = rememberDrawerState(DrawerValue.Closed)
        val scope = rememberCoroutineScope()
        BackHandler(enabled = drawer.isOpen || screen != Screen.SHOWS) {
            if (drawer.isOpen) scope.launch { drawer.close() } else screen = Screen.SHOWS
        }

        // 600 dp and up (tablets, foldables, landscape): a rail that's always there instead of the menu.
        val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
        val body: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.heightIn(min = 88.dp).padding(start = if (wide) 20.dp else 4.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.Top) {
                    if (!wide) IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Rounded.Menu, "Menu") }
                    Column(Modifier.padding(start = 4.dp, top = 4.dp)) {
                        Text(if (screen == Screen.SHOWS) "Signum" else screen.title, style = MaterialTheme.typography.titleLarge)
                        if (screen == Screen.SHOWS || screen == Screen.FAVOURITES) StatusLine(if (status == "Waiting for VLC") idleLine(tick) else status)
                    }
                }
                Hairline()
                Crossfade(screen, Modifier.clipToBounds(), animationSpec = tween(if (look.value == AppPrefs.Look.CALM) 150 else 200), label = "screen") { s ->
                    when (s) {
                        Screen.SHOWS, Screen.FAVOURITES -> Column {
                            ProblemBanner(prefs, tick) { screen = Screen.SETTINGS }
                            ShowsScreen(this@MainActivity, tick, onOpenSetup = { screen = Screen.SETTINGS }, favouritesOnly = s == Screen.FAVOURITES)
                        }
                        Screen.SETTINGS -> SettingsScreen(prefs, tick)
                        Screen.HELP -> HelpScreen(lastCrash, onShowIntro = { onboarding = true })
                    }
                }
            }
        }

        if (wide) {
            Row(Modifier.fillMaxSize()) {
                androidx.compose.material3.NavigationRail(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.width(88.dp),
                ) {
                    Spacer(Modifier.height(16.dp))
                    for (s in Screen.entries) {
                        androidx.compose.material3.NavigationRailItem(
                            selected = screen == s,
                            onClick = { screen = s },
                            icon = { Icon(s.icon, s.title) },
                            label = { Text(s.short, style = MaterialTheme.typography.labelMedium) },
                            colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
                body()
            }
            return
        }

        ModalNavigationDrawer(
            drawerState = drawer,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    drawerShape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp),
                ) {
                    Text("Signum", Modifier.padding(start = 28.dp, top = 24.dp, bottom = 16.dp), style = MaterialTheme.typography.titleLarge)
                    for (s in Screen.entries) {
                        NavigationDrawerItem(
                            label = { Text(s.title, style = MaterialTheme.typography.labelLarge) },
                            icon = { Icon(s.icon, null) },
                            selected = screen == s,
                            onClick = {
                                screen = s
                                scope.launch { drawer.close() }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp),
                            colors = NavigationDrawerItemDefaults.colors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                unselectedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                        )
                    }
                }
            },
        ) { body() }
    }

    /** [short] fits under a rail icon. */
    private enum class Screen(val title: String, val short: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
        SHOWS("Shows", "Shows", Icons.Rounded.Home),
        FAVOURITES("Favourites", "Favourites", Icons.Rounded.Favorite),
        SETTINGS("Settings", "Settings", Icons.Rounded.Settings),
        HELP("Help & About", "Help", Icons.Rounded.Info),
    }

    /** Above the shows, only when something stops Signum from working. */
    @Composable
    private fun ProblemBanner(prefs: AppPrefs, tick: Int, onFix: () -> Unit) {
        val access = remember(tick) { VlcSession.hasAccess(this) }
        val problem = when {
            !access -> "Signum can't see VLC right now, so your position isn't being saved."
            prefs.syncMode == AppPrefs.SyncMode.FOLDER && prefs.syncTree == null -> "Pick your Syncthing folder so Signum can share your progress."
            else -> null
        } ?: return
        StepCard("Needs your attention", Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), container = MaterialTheme.colorScheme.primaryContainer) {
            Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Button(shape = MaterialTheme.shapes.small, onClick = onFix) { Text("Fix this") }
        }
    }

    /** Settings in groups. One-time setup lives in the introduction; the bits only needed for troubleshooting sit under Advanced. */
    @Composable
    private fun SettingsScreen(prefs: AppPrefs, tick: Int) {
        val access = remember(tick) { VlcSession.hasAccess(this) }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CompositionLocalProvider(LocalPlainTitles provides true) {
                if (!access) AccessSection(tick)

                Group("Playback")
                OptionsSection(prefs, tick, OptionsPart.PLAYBACK)

                Group("Library")
                VideoFoldersSection(prefs)
                OptionsSection(prefs, tick, OptionsPart.LIBRARY)

                Group("Devices & sync")
                var syncMode by remember { mutableStateOf(prefs.syncMode) }
                SyncSection(prefs, tick, onModeChanged = { syncMode = prefs.syncMode }, ownFolderLink = false)
                if (syncMode == AppPrefs.SyncMode.FOLDER) FolderSection(prefs, tick)
                DeviceSection(prefs)

                Group("Look")
                OptionsSection(prefs, tick, OptionsPart.LOOK)

                var advanced by rememberSaveable { mutableStateOf(false) }
                Row(
                    Modifier.fillMaxWidth().clickable { advanced = !advanced }.padding(top = 20.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Advanced", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    Icon(if (advanced) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight, if (advanced) "Fold" else "Unfold")
                }
                if (advanced) {
                    Hint("You'll only need these if something isn't working, or if you run Syncthing yourself.")
                    if (access) AccessSection(tick)
                    if (syncMode == AppPrefs.SyncMode.BUILTIN) {
                        StepCard("Use my own Syncthing instead") {
                            Hint("If you already run Syncthing, Signum can keep its files in a folder you share yourself. Its own sync then switches off.")
                            var asking by remember { mutableStateOf(false) }
                            OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { asking = true }) { Text("Use a Syncthing folder") }
                            if (asking) AlertDialog(
                                onDismissRequest = { asking = false },
                                title = { Text("Use your own Syncthing folder?") },
                                text = {
                                    Text(
                                        "Built-in sync stops on this ${deviceWord()}. You then pick a folder that your Syncthing app shares, " +
                                            "and Signum keeps your progress there instead."
                                    )
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        asking = false
                                        prefs.syncMode = AppPrefs.SyncMode.FOLDER
                                        EngineService.stop(this@MainActivity)
                                        syncMode = AppPrefs.SyncMode.FOLDER
                                    }) { Text("Use my own folder") }
                                },
                                dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
                            )
                        }
                    }
                    LogSection()
                }
            }
        }
    }

    @Composable
    private fun Group(title: String) =
        Text(title, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

    @Composable
    private fun HelpScreen(lastCrash: String?, onShowIntro: () -> Unit) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp).widthIn(max = 720.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            var crash by remember { mutableStateOf(lastCrash) }
            crash?.let {
                StepCard("Signum closed unexpectedly last time", container = MaterialTheme.colorScheme.errorContainer) {
                    Text("Sorry about that. Reporting it helps get it fixed.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                    Text(it, style = TempusType.log, color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 8)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                            val cm = getSystemService(android.content.ClipboardManager::class.java)
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Signum crash", it))
                        }) { Text("Copy details") }
                        TextButton(onClick = { crash = null }) { Text("Dismiss") }
                    }
                }
            }
            StepCard("Something not working?") {
                Text(
                    "This puts together a report: your settings, this ${deviceWord()}'s model, your paired devices, what Signum " +
                        "and its sync did lately, and the names of videos it couldn't place. No videos themselves. You see it " +
                        "before it goes anywhere, and you choose where.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(shape = MaterialTheme.shapes.small, onClick = { sendLog() }) { Text("Report a problem") }
            }
            StepCard("Updates") {
                var check by remember { mutableStateOf(AppPrefs(this@MainActivity).checkUpdates) }
                val avail by Updates.available.collectAsState()
                Text(
                    avail?.let { "Version ${it.version} is out. You have ${Updates.installed(this@MainActivity)}." }
                        ?: if (check) "You have the newest version (${Updates.installed(this@MainActivity)})."
                        else "You have version ${Updates.installed(this@MainActivity)}. Update checks are off.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                val updateProgress by Updates.progress.collectAsState()
                avail?.let { r ->
                    Button(shape = MaterialTheme.shapes.small, onClick = { updateNow(r) }) {
                        Text(if (r.canInstall) "Update to ${r.version}" else "Get version ${r.version}")
                    }
                }
                updateProgress?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                SwitchRow("Check for new versions", check) {
                    check = it
                    AppPrefs(this@MainActivity).checkUpdates = it
                    if (it) Updates.checkIfDue(this@MainActivity, force = true)
                }
                Text(
                    "Once a day, Signum checks GitHub for a newer version. Nothing about you or your videos is sent.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StepCard("New here, or setting up again?") {
                Text("Go through the introduction again. Everything you've set up stays as it is.", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = onShowIntro) { Text("Run the introduction") }
            }
            AboutSection()
        }
    }

    /**
     * Nothing playing: "Waiting for VLC" is true but says little. Show the newest thing watched
     * on any device instead, which is also a quick check that sync is delivering.
     */
    @Composable
    private fun idleLine(tick: Int): String {
        val progress by TrackerHub.progressVersion.collectAsState()
        val line by androidx.compose.runtime.produceState("Ready", tick, progress) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val merged = ProgressFolders.current(this@MainActivity)?.loadMerged().orEmpty()
                    // Openings, trailers and other extras aren't what anyone means by "last watched".
                    val extras = LibraryStore.current(this@MainActivity).shows(merged, AppPrefs(this@MainActivity).placements)
                        .flatMap { it.extras }.map { it.key }.toSet()
                    val r = merged.values.filter { it.key !in extras }.maxByOrNull { it.ts }
                    if (r == null) "Nothing watched yet. Play something in VLC and Signum picks it up."
                    else {
                        val l = dev.tempus.core.EpisodeLabel.from(r.key, r.name)
                        val what = if (l.season >= 0) "${l.group} ${l.item}" else l.item
                        "Ready · last watched $what on ${r.device}, ${whenText(r.ts)}"
                    }
                }.getOrDefault("Ready")
            }
        }
        return line
    }

    /** One line under the name: a dot for the state, live times in mono so they don't jitter. */
    @Composable
    private fun StatusLine(status: String) {
        val kind = when {
            status.startsWith("Watching") -> Dot.WATCHING
            status.startsWith("Can't see VLC") || status.contains("couldn't", ignoreCase = true) -> Dot.PROBLEM
            status.startsWith("Pick") || status.startsWith("Getting ready") -> Dot.NOT_SET_UP
            else -> Dot.WAITING
        }
        val time = Regex(""" at ([0-9:]+)$""").find(status)
        val text = buildAnnotatedString {
            if (time == null) append(status)
            else {
                append(status.substring(0, time.range.first) + " at ")
                withStyle(SpanStyle(fontFamily = Mono)) { append(time.groupValues[1]) }
            }
        }
        Row(Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
            StatusDot(kind)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    /**
     * Built-in sync: this device's pairing (scan a code, or show one and confirm the
     * matching six digits), the paired devices, and when the engine runs. In folder mode,
     * the way across to built-in sync.
     */
    @Composable
    private fun SyncSection(prefs: AppPrefs, tick: Int, onModeChanged: () -> Unit = {}, ownFolderLink: Boolean = true) {
        var mode by remember(tick) { mutableStateOf(prefs.syncMode) }
        if (mode == AppPrefs.SyncMode.FOLDER) {
            Section("Built-in sync") {
                Text(
                    "Signum can sync by itself now, without the Syncthing app or a shared folder. This ${deviceWord()}'s progress " +
                        "comes along when you switch. Switch your other devices too, then pair them once.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                // Asked first, like on the PC: the sync setup changes for this phone.
                var asking by remember { mutableStateOf(false) }
                Button(shape = MaterialTheme.shapes.small, onClick = { asking = true }) { Text("Switch to built-in sync") }
                if (asking) AlertDialog(
                    onDismissRequest = { asking = false },
                    title = { Text("Switch to built-in sync?") },
                    text = {
                        Text(
                            "Signum can sync on its own, without the Syncthing app. This ${deviceWord()}'s saved positions move with it. " +
                                "Your other devices switch the same way, then you pair each one once."
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            asking = false
                            val n = ProgressFolders.switchToBuiltIn(this@MainActivity)
                            Toast.makeText(this@MainActivity, "Done. Moved $n saved positions to built-in sync.", Toast.LENGTH_LONG).show()
                            mode = AppPrefs.SyncMode.BUILTIN
                            onModeChanged()
                        }) { Text("Switch") }
                    },
                    dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
                )
            }
            return
        }

        val state by EngineService.state.collectAsState()
        val running = state == "Running" && EngineService.engine != null
        val scope = rememberCoroutineScope()
        var showing by rememberSaveable { mutableStateOf(false) }
        var message by remember { mutableStateOf<String?>(null) }
        var scanned by remember { mutableStateOf<Pair<String, String>?>(null) } // (device id, code) we're waiting on
        var scannedName by remember { mutableStateOf("") }
        var scannedAt by remember { mutableStateOf(0L) }
        // Said yes to here, not connected yet: (device id, name, since).
        var joining by remember { mutableStateOf<Triple<String, String, Long>?>(null) }
        var removing by remember { mutableStateOf<EngineController.Device?>(null) }
        var beat by remember { mutableStateOf(0) } // moves the "still waiting" texts along
        var devices by remember { mutableStateOf<List<EngineController.Device>>(emptyList()) }
        var asking by remember { mutableStateOf<Pair<String, String>?>(null) } // pending (id, name)
        var qr by remember { mutableStateOf<ImageBitmap?>(null) }
        // New for every code shown: the six digits change each time and can't be worked out in advance.
        var session by remember { mutableStateOf(Pairing.newSession()) }
        // A connection only counts once it has held for two polls (about 3 s): until the other
        // side accepts, Syncthing connects and is turned away again, which looked like "connected".
        var steady by remember { mutableStateOf(mapOf<String, Int>()) }

        val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
            val text = result.contents ?: return@rememberLauncherForActivityResult
            val invite = Pairing.decode(text)
            val e = EngineService.engine
            when {
                invite == null -> message = "That isn't a Signum pairing code."
                e == null || !e.running -> message = "Sync is still starting. Try again in a moment."
                invite.deviceId == e.deviceId -> message = "That's this ${deviceWord()}'s own code."
                else -> scope.launch {
                    val ok = withContext(Dispatchers.IO) { runCatching { e.pairWith(invite) } }
                    if (ok.isSuccess) {
                        val code = Pairing.confirmationCode(e.deviceId, invite.deviceId, invite.session)
                        scanned = invite.deviceId to code
                        scannedName = invite.name
                        scannedAt = System.currentTimeMillis()
                        message = "Check that ${invite.name} shows the same code, then confirm on that device."
                        TrackerHub.log(this@MainActivity, "asked ${invite.name} to pair, code $code")
                        withContext(Dispatchers.IO) { clearRemoval(invite.deviceId) }
                    } else {
                        TrackerHub.log(this@MainActivity, "pairing with ${invite.name} failed: ${ok.exceptionOrNull()?.message}")
                        message = "Couldn't reach ${invite.name}. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection. Then try again."
                    }
                }
            }
        }

        LaunchedEffect(Unit) { EngineService.ensureRunning(this@MainActivity) }

        // Light polling while visible: devices, connections, and anyone asking to pair. Not while Signum
        // sits in the background (say, behind VLC): nobody is looking, and it costs battery.
        LaunchedEffect(state, showing) {
            while (true) {
                val e = EngineService.engine
                val onScreen = this@MainActivity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                if (e != null && e.running && onScreen) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            devices = e.devices()
                            steady = devices.associate { d -> d.id to if (d.connected) (steady[d.id] ?: 0) + 1 else 0 }
                        }
                        if (showing) {
                            if (qr == null) runCatching {
                                val text = Pairing.encode(e.invite(prefs.deviceId, session))
                                qr = BarcodeEncoder().encodeBitmap(text, BarcodeFormat.QR_CODE, 640, 640).asImageBitmap()
                            }
                            runCatching { asking = e.pending().firstOrNull() }
                        }
                    }
                    // Paired only once the other device said yes: until then Syncthing may still hold a
                    // connection for a while. Its name file only reaches us after it accepted and shared.
                    scanned?.let { (id, _) ->
                        val accepted = java.io.File(ProgressFolders.engineDir(this@MainActivity), "name-$id.txt").exists()
                        val paired = devices.firstOrNull { it.id == id && accepted }
                        if (paired != null) {
                            scanned = null
                            message = "Paired with ${paired.name} ✓ Your progress syncs from now on."
                        } else if (System.currentTimeMillis() - scannedAt > 120_000) {
                            // No yes after two minutes: a "No", or it never got through. Undo our half.
                            scanned = null
                            withContext(Dispatchers.IO) { runCatching { e.remove(id) } }
                            TrackerHub.log(this@MainActivity, "$scannedName didn't confirm; gave up")
                            message = "$scannedName didn't confirm. If the codes didn't match, nothing was shared. Scan its code again to try once more."
                        }
                    }
                    joining?.let { (id, name, _) ->
                        if ((steady[id] ?: 0) >= 2) {
                            joining = null
                            message = "Paired with $name ✓ Your progress syncs from now on."
                        }
                    }
                    beat++
                }
                kotlinx.coroutines.delay(1500)
            }
        }

        Section("2. Sync with your devices", devices.isNotEmpty()) {
            Text(
                "Your devices keep each other up to date directly, with no cloud or account involved. Pair a new device " +
                    "once, with any device that's already set up, and it finds the others by itself. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection. " +
                    "They don't have to share a network.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                when {
                    running -> "Sync is on"
                    state.startsWith("Couldn't") -> "Sync couldn't start. Signum keeps trying; Report a problem in Help says why."
                    else -> "Sync: $state"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (devices.isEmpty()) {
                Text("No devices paired yet.", style = MaterialTheme.typography.bodyMedium)
            } else {
                devices.forEach {
                    val on = (steady[it.id] ?: 0) >= 2
                    val waiting = scanned?.first == it.id
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(when { waiting -> Dot.WAITING; on -> Dot.CONNECTED; else -> Dot.OFFLINE })
                        Spacer(Modifier.width(10.dp))
                        Text(it.name.ifEmpty { it.id.take(7) }, style = TempusType.timecode)
                        Text(
                            "  ·  " + when {
                                waiting -> "waiting for it to confirm"
                                on -> "connected"
                                it.lastSeen != null -> "last seen " + ago(it.lastSeen)
                                else -> "not connected yet"
                            },
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!waiting) TextButton(onClick = { removing = it }) { Text("Remove…") }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(shape = MaterialTheme.shapes.small, enabled = running, onClick = {
                    showing = false
                    scan.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan the code shown by Signum on your other device")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                    )
                }) { Text("Scan a code") }
                OutlinedButton(shape = MaterialTheme.shapes.small, enabled = running, onClick = {
                    showing = !showing
                    message = null
                    if (showing) { session = Pairing.newSession(); qr = null }
                }) {
                    Text(if (showing) "Hide my code" else "Show my code")
                }
            }

            scanned?.let { (_, code) ->
                Text("Code: $code", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Working(
                    if (beat >= 0 && System.currentTimeMillis() - scannedAt > 60_000) "Still waiting for $scannedName to confirm. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection."
                    else "Waiting for $scannedName to confirm…"
                )
            }
            joining?.let { (_, name, since) ->
                Working(
                    if (beat >= 0 && System.currentTimeMillis() - since > 60_000) "Still connecting to $name. Both devices need to be on: on the same Wi-Fi, or each with its own internet connection. Signum keeps trying."
                    else "Connecting to $name…"
                )
            }

            if (showing) {
                val ask = asking
                val e = EngineService.engine
                if (ask == null || e == null) {
                    // About phone size on any screen: a tablet-wide code is too big for a camera to take in.
                    qr?.let {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Image(
                                it, contentDescription = "Pairing code",
                                modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(1f),
                            )
                        }
                    }
                    Text(
                        "Scan this with Signum on your other phone or tablet: menu > Settings > Devices & sync > Scan a code. Pairing with a PC? Scan the code on its screen instead.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text("Pair with \"${ask.second}\"? Check that it shows the same code:", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        Pairing.confirmationCode(e.deviceId, ask.first, session),
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(shape = MaterialTheme.shapes.small, onClick = {
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { e.accept(ask.first, ask.second) } }
                                if (!r.isSuccess) TrackerHub.log(this@MainActivity, "accepting ${ask.second} failed: ${r.exceptionOrNull()?.message}")
                                message = if (r.isSuccess) null else "That didn't go through. Give it a moment and try again."
                                if (r.isSuccess) {
                                    TrackerHub.log(this@MainActivity, "paired with ${ask.second}")
                                    joining = Triple(ask.first, ask.second, System.currentTimeMillis())
                                    withContext(Dispatchers.IO) { clearRemoval(ask.first) }
                                }
                                asking = null
                                showing = false
                            }
                        }) { Text("Yes, they match") }
                        OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { runCatching { e.reject(ask.first) } }
                                message = "Not paired. Nothing was shared with that device."
                                asking = null
                            }
                        }) { Text("No, they don't") }
                    }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            removing?.let { d ->
                val name = d.name.ifEmpty { d.id.take(7) }
                AlertDialog(
                    onDismissRequest = { removing = null },
                    title = { Text("Remove $name?") },
                    text = { Text("$name stops syncing with all your devices. Its watch history stays. To use it with Signum again, pair it once more.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                removing = null
                                val e = EngineService.engine ?: return@TextButton
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        runCatching {
                                            e.remove(d.id)
                                            ProgressFolders.current(this@MainActivity)
                                                ?.append(dev.tempus.core.KeyMap.gone(d.id, true, prefs.deviceId, java.time.Instant.now()))
                                        }
                                    }
                                    TrackerHub.log(this@MainActivity, if (r.isSuccess) "removed $name" else "removing $name failed: ${r.exceptionOrNull()?.message}")
                                    message = if (r.isSuccess) "Removed $name." else "That didn't go through. Give it a moment and try again."
                                }
                            },
                            colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) { Text("Remove $name") }
                    },
                    dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
                )
            }

            var run by remember { mutableStateOf(prefs.engineRun) }
            Text("Keep sync on", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = run == AppPrefs.EngineRun.ALWAYS, onClick = {
                    run = AppPrefs.EngineRun.ALWAYS
                    prefs.engineRun = run
                    EngineService.ensureRunning(this@MainActivity)
                }, label = { Text("All the time") })
                FilterChip(selected = run == AppPrefs.EngineRun.WHILE_WATCHING, onClick = {
                    run = AppPrefs.EngineRun.WHILE_WATCHING
                    prefs.engineRun = run
                }, label = { Text("Only while watching") })
            }
            Text(
                if (run == AppPrefs.EngineRun.ALWAYS) "Best if you also watch on another phone or tablet while your PC is off."
                else "Saves battery. Sync runs while VLC plays or Signum is open, and a few minutes after.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // On by default, so nobody can say Signum runs in the background without telling them.
            val allowed = remember(tick) { ResumeNotice.canPost(this@MainActivity) }
            val noticeHidden = remember(tick) { EngineService.noticeHidden(this@MainActivity) }
            Text("\"Sync is on\" notification", style = MaterialTheme.typography.bodyMedium)
            Text(
                when {
                    !allowed -> "Signum isn't allowed to show notifications yet, so this one stays hidden too."
                    noticeHidden -> "Hidden. Sync still runs, Android just doesn't show it."
                    else -> "Shown while sync runs. Hiding it doesn't stop sync."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!allowed) AllowNotificationsButton()
            else OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { EngineService.openNoticeSettings(this@MainActivity) }) {
                Text(if (noticeHidden) "Show it again" else "Hide it")
            }

            val unrestricted = remember(tick) {
                getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
            }
            if (!unrestricted) {
                Text(
                    "Some phones stop apps in the background to save battery, and sync stops with them. Let Signum keep running:",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    runCatching {
                        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                    }
                }) { Text("Allow background running") }
            }

            // Sync stops the moment this is chosen, so it asks first.
            var askingOwn by remember { mutableStateOf(false) }
            if (ownFolderLink) TextButton(onClick = { askingOwn = true }) { Text("Use my own Syncthing folder instead") }
            if (askingOwn) AlertDialog(
                onDismissRequest = { askingOwn = false },
                title = { Text("Use your own Syncthing folder?") },
                text = {
                    Text(
                        "Built-in sync stops on this ${deviceWord()}. You then pick a folder that your Syncthing app shares, " +
                            "and Signum keeps your progress there instead."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        askingOwn = false
                        prefs.syncMode = AppPrefs.SyncMode.FOLDER
                        EngineService.stop(this@MainActivity)
                        mode = AppPrefs.SyncMode.FOLDER
                        onModeChanged()
                    }) { Text("Use my own folder") }
                },
                dismissButton = { TextButton(onClick = { askingOwn = false }) { Text("Cancel") } },
            )
        }
    }

    @Composable
    private fun AboutSection() {
        val version = remember { runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?" }
        StepCard("About Signum") {
            Text("Version $version", style = TempusType.log, color = MaterialTheme.colorScheme.onSurfaceVariant)
            GenuineNotice()
            var licences by remember { mutableStateOf(false) }
            TextButton(onClick = { licences = !licences }) { Text(if (licences) "Hide licences" else "Licences") }
            if (licences) {
                Hint(
                    "Sync engine: Syncthing, Mozilla Public License 2.0, syncthing.net, with Go and the libraries it's built with " +
                        "(Syncthing components, below). QR codes: ZXing, Apache License 2.0. " +
                        "Show artwork (when turned on): TVmaze (tvmaze.com, CC BY-SA), AniList (anilist.co) and Kitsu (kitsu.app). " +
                        "Fonts: Instrument Serif, Atkinson Hyperlegible Next and IBM Plex Mono, SIL Open Font License 1.1."
                )
                for (f in assets.list("licences").orEmpty().sorted()) {
                    var show by remember { mutableStateOf(false) }
                    TextButton(onClick = { show = !show }) { Text(f.removeSuffix(".txt").replace(Regex("^[0-9]+ "), "")) }
                    if (show) Text(assets.open("licences/$f").bufferedReader().readText(), style = TempusType.log)
                }
            }
        }
    }

    /** The genuine-copy notice, same words as the PC app and the installer. */
    @Composable
    private fun GenuineNotice() {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Official.NOTICE_TITLE, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(Official.NOTICE_SUBTITLE, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Official.NOTICE_BODY, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { Official.open(this@MainActivity, Official.PROJECT_PAGE) }) {
                Text(Official.PROJECT_PAGE.removePrefix("https://"))
            }
        }
    }

    /**
     * First run, one step per screen. Each step says why it's needed, and Next only
     * lights up once the step is really done (checked live, so returning from
     * Android's settings or another app updates it).
     */
    @Composable
    private fun Onboarding(prefs: AppPrefs, tick: Int, onFinish: () -> Unit) {
        val steps = 8
        var step by rememberSaveable { mutableIntStateOf(0) }

        // Re-checked twice a second: pickers and other apps don't recompose this screen by themselves.
        var poll by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(500); poll++ } }
        val hasVlc = remember(tick, poll) { Official.hasVlc(this) }
        val hasAccess = remember(tick, poll) { VlcSession.hasAccess(this) }
        val hasSyncthing = remember(tick, poll) { Official.hasSyncthing(this) }
        val hasFolder = remember(tick, poll) { ProgressFolders.isReady(prefs) }
        var syncMode by remember { mutableStateOf(prefs.syncMode) }
        val named = remember(tick, poll) { prefs.deviceIdConfirmed }

        // The genuine-copy notice gets five seconds before it can be passed, the first time through.
        var noticeWait by remember { mutableIntStateOf(if (prefs.onboardingDone) 0 else 5) }
        LaunchedEffect(step) {
            if (step == 1) while (noticeWait > 0) { kotlinx.coroutines.delay(1000); noticeWait-- }
        }
        val ready = when (step) {
            1 -> noticeWait == 0
            3 -> hasAccess
            4 -> hasFolder
            5 -> named
            else -> true
        }

        CompositionLocalProvider(LocalPlainTitles provides true) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            if (step > 0) Text("Step $step of ${steps - 1}", style = TempusType.timecode, color = MaterialTheme.colorScheme.primary)
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (step) {
                    0 -> {
                        Text("Signum", style = MaterialTheme.typography.displaySmall.copy(fontSize = 56.sp, lineHeight = 60.sp))
                        Text("Pick up where you left off, on any of your devices.", style = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 0.sp), color = MaterialTheme.colorScheme.primary)
                        Bullet("Stop an episode on your phone and carry on from the same moment on your PC or tablet.")
                        Bullet("You keep watching in VLC. Signum keeps track.")
                        Bullet("No account, no cloud. Your devices talk to each other directly, so what you've watched follows you from one to the next.")
                    }
                    1 -> {
                        StepTitle("Before you start")
                        GenuineNotice()
                    }
                    2 -> {
                        StepTitle("VLC")
                        StepText("Signum works alongside VLC for Android, the free video player. You watch in VLC, and Signum keeps track.")
                        Check(hasVlc, "VLC is installed", "VLC isn't installed yet")
                        if (!hasVlc) Button(shape = MaterialTheme.shapes.small, onClick = { Official.openStore(this@MainActivity, Official.VLC_PACKAGE) }) { Text("Get VLC") }
                    }
                    3 -> AccessSection(tick)
                    4 -> if (syncMode == AppPrefs.SyncMode.BUILTIN) {
                        StepTitle("Sync with your other devices")
                        StepText(
                            "If Signum is already on your PC or another device, pair with it now. If not, skip this step " +
                                "and pair later from Settings."
                        )
                        SyncSection(prefs, tick, onModeChanged = { syncMode = prefs.syncMode })
                    } else {
                        StepTitle("Sync with your other devices")
                        StepText(
                            "Signum shares your progress through Syncthing, a free app that keeps one folder the same on " +
                                "all your devices, directly between them. Install it, share a folder with your other devices " +
                                "in Syncthing, then pick that same folder here."
                        )
                        Check(hasSyncthing, "Syncthing is installed", "Syncthing isn't installed yet")
                        if (!hasSyncthing) {
                            Button(shape = MaterialTheme.shapes.small, onClick = { Official.openStore(this@MainActivity, "com.github.catfriend1.syncthingandroid") }) {
                                Text("Get Syncthing-Fork")
                            }
                        }
                        FolderSection(prefs, tick)
                    }
                    5 -> DeviceSection(prefs)
                    6 -> {
                        StepTitle("Where are your shows?")
                        StepText(
                            "Pick the folders with your videos. Signum lists your shows from them, and folder names like " +
                                "\"Season 2\" help it match episodes with your other devices."
                        )
                        StepText(
                            "Without them, Signum still tracks most episodes you play in VLC, but the Shows screen stays " +
                                "empty and films aren't tracked."
                        )
                        VideoFoldersSection(prefs)
                    }
                    else -> {
                        StepTitle("You're all set")
                        StepText(
                            "Just watch in VLC like you always do. When you open an episode, Signum takes you to where you " +
                                "stopped on any of your devices, and once you're past 90% it counts as watched."
                        )
                        StepText(
                            if (syncMode == AppPrefs.SyncMode.BUILTIN) "Using Signum on another phone, tablet or PC too? Install it there and pair it once, with any device that's already set up."
                            else "Set up Signum the same way on your other phone, tablet or PC, with the same Syncthing folder."
                        )

                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (step > 0) TextButton(onClick = { step-- }) { Text("Back") }
                Spacer(Modifier.weight(1f))
                if (step == 6) TextButton(onClick = { step++ }) { Text("Skip for now") }
                Button(shape = MaterialTheme.shapes.small, enabled = ready, modifier = Modifier.heightIn(min = 52.dp), onClick = { if (step == steps - 1) onFinish() else step++ }) {
                    Text(
                        when (step) {
                            0 -> "Get started"
                            1 -> if (noticeWait > 0) "I understand ($noticeWait)" else "I understand"
                            steps - 1 -> "Show my shows"
                            else -> "Next"
                        }
                    )
                }
            }
        }
        }
    }

    /**
     * Asks Android for notifications. Once someone has said no twice Android stops asking, so then
     * it opens Signum's notification settings instead.
     */
    @Composable
    private fun AllowNotificationsButton(label: String = "Allow notifications") {
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
            if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }) { Text(label) }
    }

    @Composable
    private fun StepTitle(text: String) = Text(text, style = MaterialTheme.typography.headlineMedium)

    @Composable
    private fun StepText(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge)

    @Composable
    private fun Bullet(text: String) = Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 9.dp).size(width = 12.dp, height = 2.dp).background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }

    @Composable
    private fun Check(ok: Boolean, yes: String, no: String) {
        if (ok) Proof(yes)
        else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(14.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, androidx.compose.foundation.shape.CircleShape))
            Text(no, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun VideoFoldersSection(prefs: AppPrefs) {
        val scope = rememberCoroutineScope()
        var trees by remember { mutableStateOf(prefs.videoTrees) }
        var scanning by remember { mutableStateOf(false) }
        var count by remember { mutableIntStateOf(LibraryStore.current(this).entries.size) }

        fun scan() {
            scanning = true
            scope.launch {
                count = withContext(Dispatchers.IO) { LibraryStore.rescan(this@MainActivity).entries.size }
                scanning = false
            }
        }

        val add = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                trees = (trees + uri).distinct()
                prefs.videoTrees = trees
                scan()
            }
        }

        Section("4. Video folders", trees.isNotEmpty()) {
            Text(
                "The folders your shows are in. Folders inside them count too.",
                style = MaterialTheme.typography.bodyMedium,
            )
            for (t in trees) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        runCatching { SyncFolder(this@MainActivity, t).displayPath }.getOrDefault(t.toString()),
                        Modifier.weight(1f),
                        style = TempusType.log,
                    )
                    TextButton(onClick = {
                        runCatching { contentResolver.releasePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        trees = trees - t
                        prefs.videoTrees = trees
                        scan()
                    }) { Text("Remove") }
                }
            }
            Text(if (scanning) "Looking through your folders…" else "$count videos found", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { add.launch(null) }) { Text("Add a folder") }
                OutlinedButton(shape = MaterialTheme.shapes.small, enabled = !scanning && trees.isNotEmpty(), onClick = { scan() }) { Text("Look again") }
            }
        }
    }

    /** A line of pairing progress with a small spinner, so it's clear something is still happening. */
    @Composable
    private fun Working(text: String) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }

    /** Pairing with a device someone removed before: a newer line says it's back (spec `gone:`). */
    private fun clearRemoval(id: String) {
        val folder = ProgressFolders.current(this) ?: return
        runCatching {
            if (id in dev.tempus.core.KeyMap.goneFrom(folder.readAll()))
                folder.append(dev.tempus.core.KeyMap.gone(id, false, AppPrefs(this).deviceId, java.time.Instant.now()))
        }
    }

    /** "2. Sync folder" becomes step 02. Inside the introduction the step counter does the numbering. */
    @Composable
    private fun Section(title: String, done: Boolean? = null, content: @Composable () -> Unit) {
        val m = Regex("""^([0-9]+)\. (.*)$""").find(title)
        val plain = LocalPlainTitles.current
        StepCard(
            m?.groupValues?.get(2) ?: title,
            step = if (plain) null else m?.groupValues?.get(1)?.toInt(),
            done = if (plain) null else done,
            content = content,
        )
    }

    /** Signum's own switch (Android 11+); the list of apps with access otherwise, with Signum highlighted. */
    private fun openListenerAccess() {
        val component = android.content.ComponentName(this, SessionListener::class.java).flattenToString()
        val direct = if (android.os.Build.VERSION.SDK_INT >= 30)
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component)
        else null
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .putExtra(":settings:fragment_args_key", component)
            .putExtra(":settings:show_fragment_args", android.os.Bundle().apply { putString(":settings:fragment_args_key", component) })
        try { startActivity(direct ?: list) } catch (e: android.content.ActivityNotFoundException) { startActivity(list) }
    }

    @Composable
    private fun AccessSection(tick: Int) {
        val granted = remember(tick) { VlcSession.hasAccess(this) }
        Section("1. Let Signum see what VLC is playing", granted) {
            if (granted) {
                Text("Done. Signum can now follow along while you watch.", style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    "To know which episode you're on and how far you got, Signum needs to see what VLC is playing. " +
                        "Android calls this \"notification access\". Signum doesn't read your notifications; it only " +
                        "looks at VLC.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Button(shape = MaterialTheme.shapes.small, onClick = { openListenerAccess() }) { Text("Allow access") }
                // Android 13+ blocks this for apps not installed from a store, and the way out only
                // appears AFTER the first refusal, so the steps have to be in this order.
                Text(
                    "If Android says \"Restricted setting\", that's because Signum didn't come from an app store. " +
                        "Tap OK, then open Signum's app info, tap ⋮ in the top corner and choose \"Allow restricted " +
                        "settings\". After that, Allow access works.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null)))
                }) { Text("Open app info") }
            }
        }
        // Asked here, with the other permission, rather than when a notice first needs it.
        val notes = remember(tick) { ResumeNotice.canPost(this) }
        Section("Notifications", notes) {
            Text(
                if (notes) "Allowed. Signum tells you when it moves VLC to where you stopped, with a button to undo it."
                else "Signum can tell you when it moves VLC to where you stopped, with a button to undo it. While sync runs, " +
                    "Android also shows a small notification that it's on.",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (!notes) AllowNotificationsButton()
        }
    }

    @Composable
    private fun FolderSection(prefs: AppPrefs, tick: Int) {
        var tree by remember { mutableStateOf(prefs.syncTree) }
        val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
                prefs.syncTree = uri
                tree = uri
            }
        }

        // What's in the folder right now: the quickest way to see Syncthing is delivering.
        val summary = remember(tree, tick) {
            tree?.let { t ->
                runCatching {
                    val folder = SyncFolder(this, t)
                    val files = folder.progressFiles().map { it.name }.sorted()
                    folder.displayPath to files
                }.getOrElse { e -> "unreadable ($e)" to emptyList() }
            }
        }

        Section("2. Sync folder", tree != null) {
            Text(
                "The folder Syncthing shares with your other devices. Each device writes its own " +
                    "progress file there.",
                style = MaterialTheme.typography.bodyMedium,
            )
            summary?.let { (path, files) ->
                Text(path, style = TempusType.log)
                Text(
                    if (files.isEmpty()) "No progress files yet." else "Found: " + files.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { pick.launch(tree) }) { Text(if (tree == null) "Pick folder" else "Change folder") }
        }
    }

    @Composable
    private fun DeviceSection(prefs: AppPrefs) {
        var text by remember { mutableStateOf(prefs.deviceId) }
        var confirmed by remember { mutableStateOf(prefs.deviceIdConfirmed) }
        var taken by remember { mutableStateOf<String?>(null) }
        val valid = Progress.isValidDeviceId(text)

        Section("3. This ${deviceWord()}'s name", confirmed) {
            Text(
                "Your other devices show it, as in \"last watched on ${deviceWord()}\". Each device needs a name of its " +
                    "own, so two ${deviceWord()}s could be ${deviceWord()} and ${deviceWord()}-2. Lowercase letters, numbers and dashes.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.lowercase().replace(' ', '-'); confirmed = false; taken = null },
                    singleLine = true,
                    isError = !valid || taken != null,
                    modifier = Modifier.weight(1f),
                )
                Button(shape = MaterialTheme.shapes.small, enabled = valid && !confirmed, onClick = {
                    taken = ProgressFolders.nameTakenBy(this@MainActivity, text)
                    if (taken != null) return@Button
                    val old = prefs.deviceId
                    // This phone's history moves to the new name, so every device shows it from now on.
                    if (old != text) {
                        val folder = ProgressFolders.current(this@MainActivity)
                        Thread {
                            runCatching { folder?.rename(old, text) }
                                .onSuccess { TrackerHub.log(this@MainActivity, "renamed this phone: $old -> $text") }
                                .onFailure { TrackerHub.log(this@MainActivity, "couldn't move the history to the new name: $it") }
                        }.start()
                    }
                    prefs.deviceId = text
                    prefs.deviceIdConfirmed = true
                    confirmed = true
                    EngineService.engine?.let { e -> Thread { runCatching { e.announceName(text) } }.start() }
                }) { Text("Save") }
            }
            taken?.let { Text("$it Try another, like phone-2 or tablet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }

    private enum class OptionsPart { PLAYBACK, LIBRARY, LOOK }

    @Composable
    private fun OptionsSection(prefs: AppPrefs, tick: Int, part: OptionsPart) {
        var mode by remember { mutableStateOf(prefs.resumeMode) }
        var rewind by remember { mutableIntStateOf(prefs.rewindSeconds) }
        var watchedAt by remember { mutableIntStateOf(prefs.watchedAtPercent) }
        var style by remember { mutableStateOf(prefs.noticeStyle) }
        var seconds by remember { mutableIntStateOf(prefs.noticeSeconds) }
        var onlyOthers by remember { mutableStateOf(prefs.noticeOnlyFromOtherDevices) }
        var canPost by remember(tick) { mutableStateOf(ResumeNotice.canPost(this)) }
        val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            canPost = granted
        }

        if (part == OptionsPart.PLAYBACK) StepCard("When an episode opens") {
            Chips(
                listOf(SessionTracker.ResumeMode.JUMP to "Jump to where I stopped", SessionTracker.ResumeMode.ASK to "Ask first", SessionTracker.ResumeMode.OFF to "Leave it"),
                mode,
            ) {
                mode = it
                prefs.resumeMode = it
                prefs.autoResume = it != SessionTracker.ResumeMode.OFF
                if (it == SessionTracker.ResumeMode.ASK && !canPost && Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Hint(
                when (mode) {
                    SessionTracker.ResumeMode.JUMP -> "VLC jumps to the newest position from any of your devices."
                    SessionTracker.ResumeMode.ASK -> "A notification offers the jump; VLC stays put until you tap it."
                    SessionTracker.ResumeMode.OFF -> "Signum still saves your progress, but never moves VLC."
                }
            )
            if (mode != SessionTracker.ResumeMode.OFF) {
                Label("Step back a little when resuming")
                Chips(listOf(0 to "No", 5 to "5 s", 10 to "10 s", 30 to "30 s"), rewind) { rewind = it; prefs.rewindSeconds = it }
                var restart by remember { mutableStateOf(prefs.restartFinished) }
                Label("Episodes you've finished")
                Chips(listOf(true to "Start from the beginning", false to "Leave them as VLC has them"), restart) {
                    restart = it
                    prefs.restartFinished = it
                }
                Hint("For episodes you've finished on any device. Without this, VLC may reopen them at an old position.")
            }
            Label("Count an episode as watched at")
            Chips(listOf(85 to "85%", 90 to "90%", 95 to "95%"), watchedAt) { watchedAt = it; prefs.watchedAtPercent = it }
            Hint("Lower it for shows with long end credits. Only for what you watch on this ${deviceWord()}.")
        }

        // Until Signum can set a show's languages itself (planned after 1.0), point people at VLC's own preference.
        if (part == OptionsPart.PLAYBACK) StepCard("Audio and subtitle language") {
            Text(
                "Signum starts episodes where you left off, but VLC picks the language. To always get the same one, " +
                    "set it once in VLC's own settings, under Audio and under Subtitles (for example Japanese audio, English subtitles).",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (Official.hasVlc(this@MainActivity)) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                packageManager.getLaunchIntentForPackage(Official.VLC_PACKAGE)?.let { runCatching { startActivity(it) } }
            }) { Text("Open VLC") }
        }

        if (part == OptionsPart.PLAYBACK && mode == SessionTracker.ResumeMode.JUMP) StepCard("Notification when Signum moves VLC") {
            Chips(listOf(AppPrefs.NoticeStyle.POPUP to "Pop-up", AppPrefs.NoticeStyle.TRAY to "Stays in notifications", AppPrefs.NoticeStyle.OFF to "Off"), style) { value ->
                style = value
                prefs.noticeStyle = value
                if (value != AppPrefs.NoticeStyle.OFF && !canPost && Build.VERSION.SDK_INT >= 33) {
                    askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            if (style == AppPrefs.NoticeStyle.POPUP) {
                Label("Disappears after")
                Chips(listOf(5 to "5 s", 10 to "10 s", 30 to "30 s"), seconds) { seconds = it; prefs.noticeSeconds = it }
            }
            if (style != AppPrefs.NoticeStyle.OFF) {
                SwitchRow("Only when the position came from another device", onlyOthers) {
                    onlyOthers = it; prefs.noticeOnlyFromOtherDevices = it
                }
                Hint("The notification has Start over and Undo buttons, in case the jump wasn't what you wanted.")
            }
        }
        if (part == OptionsPart.PLAYBACK && mode != SessionTracker.ResumeMode.OFF && !canPost) {
            StepCard("Notifications are off") {
                Hint("Signum isn't allowed to show notifications yet.")
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    if (Build.VERSION.SDK_INT >= 33) askPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text("Allow notifications") }
            }
        }

        if (part == OptionsPart.LIBRARY) StepCard("How shows are listed") {
            var layout by remember { mutableStateOf(prefs.seasonLayout) }
            Label("Seasons")
            Chips(
                listOf(
                    AppPrefs.SeasonLayout.INSIDE to "Inside the show",
                    AppPrefs.SeasonLayout.CARDS to "Each its own card",
                    AppPrefs.SeasonLayout.ONE_LIST to "One long list",
                ),
                layout,
            ) { layout = it; prefs.seasonLayout = it }
            Hint(
                when (layout) {
                    AppPrefs.SeasonLayout.INSIDE -> "One card per show; open it for Season 1, Season 2, Specials and Extras."
                    AppPrefs.SeasonLayout.CARDS -> "Every season, plus Specials and Extras, gets a card of its own on the front page."
                    AppPrefs.SeasonLayout.ONE_LIST -> "One card per show; all episodes in one list without season headings."
                }
            )
            var extras by remember { mutableStateOf(prefs.showExtras) }
            SwitchRow("Show trailers, commercials and menus", extras) { extras = it; prefs.showExtras = it }
            var reopen by remember { mutableStateOf(prefs.reopenShow) }
            SwitchRow("Coming back to Signum opens the show I was in", reopen) { reopen = it; prefs.reopenShow = it }
            Hint(if (reopen) "Handy after an episode in VLC: the next one is right there." else "Signum always opens on your list of shows.")

            var art by remember { mutableStateOf(prefs.fetchArt) }
            // After a change, a one-tap offer to make the same choice on the other devices.
            var offerAll by remember { mutableStateOf(false) }
            SwitchRow("Show artwork for my shows", art) {
                art = it
                prefs.fetchArt = it
                Art.clear(this@MainActivity)
                if (it) Art.startRun(this@MainActivity)
                offerAll = true
            }
            if (offerAll) {
                TextButton(onClick = {
                    Art.shareSetting(this@MainActivity, art)
                    offerAll = false
                }) { Text("Use the same setting on my other devices") }
            }
            Hint(
                "Signum looks your shows up on TVmaze, AniList and Kitsu and uses their pictures on the cards. " +
                    "Only the shows' names are sent. " +
                    "Episodes keep frames from your own videos, and so do shows those sites don't know."
            )
            if (art) {
                var wifi by remember { mutableStateOf(prefs.artWifiOnly) }
                SwitchRow("Only on Wi-Fi", wifi) { wifi = it; prefs.artWifiOnly = it }
                val used = remember(tick) { Art.bytesUsed(this@MainActivity) }
                Hint("Data used for artwork so far: " + when {
                    used < 1024 -> "none yet"
                    used < 1024 * 1024 -> "${used / 1024} KB"
                    else -> String.format(java.util.Locale.ROOT, "%.1f MB", used / 1048576.0)
                } + ". Each show takes one lookup and one picture, about 0.1 to 0.4 MB, once.")
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { Art.startRun(this@MainActivity, again = true) }) {
                    Text("Look again for missing artwork")
                }
                ArtBanner()
            }

            var back by remember { mutableStateOf(prefs.returnToTempus) }
            SwitchRow("Come back to Signum after watching", back) { back = it; prefs.returnToTempus = it }
            Hint("When you start an episode from Signum, swiping back in VLC brings you here instead of to VLC's library.")
        }

        if (part == OptionsPart.LOOK) StepCard("Look") {
            Label("Light or dark")
            Chips(listOf(AppPrefs.ThemeMode.SYSTEM to "Like my ${deviceWord()}", AppPrefs.ThemeMode.LIGHT to "Light", AppPrefs.ThemeMode.DARK to "Dark"), themeMode.value) {
                prefs.themeMode = it
                themeMode.value = it
            }
            Label("Style")
            Chips(listOf(AppPrefs.Look.CINEMATIC to "Cinematic", AppPrefs.Look.CALM to "Calm"), look.value) {
                prefs.setLook(it)
                look.value = it
            }
            Hint(
                if (look.value == AppPrefs.Look.CINEMATIC) "Big title cards, gold accents."
                else "Smaller cards, quieter colours, shorter transitions."
            )
            var hide by remember(look.value) { mutableStateOf(prefs.hideUnwatchedFrames(look.value == AppPrefs.Look.CALM)) }
            SwitchRow("Hide frames from episodes I haven't started", hide) {
                hide = it
                prefs.setHideUnwatchedFrames(it)
            }
            if (Build.VERSION.SDK_INT >= 31) {
                SwitchRow("Use my wallpaper colours", wallpaper.value) {
                    prefs.wallpaperColours = it
                    wallpaper.value = it
                }
            }
        }
    }

    @Composable
    private fun <T> Chips(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, label) in options) {
                FilterChip(selected = selected == value, onClick = { onPick(value) }, label = { Text(label) })
            }
        }
    }

    @Composable
    private fun Label(text: String) = Text(text, style = MaterialTheme.typography.titleSmall)

    @Composable
    private fun Hint(text: String) =
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    @Composable
    private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
        }
    }

    @Composable
    private fun LogSection() {
        val version by TrackerHub.logVersion.collectAsState()
        // logVersion covers lines written in this process; the light poll is a safety net while visible.
        var refresh by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) {
            while (true) { kotlinx.coroutines.delay(3000); refresh++ }
        }
        val shown = remember(version, refresh) { TrackerHub.read(this).takeLast(60) }
        var open by rememberSaveable { mutableStateOf(false) }

        StepCard("Activity log") {
            Text(
                when {
                    shown.isEmpty() -> "Nothing yet. Play something in VLC."
                    open -> shown.joinToString("\n")
                    else -> shown.takeLast(3).joinToString("\n")
                },
                style = TempusType.log,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (shown.size > 3) TextButton(onClick = { open = !open }) { Text(if (open) "Show less" else "Show all ${shown.size} lines") }
                TextButton(onClick = { sendLog() }) { Text("Send log") }
                TextButton(onClick = { TrackerHub.clear(this@MainActivity) }) { Text("Clear") }
            }
        }
    }

    /** "5 min ago", "2 h ago", "3 days ago". */
    private fun ago(t: java.time.Instant): String {
        val s = java.time.Duration.between(t, java.time.Instant.now()).seconds.coerceAtLeast(0)
        return when {
            s < 90 -> "just now"
            s < 3600 -> "${s / 60} min ago"
            s < 48 * 3600 -> "${s / 3600} h ago"
            else -> "${s / 86_400} days ago"
        }
    }

    /**
     * Everything useful for a problem report in one text, through the share sheet:
     * version, settings that matter, paired devices, the tracker log and the engine's log.
     */
    /** "Update now": first time, Android's "allow installing" page; then download, check and install. */
    internal fun updateNow(r: Updates.Release) {
        when {
            !r.canInstall -> startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(r.url)))
            !Updates.canInstallNow(this) -> {
                Updates.report("Allow Signum to install updates on the page that opened, then come back and tap Update again.")
                Updates.openInstallPermission(this)
            }
            else -> Updates.install(this, r)
        }
    }

    private fun sendLog() {
        val prefs = AppPrefs(this)
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull()
        val e = EngineService.engine
        Thread {
            val text = buildString {
                appendLine("Signum $version on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                appendLine("device ${prefs.deviceId}, sync ${prefs.syncMode}, engine ${EngineService.state.value}, keep on ${prefs.engineRun}")
                appendLine("resume ${prefs.resumeMode}, rewind ${prefs.rewindSeconds}s, watched at ${prefs.watchedAtPercent}%, notice ${prefs.noticeStyle}")
                // A device with its clock set wrong wins every "newest" comparison; worth spotting.
                runCatching { ProgressFolders.current(this@MainActivity)?.loadMerged()?.values }.getOrNull()?.let { recs ->
                    val ahead = dev.tempus.core.Progress.aheadOfClock(recs, java.time.Instant.now())
                    if (ahead.isNotEmpty()) appendLine("clock: ${ahead.size} records more than a day in the future, from ${ahead.map { it.device }.distinct()}")
                }
                appendLine("notification access ${VlcSession.hasAccess(this@MainActivity)}, " +
                    "battery unrestricted ${getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)}")
                if (e != null && e.running) {
                    runCatching { e.devices() }.getOrNull()?.forEach {
                        appendLine("paired ${it.name} ${it.id.take(7)} connected=${it.connected} lastSeen=${it.lastSeen}")
                    }
                }
                // Where each loose video landed and why, and what's still unplaced: the evidence for naming fixes.
                runCatching {
                    val merged = ProgressFolders.current(this@MainActivity)?.loadMerged().orEmpty()
                    val shows = LibraryStore.current(this@MainActivity).shows(merged, prefs.placements)
                    appendLine()
                    appendLine("--- library: ${shows.size} groups, layout ${prefs.seasonLayout}, extras ${prefs.showExtras}, artwork ${prefs.fetchArt}")
                    for (s in shows) {
                        val placed = (s.specials + s.extras).filter { it.by != dev.tempus.core.Shelf.By.KEY }
                        if (s.title == dev.tempus.core.EpisodeLabel.OTHER_GROUP) {
                            appendLine("unplaced (${s.episodes.size}):")
                            s.episodes.take(150).forEach { appendLine("  ${it.entry.relPath}") }
                        } else if (placed.isNotEmpty() || s.episodes.map { it.section }.distinct().size > 1) {
                            appendLine("${s.title}: ${s.episodes.size} episodes, sections ${s.episodes.map { it.section }.distinct()}")
                            placed.take(60).forEach { appendLine("  ${it.kind} by ${it.by}: ${it.title}  <-  ${it.entry.relPath}") }
                        }
                    }
                }
                appendLine()
                appendLine("--- tracker log")
                TrackerHub.read(this@MainActivity).takeLast(200).forEach(::appendLine)
                if (e != null) {
                    appendLine()
                    appendLine("--- sync engine log")
                    appendLine(e.logTail(80))
                }
            }
            runOnUiThread {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Signum log ${java.time.LocalDate.now()}")
                    .putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(send, "Send the Signum log"))
            }
        }.start()
    }

    private val crashFile get() = java.io.File(filesDir, "last-crash.txt")

    /** Save the stack trace so the next launch can show it; sending logcat isn't easy without a cable. */
    private fun installCrashCapture() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { crashFile.writeText(Log.getStackTraceString(e).lines().take(25).joinToString("\n")) }
            previous?.uncaughtException(thread, e)
        }
    }
}
