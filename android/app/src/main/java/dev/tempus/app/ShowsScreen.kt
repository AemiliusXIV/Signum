package dev.tempus.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.tempus.app.ui.CueMark
import dev.tempus.app.ui.EdgeTicks
import dev.tempus.app.ui.Hairline
import dev.tempus.app.ui.LocalExtras
import dev.tempus.app.ui.Mono
import dev.tempus.app.ui.TempusType
import dev.tempus.app.ui.TimecodeChip
import dev.tempus.app.ui.TitleTile
import dev.tempus.app.ui.rememberFrame
import dev.tempus.app.ui.rememberArt
import dev.tempus.core.Shelf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.ImeAction
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import dev.tempus.core.EpisodeLabel
import dev.tempus.core.Library
import dev.tempus.core.ProgressRecord
import dev.tempus.core.WatchRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Library shows with progress from every device. Tracking itself happens in [SessionListener]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShowsScreen(context: Context, tick: Int, onOpenSetup: () -> Unit, favouritesOnly: Boolean = false) {
    val scope = rememberCoroutineScope()
    val logVersion by TrackerHub.logVersion.collectAsState()
    val progressVersion by TrackerHub.progressVersion.collectAsState()
    var reload by remember { mutableIntStateOf(0) }
    var shows by remember { mutableStateOf<List<Library.Show>?>(null) }
    // Android often closes Signum in the background while VLC plays; coming back reopens that show (a setting).
    val showPrefs = remember { AppPrefs(context) }
    var openShow by rememberSaveable { mutableStateOf(if (showPrefs.reopenShow && !favouritesOnly) showPrefs.lastShow else null) }
    LaunchedEffect(openShow) { if (!favouritesOnly) showPrefs.lastShow = openShow }
    var menuFor by remember { mutableStateOf<Library.EpisodeRow?>(null) }
    var moving by remember { mutableStateOf<Library.EpisodeRow?>(null) }
    var showMenuFor by remember { mutableStateOf<Library.Show?>(null) }
    // The tab open when the menu was asked for (a season, series, Specials or Extras), so it can act on just that part.
    var showMenuTab by remember { mutableStateOf<String?>(null) }
    // "Mark all as not watched" waiting for a yes: it clears positions on every device.
    var unmarking by remember { mutableStateOf<Pair<String, List<Library.EpisodeRow>>?>(null) }
    // What to forget once the user confirms: a name for the dialog and the rows.
    var forgetting by remember { mutableStateOf<Pair<String, List<Library.EpisodeRow>>?>(null) }
    var joining by remember { mutableStateOf<Library.Show?>(null) }
    var keyMap by remember { mutableStateOf(dev.tempus.core.KeyMap()) }
    var scanning by remember { mutableStateOf(false) }
    val prefs = remember { AppPrefs(context) }
    val layout = remember(tick) { prefs.seasonLayout }

    LaunchedEffect(tick, logVersion, progressVersion, reload) {
        shows = withContext(Dispatchers.IO) { arrange(loadShows(context), layout, prefs.showExtras).also { learnSpellings(it) } }
        keyMap = withContext(Dispatchers.IO) { runCatching { ProgressFolders.current(context)?.keyMap() }.getOrNull() } ?: dev.tempus.core.KeyMap()
        withContext(Dispatchers.IO) {
            Art.followShared(context)
            prefs.followFavourites(shows.orEmpty().map { it.title.substringBefore(" · ") }.distinct())
        }
    }
    LaunchedEffect(tick) { if (prefs.fetchArt) Art.startRun(context) }

    fun rescan() {
        scanning = true
        scope.launch {
            withContext(Dispatchers.IO) { LibraryStore.rescan(context) }
            scanning = false
            reload++
        }
    }

    BackHandler(enabled = openShow != null) { openShow = null }

    val all = shows
    // Cuts, not slides: a 200 ms crossfade between the list and a show.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val width = maxWidth
    // Wide (840 dp and up): the list on the left, the open show on the right.
    if (all != null && all.isNotEmpty() && width >= 840.dp) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(400.dp).fillMaxHeight()) {
                ShowList(all, scanning, ::rescan, onOpen = { openShow = showId(all, it) }, onPlay = { play(context, it) }, favouritesOnly = favouritesOnly)
            }
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            val show = findShow(all, openShow)
            Crossfade(show?.let { showId(all, it) }, Modifier.weight(1f), animationSpec = tween(200), label = "detail") { t ->
                val s = findShow(all, t)
                if (s == null) {
                    Column(Modifier.fillMaxSize().padding(48.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Pick a show", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Its episodes open here.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    EpisodeList(
                        s, onBack = { openShow = null }, onPlay = { play(context, it) }, onMenu = { menuFor = it }, onShowMenu = { s, t -> showMenuFor = s; showMenuTab = t },
                        oneList = layout == AppPrefs.SeasonLayout.ONE_LIST, banner = true,
                    )
                }
            }
        }
    } else
    Crossfade(openShow, animationSpec = tween(200), label = "shows") { open ->
        when {
            all == null -> Box(Modifier.fillMaxSize())

            all.isEmpty() -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("It's quiet here", style = MaterialTheme.typography.displaySmall)
                Text(
                    if (AppPrefs(context).videoTrees.isEmpty()) "Add the folders that hold your videos in Settings, and your shows appear here."
                    else "Signum didn't find any videos in your folders yet. Try Look again.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(shape = MaterialTheme.shapes.small, onClick = onOpenSetup) { Text("Open Settings") }
                    OutlinedButton(shape = MaterialTheme.shapes.small, enabled = !scanning, onClick = ::rescan) { Text(if (scanning) "Looking…" else "Look again") }
                }
            }

            // 600 dp and up: two columns of cards.
            open == null -> ShowList(
                all, scanning, ::rescan, onOpen = { openShow = showId(all, it) }, onPlay = { play(context, it) },
                favouritesOnly = favouritesOnly, columns = if (width >= 600.dp) 2 else 1,
            )

            else -> {
                val show = findShow(all, open)
                if (show == null) {
                    // The remembered show is gone (renamed, folder removed): back to the list.
                    LaunchedEffect(open) { openShow = null }
                    Box(Modifier.fillMaxSize())
                } else EpisodeList(
                    show, onBack = { openShow = null }, onPlay = { play(context, it) }, onMenu = { menuFor = it }, onShowMenu = { s, t -> showMenuFor = s; showMenuTab = t },
                    oneList = layout == AppPrefs.SeasonLayout.ONE_LIST,
                )
            }
        }
    }
    }

    menuFor?.let { row ->
        ModalBottomSheet(onDismissRequest = { menuFor = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(labelText(row), style = MaterialTheme.typography.titleMedium)
                SelectionContainer {
                    Text(row.entry.relPath, style = TempusType.log, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button(shape = MaterialTheme.shapes.small, onClick = {
                    menuFor = null
                    scope.launch {
                        withContext(Dispatchers.IO) { mark(context, row, watched = !row.watched) }
                        reload++
                    }
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(if (row.watched) "Mark as not watched" else "Mark as watched")
                }
                // This one and everything before it in its season or series, for catching up on a show watched elsewhere.
                val upToHere = remember(row, shows) {
                    shows?.firstOrNull { s -> s.episodes.any { it.key == row.key } }?.episodes?.let { eps ->
                        eps.take(eps.indexOfFirst { it.key == row.key } + 1).filter { it.section == row.section && !it.watched }
                    }.orEmpty()
                }
                if (row.kind == Shelf.Kind.EPISODE && upToHere.size > 1) {
                    OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                        menuFor = null
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                upToHere.forEach { mark(context, it, watched = true, quiet = true) }
                                TrackerHub.log(context, "marked ${upToHere.size} episodes up to ${labelText(row)} as watched")
                            }
                            reload++
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Mark watched up to here") }
                }
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    Frames.pickAnother(context, row.entry)
                    menuFor = null
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Pick another frame") }
                // Episodes are placed by their name; specials, extras and loose videos can be moved.
                if (row.kind != Shelf.Kind.EPISODE) {
                    OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                        moving = row
                        menuFor = null
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Belongs to…") }
                }
                if (row.kind == Shelf.Kind.SPECIAL || row.kind == Shelf.Kind.FILM || row.kind == Shelf.Kind.EXTRA) for (to in listOf(Shelf.Kind.FILM, Shelf.Kind.SPECIAL, Shelf.Kind.EXTRA).filter { it != row.kind }) {
                    OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                        val current = prefs.placements[row.entry.relPath]
                        val show = current?.show ?: shows?.firstOrNull { s -> s.all.any { it.key == row.key } }?.title?.substringBefore(" · ")
                        prefs.placements = prefs.placements + (row.entry.relPath to Shelf.Placement(show, to))
                        menuFor = null
                        reload++
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(when (to) { Shelf.Kind.FILM -> "Move to Films"; Shelf.Kind.EXTRA -> "Move to Extras"; else -> "Move to Specials" })
                    }
                }
                if (row.state != null) {
                    OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                        forgetting = labelText(row) to listOf(row)
                        menuFor = null
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Forget this episode…") }
                }
                TextButton(onClick = { menuFor = null }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }

    showMenuFor?.let { show ->
        val name = displayName(show.title.substringBefore(" · ")) + show.title.substringAfter(" · ", "").let { if (it.isEmpty()) "" else " · $it" }
        // Extras aren't counted as part of the show, so marking leaves them be; forgetting doesn't.
        val counted = show.episodes + show.specials
        fun markAll(label: String, rows: List<Library.EpisodeRow>, watched: Boolean) {
            showMenuFor = null
            if (!watched && rows.count { it.watched || it.inProgress } > 1) {
                unmarking = label to rows
                return
            }
            scope.launch {
                withContext(Dispatchers.IO) { markAll(context, label, rows, watched) }
                reload++
            }
        }
        val part = showMenuTab
        val partRows = part?.let { ShowTabs(show, sectioned = show.episodes.map { it.section }.distinct().size > 1).rowsOf(it) }.orEmpty()
        // "Faro Zero · Season 1" names itself; "Specials" or "Season 2" needs the show in front.
        val partName = part?.let { if (it in setOf("Specials", "Films", "Extras", "Episodes") || it.startsWith("Season")) "$name, $it" else it }
        ModalBottomSheet(onDismissRequest = { showMenuFor = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                if (partName != null && partRows.isNotEmpty()) {
                    if (partRows.any { !it.watched }) Button(shape = MaterialTheme.shapes.small, onClick = { markAll(partName, partRows, true) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Mark all of ${part} as watched") }
                    if (partRows.any { it.watched || it.inProgress }) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { markAll(partName, partRows, false) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Mark all of ${part} as not watched") }
                }
                val whole = if (partName != null) "Mark all of ${displayName(show.title.substringBefore(" · "))}" else "Mark all"
                if (counted.any { !it.watched }) {
                    if (partName == null) Button(shape = MaterialTheme.shapes.small, onClick = { markAll(name, counted, true) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$whole as watched") }
                    else OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { markAll(name, counted, true) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$whole as watched") }
                }
                if (counted.any { it.watched || it.inProgress }) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { markAll(name, counted, false) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$whole as not watched") }
                val slug = show.all.firstNotNullOfOrNull { dev.tempus.core.KeyMap.showOf(it.key) }
                if (slug != null) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    joining = show
                    showMenuFor = null
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Same show as…") }
                if (slug != null) keyMap.joinedInto(slug).forEach { other ->
                    OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                        showMenuFor = null
                        scope.launch {
                            withContext(Dispatchers.IO) { join(context, other, "") }
                            reload++
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Separate \"${displayName(other.replace('-', ' '))}\" again") }
                }
                val partKnown = partRows.filter { it.state != null }
                if (partName != null && partKnown.isNotEmpty()) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    forgetting = partName to partKnown
                    showMenuFor = null
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Forget ${part}…") }
                val known = show.all.filter { it.state != null }
                if (known.isNotEmpty()) OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    forgetting = name to known
                    showMenuFor = null
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (partName != null) "Forget all of ${displayName(show.title.substringBefore(" · "))}…" else "Forget watch history…") }
                TextButton(onClick = { showMenuFor = null }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }

    joining?.let { show ->
        val slug = show.all.firstNotNullOfOrNull { dev.tempus.core.KeyMap.showOf(it.key) }.orEmpty()
        // Other shows by their key name, so a season card and its show count as one.
        val others = shows.orEmpty().mapNotNull { s ->
            val k = s.all.firstNotNullOfOrNull { dev.tempus.core.KeyMap.showOf(it.key) } ?: return@mapNotNull null
            if (k == slug) null else k to s.title.substringBefore(" · ")
        }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        AlertDialog(
            onDismissRequest = { joining = null },
            title = { Text("Same show as…") },
            text = {
                Column {
                    Text(
                        "Pick the show this one really is. Its history then counts for that show on all your devices, " +
                            "and it's listed under that name. You can separate them again from the show's menu.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    LazyColumn(Modifier.heightIn(max = 380.dp).padding(top = 8.dp)) {
                        items(others, key = { it.first }) { (k, title) ->
                            Text(
                                displayName(title),
                                Modifier.fillMaxWidth().clickable {
                                    joining = null
                                    scope.launch {
                                        withContext(Dispatchers.IO) { join(context, slug, k) }
                                        reload++
                                    }
                                }.padding(vertical = 12.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { joining = null }) { Text("Cancel") } },
        )
    }

    unmarking?.let { (name, rows) ->
        val n = rows.count { it.watched || it.inProgress }
        AlertDialog(
            onDismissRequest = { unmarking = null },
            title = { Text("Mark all of $name as not watched?") },
            text = {
                Column {
                    Text("Signum clears the position and checkmark of $n episodes on all your devices.")
                    Text("This cannot be undone.", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        unmarking = null
                        scope.launch {
                            withContext(Dispatchers.IO) { markAll(context, name, rows, false) }
                            reload++
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Mark as not watched") }
            },
            dismissButton = { TextButton(onClick = { unmarking = null }) { Text("Cancel") } },
        )
    }

    forgetting?.let { (name, rows) ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Forget $name?") },
            text = {
                Column {
                    Text(
                        (if (rows.size == 1) "Signum forgets you ever watched this episode" else "Signum forgets you ever watched these ${rows.size} episodes") +
                            ", on all your devices: no position, no checkmark, no last watched. The video files stay where they are."
                    )
                    Text("This cannot be undone.", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = {
                // Red, and named after what it removes, so it isn't pressed out of habit.
                TextButton(
                    onClick = {
                        forgetting = null
                        scope.launch {
                            withContext(Dispatchers.IO) { forget(context, name, rows) }
                            reload++
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(if (name.length <= 24) "Forget $name" else "Forget") }
            },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } },
        )
    }

    moving?.let { row ->
        val names = shows.orEmpty().map { it.title.substringBefore(" · ") }.filter { it != EpisodeLabel.OTHER_GROUP }.distinct()
        val has = prefs.placements.containsKey(row.entry.relPath)
        fun choose(p: Shelf.Placement?) {
            prefs.placements = if (p == null) prefs.placements - row.entry.relPath else prefs.placements + (row.entry.relPath to p)
            moving = null
            reload++
        }
        AlertDialog(
            onDismissRequest = { moving = null },
            title = { Text("Belongs to…") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(names, key = { it }) { n ->
                        Text(
                            displayName(n),
                            Modifier.fillMaxWidth().clickable { choose(Shelf.Placement(n, row.kind.takeIf { it == Shelf.Kind.EXTRA } ?: Shelf.Kind.SPECIAL)) }
                                .padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    item {
                        Text(
                            "Not part of a show",
                            Modifier.fillMaxWidth().clickable { choose(Shelf.Placement(null)) }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = { if (has) TextButton(onClick = { choose(null) }) { Text("Let Signum decide") } },
            dismissButton = { TextButton(onClick = { moving = null }) { Text("Cancel") } },
        )
    }
}

/**
 * The layout setting applied to the arranged shows: seasons (and specials, extras) as cards
 * of their own, or left inside the show. Extras dropped when the user hid them.
 */
private fun arrange(shows: List<Library.Show>, layout: AppPrefs.SeasonLayout, extras: Boolean): List<Library.Show> {
    val base = if (extras) shows else shows.map { it.copy(extras = emptyList()) }
    if (layout != AppPrefs.SeasonLayout.CARDS) return base
    return base.flatMap { s ->
        if (s.title == EpisodeLabel.OTHER_GROUP) return@flatMap listOf(s)
        val sections = s.episodes.groupBy { it.section }
        // Each season's card gets that season's picture where there is one.
        val art = Shelf.sectionArt(s)
        val cards = if (sections.size <= 1) listOf(s.copy(specials = emptyList(), extras = emptyList()))
        else sections.map { (sec, eps) ->
            val ref = art[sec]
            Library.Show("${s.title} · $sec", eps, artTitle = ref?.name ?: s.artTitle, artSeason = ref?.season ?: 1)
        }
        cards + listOfNotNull(
            s.specials.takeIf { it.isNotEmpty() }?.let { Library.Show("${s.title} · Specials", emptyList(), specials = it, artTitle = s.artTitle) },
            s.extras.takeIf { it.isNotEmpty() }?.let { Library.Show("${s.title} · Extras", emptyList(), extras = it, artTitle = s.artTitle) },
        )
    }
}

/** A show with only specials (or only extras) counts those, so its card still says something useful. */
private fun counted(show: Library.Show): Library.Show = when {
    show.episodes.isNotEmpty() -> show
    show.specials.isNotEmpty() -> show.copy(episodes = show.specials)
    else -> show.copy(episodes = show.extras)
}

private enum class Filter(val label: String) { ALL("All"), IN_PROGRESS("In progress"), NOT_STARTED("Not started"), FINISHED("Finished") }

private fun matches(show: Library.Show, f: Filter, query: String): Boolean {
    val c = counted(show)
    val ok = when (f) {
        Filter.ALL -> true
        Filter.IN_PROGRESS -> c.episodes.any { it.inProgress } || (c.watchedCount in 1 until c.episodes.size)
        Filter.NOT_STARTED -> c.episodes.none { it.watched || it.inProgress }
        Filter.FINISHED -> c.episodes.isNotEmpty() && c.episodes.all { it.watched }
    }
    if (!ok) return false
    val q = Shelf.words(query)
    if (q.isEmpty()) return true
    return Shelf.words(show.title).contains(q) || show.all.any { Shelf.words(it.title).contains(q) || Shelf.words(it.entry.name).contains(q) }
}

@Composable
internal fun ShowList(
    all: List<Library.Show>,
    scanning: Boolean,
    rescan: () -> Unit,
    onOpen: (Library.Show) -> Unit,
    onPlay: (Library.EpisodeRow) -> Unit,
    favouritesOnly: Boolean = false,
    columns: Int = 1,
) {
    val favVersion by AppPrefs.favouritesVersion.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val prefs = AppPrefs(androidx.compose.ui.platform.LocalContext.current)
    var recent by rememberSaveable { mutableStateOf(prefs.sortRecent) }
    val favs = remember(favVersion) { prefs.favourites }
    val everything = all.filter { it.title != EpisodeLabel.OTHER_GROUP && (!favouritesOnly || it.title.substringBefore(" · ") in favs) }
    val shows = everything.filter { matches(it, filter, query) }.let { list ->
        // Newest saved spot from any device first; never-watched shows keep A to Z at the end.
        if (!recent) list else list.sortedByDescending { s -> (s.episodes + s.specials).mapNotNull { it.state?.ts }.maxOrNull() ?: Instant.EPOCH }
    }.sortedByDescending { it.title.substringBefore(" · ") in favs } // favourites on top, order kept otherwise
    val other = all.firstOrNull { it.title == EpisodeLabel.OTHER_GROUP && !favouritesOnly }?.let { o ->
        val q = Shelf.words(query)
        o.copy(episodes = o.episodes.filter { q.isEmpty() || Shelf.words(it.title).contains(q) })
            .takeIf { it.episodes.isNotEmpty() && filter == Filter.ALL }
    }
    val calm = LocalExtras.current.look == AppPrefs.Look.CALM
    val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan) =
        { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (calm) 8.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = full) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        scanning -> "Looking through your folders…"
                        shows.size != everything.size -> "Showing ${shows.size} of ${everything.size} shows"
                        else -> "${shows.size} show${if (shows.size == 1) "" else "s"}"
                    },
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(enabled = !scanning, onClick = rescan) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Look again")
                }
            }
        }
        item(span = full) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Search your shows") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear the search") }
                    },
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
                )
                Row(Modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = recent, onClick = { recent = !recent; prefs.sortRecent = recent }, label = { Text("Recently watched") })
                    for (f in Filter.entries) {
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
            }
        }
        item(span = full) { ArtBanner() }
        item(span = full) { SameShowBanner(all) }
        item(span = full) { UpdateBanner() }
        item(span = full) { SharedArtBanner() }
        if (shows.isEmpty() && other == null) {
            item(span = full) {
                Text(
                    if (favouritesOnly && favs.isEmpty()) "No favourites yet. Hold a show's card, or open it and tap the heart."
                    else "Nothing matches. Try another word or filter.",
                    Modifier.padding(vertical = 24.dp),
                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // Two shows can share a title (folders of the same name in two picked folders); grid keys mustn't.
        val seen = HashMap<String, Int>()
        val keys = shows.map { s ->
            val n = (seen[s.title] ?: 0) + 1
            seen[s.title] = n
            if (n == 1) s.title else "${s.title}#$n"
        }
        items(shows.size, key = { keys[it] }) { i ->
            val show = shows[i]
            if (calm) CalmShowRow(show, onOpen, onPlay, show.title.substringBefore(" · ") in favs)
            else ShowCard(show, onOpen, onPlay, show.title.substringBefore(" · ") in favs)
        }
        if (other != null) {
            item(span = full) {
                Text(
                    "Other videos", Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(other.episodes, key = { it.key }) { row -> OtherRow(row, onPlay) }
        }
    }
}

/** Cinematic: the show's title card, ticks, what's next, one button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun favouriteClick(card: Library.Show, onOpen: (Library.Show) -> Unit): Modifier {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return Modifier.combinedClickable(onClick = { onOpen(card) }, onLongClick = {
        val added = AppPrefs(ctx).toggleFavourite(card.title.substringBefore(" · "))
        android.widget.Toast.makeText(ctx, if (added) "Added to favourites" else "Removed from favourites", android.widget.Toast.LENGTH_SHORT).show()
    })
}

@Composable
private fun ShowCard(card: Library.Show, onOpen: (Library.Show) -> Unit, onPlay: (Library.EpisodeRow) -> Unit, favourite: Boolean = false) {
    val show = counted(card)
    val next = show.nextUp
    val name = displayName(show.title)
    val art = rememberArt(show.artTitle, show.artSeason)
    Card(
        Modifier.fillMaxWidth().then(favouriteClick(card, onOpen)).semantics(mergeDescendants = true) { contentDescription = describe(show) },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        TitleTile(name, Modifier.fillMaxWidth(), frame = art ?: rememberFrame(show.episodes.firstOrNull()?.entry), dimmed = next == null, topEnd = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (favourite) Icon(androidx.compose.material.icons.Icons.Rounded.Favorite, "Favourite", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                if (next?.inProgress == true) {
                    val st = next.state!!
                    TimecodeChip("${next.label.item}  ${clock(st.pos)} / ${clock(st.dur)}")
                    CueMark()
                }
            }
        })
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (show.episodes.size > 40) EdgeTicks(show, Modifier.weight(1f))
                else {
                    EdgeTicks(show)
                    Spacer(Modifier.weight(1f))
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    show.currentSeries?.let { (name, rows) -> "$name ${rows.count { it.watched }} of ${rows.size}" }
                        ?: "${show.watchedCount} of ${show.episodes.size} watched",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (next == null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Text("All watched", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(nextLine(next), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(12.dp))
                    FilledTonalButton(shape = MaterialTheme.shapes.small, onClick = { onPlay(next) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (next.inProgress) "Continue" else "Play")
                    }
                }
            }
        }
    }
}

/** Calm: an 88 dp row with a small tile, sentence-case name and quieter ticks. */
@Composable
private fun CalmShowRow(card: Library.Show, onOpen: (Library.Show) -> Unit, onPlay: (Library.EpisodeRow) -> Unit, favourite: Boolean = false) {
    val show = counted(card)
    val next = show.nextUp
    val art = rememberArt(show.artTitle, show.artSeason)
    Card(
        Modifier.fillMaxWidth().then(favouriteClick(card, onOpen)).semantics(mergeDescendants = true) { contentDescription = describe(show) },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(Modifier.heightIn(min = 88.dp).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TitleTile(show.title, Modifier.width(96.dp), aspect = 16f / 9f, showName = false, frame = art ?: rememberFrame(show.episodes.firstOrNull()?.entry))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(displayName(show.title), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, letterSpacing = 0.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (favourite) Icon(androidx.compose.material.icons.Icons.Rounded.Favorite, "Favourite", Modifier.padding(start = 6.dp).size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
                if (next == null) {
                    Text("All watched", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (next.inProgress) {
                            Box(Modifier.size(6.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(nextLine(next), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                EdgeTicks(show)
            }
            if (next != null) {
                TextButton(onClick = { onPlay(next) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.PlayArrow, if (next.inProgress) "Continue" else "Play")
                }
            }
        }
    }
}

@Composable
private fun OtherRow(row: Library.EpisodeRow, onPlay: (Library.EpisodeRow) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onPlay(row) }.heightIn(min = 64.dp).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TitleTile(row.title, Modifier.width(80.dp), aspect = 16f / 9f, showName = false, frame = rememberFrame(row.entry))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (row.watched) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text(statusLine(row), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (row.watched) Icon(Icons.Rounded.Check, "Watched", tint = MaterialTheme.colorScheme.tertiary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EpisodeList(
    show: Library.Show,
    onBack: () -> Unit,
    onPlay: (Library.EpisodeRow) -> Unit,
    onMenu: (Library.EpisodeRow) -> Unit,
    /** The show's own menu: mark all, forget. */
    onShowMenu: (Library.Show, String?) -> Unit = { _, _ -> },
    oneList: Boolean = false,
    /** Wide screens: the show's title card heads the episode pane. */
    banner: Boolean = false,
) {
    val counted = counted(show)
    val next = counted.nextUp
    val calm = LocalExtras.current.look == AppPrefs.Look.CALM
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { AppPrefs(ctx) }
    val hideUnwatched = remember(calm) { prefs.hideUnwatchedFrames(calm) }
    val base = show.title.substringBefore(" · ")
    val artVersion by dev.tempus.app.Art.version.collectAsState()
    val art = rememberArt(show.artTitle, show.artSeason)
    val artOff = remember(artVersion) { show.artTitle in prefs.artOff }
    var specialsOpen by rememberSaveable(show.title) { mutableStateOf(show.episodes.isEmpty()) }
    var extrasOpen by rememberSaveable(show.title) { mutableStateOf(show.episodes.isEmpty() && show.specials.isEmpty()) }

    @Composable
    fun Header(text: String, count: Int? = null, open: Boolean? = null, onToggle: (() -> Unit)? = null) {
        Row(
            Modifier.fillMaxWidth().then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            if (count != null) Text("  $count", style = TempusType.timecode, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (open != null) Icon(if (open) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowRight, if (open) "Fold" else "Unfold")
        }
    }
    // Where each season, series, Specials and Extras starts in the list, for the jump chips.
    val sectioned = !oneList && show.episodes.map { it.section }.distinct().size > 1
    // Each season or series, then Specials and Extras, one at a time like on the PC. Opens on what's next.
    val showTabs = remember(show, sectioned) { ShowTabs(show, sectioned) }
    val tabs = showTabs.tabs
    val tabbed = !oneList && tabs.size > 1
    val startTab = next?.let { showTabs.episodeTab(it.section) }?.takeIf { it in tabs } ?: tabs.firstOrNull()
    var tab by rememberSaveable(show.title) { mutableStateOf(startTab) }
    if (tab !in tabs) tab = startTab
    fun rowsOf(t: String?) = t?.let(showTabs::rowsOf).orEmpty()
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            if (banner) {
                // Short and wide, so the episodes stay in view; the name lives on the card.
                TitleTile(
                    displayName(base), Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp),
                    aspect = 4.5f,
                    frame = art ?: rememberFrame(counted.episodes.firstOrNull()?.entry),
                )
            }
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                if (!banner) TextButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Back to shows")
                }
                val favVersion by AppPrefs.favouritesVersion.collectAsState()
                val fav = remember(favVersion) { base in prefs.favourites }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (banner && !show.title.contains(" · ")) Spacer(Modifier.weight(1f))
                    else Text(displayName(show.title), Modifier.weight(1f).padding(start = 8.dp, top = 4.dp), style = MaterialTheme.typography.headlineMedium)
                    IconButton(onClick = { prefs.toggleFavourite(base) }) {
                        Icon(
                            if (fav) androidx.compose.material.icons.Icons.Rounded.Favorite else androidx.compose.material.icons.Icons.Rounded.FavoriteBorder,
                            if (fav) "Remove from favourites" else "Add to favourites",
                            tint = if (fav) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onShowMenu(show, if (tabbed) tab else null) }) {
                        Icon(Icons.Rounded.MoreVert, "More for this show", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    "${counted.watchedCount} of ${counted.episodes.size} watched · Hold an episode for more",
                    Modifier.padding(start = 8.dp, top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                EdgeTicks(counted, Modifier.padding(start = 8.dp, top = 12.dp))
                if (tabbed) {
                    androidx.compose.foundation.lazy.LazyRow(
                        Modifier.padding(top = 12.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(tabs) { label ->
                            val rows = rowsOf(label).let { all -> all.filter { it.kind == Shelf.Kind.EPISODE || it.kind == Shelf.Kind.OTHER }.ifEmpty { all } }
                            val done = rows.count { it.watched }
                            androidx.compose.material3.FilterChip(
                                selected = tab == label,
                                onClick = { tab = label; scope.launch { listState.scrollToItem(0) } },
                                label = { Text(if (done == rows.size) "$label  ✓" else "$label  $done/${rows.size}") },
                            )
                        }
                    }
                }
                if (prefs.fetchArt) {
                    var fixing by remember { mutableStateOf(false) }
                    TextButton(onClick = { fixing = true }) { Text(if (art != null) "Artwork…" else "Find artwork…") }
                    if (fixing) ArtworkDialog(show.artTitle) { fixing = false }
                }
            }
        }
        if (tabbed) {
            val rows = rowsOf(tab)
            // A series with its own films or specials: those come under headings below its episodes.
            val headed = rows.map(::headingOf).distinct().size > 1
            var lastHeading = ""
            for (row in rows) {
                val h = headingOf(row)
                if (headed && h != lastHeading) {
                    lastHeading = h
                    if (h.isNotEmpty()) item(key = "h:$h") { Header(h) }
                }
                item(key = row.key) { EpisodeItem(row, show, row.key == next?.key, calm, hideUnwatched && tab != "Extras", onPlay, onMenu) }
            }
            return@LazyColumn
        }
        var lastSection: String? = null
        for (row in show.episodes) {
            if (sectioned && row.section != lastSection) {
                lastSection = row.section
                item(key = "h:" + row.section) { Header(row.section.ifEmpty { "Episodes" }) }
            }
            item(key = row.key) { EpisodeItem(row, show, row.key == next?.key, calm, hideUnwatched, onPlay, onMenu) }
        }
        if (show.specials.isNotEmpty()) {
            if (show.episodes.isNotEmpty()) item(key = "h:specials") { Header("Specials", show.specials.size, specialsOpen) { specialsOpen = !specialsOpen } }
            if (specialsOpen || show.episodes.isEmpty()) {
                items(show.specials, key = { it.key }) { row -> EpisodeItem(row, show, false, calm, hideUnwatched, onPlay, onMenu) }
            }
        }
        if (show.extras.isNotEmpty()) {
            item(key = "h:extras") { Header("Extras", show.extras.size, extrasOpen) { extrasOpen = !extrasOpen } }
            if (extrasOpen) items(show.extras, key = { it.key }) { row -> EpisodeItem(row, show, false, calm, false, onPlay, onMenu) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EpisodeItem(
    row: Library.EpisodeRow,
    show: Library.Show,
    isNext: Boolean,
    calm: Boolean,
    hideUnwatched: Boolean,
    onPlay: (Library.EpisodeRow) -> Unit,
    onMenu: (Library.EpisodeRow) -> Unit,
) {
    Column {
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(onClick = { onPlay(row) }, onLongClick = { onMenu(row) })
                    .heightIn(min = 72.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Next up: a 4 dp gold rule down the leading edge.
                Box(Modifier.width(4.dp).height(72.dp).background(if (isNext) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.width(if (calm) 80.dp else 112.dp).padding(vertical = 8.dp)) {
                    TitleTile(
                        show.title, Modifier.fillMaxWidth(), aspect = 16f / 9f, showName = false,
                        frame = rememberFrame(row.entry),
                        hidden = hideUnwatched && !row.watched && !row.inProgress,
                    )
                    val st = row.state
                    if (row.inProgress && st != null && st.dur > 0) {
                        Box(Modifier.fillMaxWidth().height(3.dp).background(MaterialTheme.colorScheme.outlineVariant)) {
                            Box(Modifier.fillMaxWidth((st.pos.toFloat() / st.dur).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        row.title,
                        // S01E10 in mono like every code; a special's or extra's name reads better in the text face.
                        style = if (row.kind == Shelf.Kind.EPISODE || row.title == row.label.item) TempusType.label else MaterialTheme.typography.bodyLarge,
                        color = if (row.watched) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(statusLine(row), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (row.watched) Icon(Icons.Rounded.Check, "Watched", Modifier.padding(end = 16.dp), tint = MaterialTheme.colorScheme.tertiary)
                else Spacer(Modifier.width(16.dp))
            }
            Hairline(inset = 16.dp)
    }
}

// ------------------------------------------------------------------ text

private fun clock(ms: Long) = SessionListener.clock(ms)

private fun labelText(row: Library.EpisodeRow) =
    row.label.let { if (it.season >= 0) "${displayName(it.group)} ${it.item}" else it.item }

/** "Shameless Us" -> "Shameless US": trailing two-letter country tokens read as codes. */
private val SMALL_WORDS = setOf("a", "an", "and", "as", "at", "by", "for", "in", "no", "of", "on", "or", "the", "to", "with")

private fun displayName(title: String): String =
    title.split(" · ").joinToString(" · ") { part -> spellings[part] ?: smoothName(part) }

private fun smoothName(title: String): String =
    title.split(' ').mapIndexed { i, w -> if (i > 0 && w.lowercase() in SMALL_WORDS) w.lowercase() else w }.joinToString(" ")
        .replace(Regex("""\s(Us|Uk|Au|Nz|Ca|Jp|Kr)$""")) { m -> " " + m.groupValues[1].uppercase() }

/**
 * Show names as the files spell them ("Clayton's Farm"), for names rebuilt from a key ("Clayton S Farm").
 * Display only: grouping, favourites and history keep using the key's form.
 */
@Volatile private var spellings: Map<String, String> = emptyMap()

private fun learnSpellings(shows: List<Library.Show>) {
    val out = HashMap<String, String>()
    for (s in shows) for (row in s.episodes + s.specials) {
        val spelled = dev.tempus.core.EpisodeKeys.showTitle(row.entry.name) ?: continue
        val fromKey = dev.tempus.core.EpisodeKeys.normalise(spelled).split('-').filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(java.util.Locale.ROOT) } }
        if (fromKey != spelled) out.putIfAbsent(fromKey, spelled)
    }
    spellings = out
}

/** "Next: S01E10 · 18:33 of 23:49 on pc, today 21:14", timecodes in mono. */
private fun nextLine(row: Library.EpisodeRow): AnnotatedString = buildAnnotatedString {
    val mono = SpanStyle(fontFamily = Mono, fontWeight = FontWeight.Medium)
    append("Next: ")
    withStyle(mono) { append(row.label.item) }
    val s = row.state
    if (row.inProgress && s != null) {
        append(" · ")
        withStyle(mono) { append(clock(s.pos)) }
        if (s.dur > 0) {
            append(" of ")
            withStyle(mono) { append(clock(s.dur)) }
        }
        append(" on ${s.device}, ${whenText(s.ts)}")
    }
}

/** What a screen reader says for a card. */
private fun describe(show: Library.Show): String {
    val next = show.nextUp
    val base = "${displayName(show.title)}. ${show.watchedCount} of ${show.episodes.size} watched."
    val s = next?.state
    return when {
        next == null -> "$base All watched."
        next.inProgress && s != null ->
            "$base Next: ${spoken(next.label)}, ${spokenTime(s.pos)} of ${spokenTime(s.dur)}, on ${s.device}, ${whenText(s.ts)}."
        else -> "$base Next: ${spoken(next.label)}."
    }
}

private fun spoken(l: EpisodeLabel) = if (l.season >= 0) "season ${l.season} episode ${l.episode}" else l.item

private fun spokenTime(ms: Long): String {
    val m = ms / 60_000
    val s = ms / 1000 % 60
    return if (m > 0) "$m minutes $s" else "$s seconds"
}

private fun statusLine(row: Library.EpisodeRow): String {
    val s = row.state ?: return "Not started"
    val where = "on ${s.device}, ${whenText(s.ts)}"
    return when {
        s.watched -> "Watched $where"
        s.dur > 0 -> "${clock(s.pos)} of ${clock(s.dur)} $where"
        else -> "${clock(s.pos)} $where"
    }
}

internal fun whenText(ts: Instant): String {
    val zone = ZoneId.systemDefault()
    val day = ts.atZone(zone).toLocalDate()
    val today = java.time.LocalDate.now(zone)
    val time = ts.atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
    return when (ChronoUnit.DAYS.between(day, today)) {
        0L -> "today at $time"
        1L -> "yesterday at $time"
        else -> ts.atZone(zone).format(DateTimeFormatter.ofPattern("d MMM"))
    }
}

// ------------------------------------------------------------------ actions

private fun loadShows(context: Context): List<Library.Show> {
    val library = LibraryStore.current(context) // first, so its key moves apply to the merge
    LibraryStore.carryOver(context)
    val folder = ProgressFolders.current(context)
    val merged = folder?.let { runCatching { it.loadMerged() }.getOrDefault(emptyMap()) }.orEmpty()
    val keys = folder?.let { runCatching { it.keyMap() }.getOrNull() } ?: dev.tempus.core.KeyMap(moves = library.moves)
    return library.shows(merged, AppPrefs(context).placements, keys)
}

/** Open in VLC as its own app (PiP and recents behave). The tracker takes it from there. */
private fun play(context: Context, row: Library.EpisodeRow) {
    val prefs = AppPrefs(context)
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setPackage(VlcSession.VLC_PACKAGE)
        setDataAndType(Uri.parse(row.entry.uri), "video/*")
        putExtra("title", row.entry.name)
        // Start in the right place straight away, so there's no visible double jump.
        // Another cut of it (a length 10% off the saved one): no jump here, the tracker asks first.
        if (prefs.resumeMode == dev.tempus.core.SessionTracker.ResumeMode.JUMP && WatchRules.shouldResume(row.state) &&
            !WatchRules.differentCut(row.state!!.dur, row.entry.durMs?.takeIf { it > 0 } ?: LibraryStore.length(context, Uri.parse(row.entry.uri)) ?: 0L)) {
            putExtra("position", (row.state!!.pos - prefs.rewindSeconds * 1000L).coerceAtLeast(0))
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // A player VLC still has open (a film left paused) would otherwise take the request and keep
        // playing what it had. A fresh task makes it open this file.
        if (!prefs.returnToTempus) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        // Experiment: a task of its own holding only the player. When it closes, Android goes back
        // to the task underneath (Signum) instead of VLC's library.
        if (prefs.returnToTempus) addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }
    // VLC's background player keeps a paused film loaded for hours and lets it take over a new request
    // (it even shows the new name on it). Stop it first, give VLC a moment to let go, then open the episode.
    val loaded = VlcSession.controller(context)
    // Its length tells the tracker whether VLC really switched (spec "Resume rule", wrong video).
    val loadedDur = runCatching { loaded?.metadata?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) }
        .getOrNull()?.takeIf { it > 0 }
    TrackerHub.setLaunchHint(row.entry, loadedDur)
    fun open() = try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        TrackerHub.log(context, "couldn't open VLC: is VLC for Android installed?")
    }
    if (loaded == null) open()
    else {
        val was = loaded.metadata?.getText(android.media.MediaMetadata.METADATA_KEY_TITLE)
        runCatching { loaded.transportControls.stop() }
        TrackerHub.log(context, "stopped \"$was\" in VLC before opening ${row.entry.name}")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ open() }, 700)
    }
}

/** A show's menu: every counted video flipped at once, skipping the ones already that way. */
private fun markAll(context: Context, name: String, rows: List<Library.EpisodeRow>, watched: Boolean) {
    val todo = rows.filter { it.watched != watched || (!watched && it.inProgress) }
    todo.forEach { mark(context, it, watched, quiet = true) }
    TrackerHub.log(context, "marked ${todo.size} of $name as ${if (watched) "watched" else "not watched"}")
}

/** "Same show as…" (spec "Joined shows"); an empty [target] separates them again. */
private fun join(context: Context, show: String, target: String) {
    val folder = ProgressFolders.current(context) ?: return
    runCatching { folder.append(dev.tempus.core.KeyMap.join(show, target, AppPrefs(context).deviceId, Instant.now())) }
        .onSuccess { TrackerHub.log(context, if (target.isEmpty()) "separated $show again" else "joined $show into $target") }
        .onFailure { TrackerHub.log(context, "couldn't save the join: $it") }
}

/** One "forget" line per key (spec "Forgetting"); every device drops the older history. */
private fun forget(context: Context, name: String, rows: List<Library.EpisodeRow>) {
    val folder = ProgressFolders.current(context) ?: return
    val device = AppPrefs(context).deviceId
    val now = Instant.now()
    runCatching { rows.forEach { folder.append(ProgressRecord.forget(it.key, device, now)) } }
        .onSuccess { TrackerHub.log(context, "forgot $name (${rows.size} ${if (rows.size == 1) "video" else "videos"})") }
        .onFailure { TrackerHub.log(context, "couldn't forget $name: $it") }
}

/** Long-press: a record from this phone flipping the watched flag (spec: unwatch starts over). */
private fun mark(context: Context, row: Library.EpisodeRow, watched: Boolean, quiet: Boolean = false) {
    val prefs = AppPrefs(context)
    val folder = ProgressFolders.current(context) ?: return
    val s = row.state
    val record = ProgressRecord(
        row.key,
        if (watched) s?.pos ?: 0 else 0,
        s?.dur ?: 0,
        watched,
        Instant.now(),
        prefs.deviceId,
        row.entry.hash, row.entry.size, row.entry.name,
    )
    runCatching { folder.append(record) }
        .onSuccess { if (!quiet) TrackerHub.log(context, "marked ${labelText(row)} as ${if (watched) "watched" else "not watched"}") }
        .onFailure { TrackerHub.log(context, "couldn't save the mark: $it") }
}

// ------------------------------------------------------------------ artwork

/** "Looking up artwork, 4 of 13", then what was found and what wasn't, with a way to fix the misses. */
/** Artwork was switched on or off from another device: said once. */
@Composable
private fun SharedArtBanner() {
    val note by Art.sharedNotice.collectAsState()
    val text = note ?: return
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { Art.dismissSharedNotice() }) { Text("OK") }
        }
    }
}

/** A newer release is out: where to get it, or "Later" until the one after. */
@Composable
private fun UpdateBanner() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val r by Updates.available.collectAsState()
    val progress by Updates.progress.collectAsState()
    val release = r ?: return
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Version ${release.version} is out.", style = MaterialTheme.typography.bodyMedium)
            progress?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    (ctx as? MainActivity)?.updateNow(release) ?: ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.url)))
                }) { Text(if (release.canInstall) "Update now" else "Get it") }
                TextButton(onClick = { Updates.later(ctx) }) { Text("Later") }
            }
        }
    }
}

/**
 * Artwork lookups found two of the user's shows to be one entry in a database (spec "Joined
 * shows"): suggest joining them. Only ever a suggestion; "They're different" keeps it quiet.
 */
@Composable
private fun SameShowBanner(all: List<Library.Show>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { AppPrefs(ctx) }
    if (!prefs.fetchArt) return
    val artVersion by Art.version.collectAsState()
    val scope = rememberCoroutineScope()
    val bases = remember(all) { all.map { it.title.substringBefore(" · ") }.filter { it != EpisodeLabel.OTHER_GROUP }.distinct() }
    val group = remember(artVersion, bases) { Art.sameShows(ctx, bases).firstOrNull() } ?: return
    fun showsOf(title: String) = all.filter { it.title.substringBefore(" · ") == title }
    fun slugOf(title: String) = showsOf(title).flatMap { it.all }.firstNotNullOfOrNull { dev.tempus.core.KeyMap.showOf(it.key) }
    // The one with the most videos keeps its name.
    val target = group.maxBy { t -> showsOf(t).sumOf { it.all.size } }
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(group.joinToString(" and ") { "\"${displayName(it)}\"" } + " look like the same show.", style = MaterialTheme.typography.bodyMedium)
            Text(
                "Join them and their history counts as one, under \"${displayName(target)}\", on all your devices.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val to = slugOf(target) ?: return@TextButton
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            group.filter { it != target }.mapNotNull(::slugOf).filter { it != to }.forEach { join(ctx, it, to) }
                        }
                        TrackerHub.progressChanged()
                    }
                }) { Text("Join them") }
                TextButton(onClick = { Art.notSame(ctx, group) }) { Text("They're different") }
            }
        }
    }
}

@Composable
internal fun ArtBanner() {
    val run by Art.run.collectAsState()
    val r = run ?: return
    var fixList by remember { mutableStateOf(false) }
    var fixing by remember { mutableStateOf<String?>(null) }
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                r.waitingForWifi -> Text("Artwork waits for Wi-Fi. It's looked up as soon as you're on one.", style = MaterialTheme.typography.bodyMedium)
                r.running -> {
                    Text("Looking up artwork, ${r.done + 1} of ${r.total}", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { (r.done.toFloat() / r.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    r.current?.let { Text(displayName(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                else -> {
                    Text(
                        if (r.found.size == r.total) "Found artwork for all ${r.total} shows."
                        else "Found artwork for ${r.found.size} of ${r.total} shows.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (r.missing.isNotEmpty()) {
                        Text(
                            "Not found: " + r.missing.joinToString(", ") { displayName(it) } + ". Those keep a frame from your videos.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (!r.running) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (r.missing.isNotEmpty()) TextButton(onClick = { fixList = true }) { Text("Fix these") }
                    TextButton(onClick = { Art.dismissRun() }) { Text("OK") }
                }
            }
        }
    }
    if (fixList) {
        AlertDialog(
            onDismissRequest = { fixList = false },
            title = { Text("Shows without artwork") },
            text = {
                Column {
                    for (s in r.missing) {
                        Text(
                            displayName(s),
                            Modifier.fillMaxWidth().clickable { fixing = s; fixList = false }.padding(vertical = 12.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { fixList = false }) { Text("Close") } },
        )
    }
    fixing?.let { ArtworkDialog(it) { fixing = null } }
}

/**
 * Everything about one show's artwork: where it came from, search under another name,
 * use your own picture, use a frame, or look it up again.
 */
@Composable
internal fun ArtworkDialog(show: String, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val v by Art.version.collectAsState()
    val status = remember(v) { Art.status(ctx, show) }
    val source = remember(v) { Art.source(ctx, show) }
    var name by remember { mutableStateOf(Art.alias(ctx, show) ?: "") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { Art.useOwnImage(ctx, show, uri) }
                note = if (ok) "Using your picture." else "That picture couldn't be read."
            }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Artwork for ${displayName(show)}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    when (status) {
                        Art.Status.FOUND -> if (source == Art.OWN) "Using your own picture." else "Found on ${source ?: "the web"}."
                        Art.Status.OFF -> "Using a frame from your videos."
                        Art.Status.MISSING -> "Nothing found under this name."
                        Art.Status.WAITING -> if (Art.networkAllowed(ctx)) "Not looked up yet." else "Waiting for Wi-Fi."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("Search with another name") },
                    placeholder = { Text("e.g. its English title") },
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(shape = MaterialTheme.shapes.small, enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { Art.searchAs(ctx, show, name) }
                        note = if (ok) "Found it." else "Still nothing under that name."
                        busy = false
                    }
                }) { Text(if (busy) "Searching…" else if (name.isBlank()) "Look it up again" else "Search") }
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = {
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text("Choose a picture from my ${ctx.deviceWord()}") }
                OutlinedButton(shape = MaterialTheme.shapes.small, onClick = { Art.setOff(ctx, show, status != Art.Status.OFF) }) {
                    Text(if (status == Art.Status.OFF) "Use artwork again" else "Use a frame instead")
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Done") } },
    )
}

/** Which show this is in [all]: its title, plus "#2", "#3"... when shows above it have the same title. */
private fun showId(all: List<Library.Show>, show: Library.Show): String {
    val i = all.indexOfFirst { it == show }
    if (i < 0) return show.title
    val n = all.take(i).count { it.title == show.title }
    return if (n == 0) show.title else "${show.title}#${n + 1}"
}

/** The show [showId] named, or the first with that title (a remembered id from before a rescan). */
private fun findShow(all: List<Library.Show>, id: String?): Library.Show? {
    if (id == null) return null
    all.firstOrNull { it.title == id }?.let { return it }
    val m = Regex("""^(.*)#([0-9]+)$""").matchEntire(id) ?: return null
    return all.filter { it.title == m.groupValues[1] }.getOrNull(m.groupValues[2].toInt() - 1)
        ?: all.firstOrNull { it.title == m.groupValues[1] }
}

private fun headingOf(row: Library.EpisodeRow) = when (row.kind) {
    Shelf.Kind.FILM -> "Films"
    Shelf.Kind.SPECIAL -> "Specials"
    else -> ""
}

/**
 * A show page's tabs, like the PC's chips: each season or series with its own films and specials below its
 * episodes, a tab per folder of only films, then the other specials and films, then Extras.
 */
internal class ShowTabs(private val show: Library.Show, private val sectioned: Boolean) {
    private val sections = show.episodes.map { it.section }.distinct()
    fun episodeTab(section: String) = if (sectioned) section.ifEmpty { "Episodes" } else "Episodes"
    private val sideTabs = show.specials.associate { row ->
        val t = Shelf.sideTab(show, row)
        row.key to when {
            t.isEmpty() -> ""
            t in sections -> episodeTab(t)
            else -> t
        }
    }
    private val general = show.specials.filter { sideTabs[it.key].isNullOrEmpty() }
    private val generalName = if (general.isNotEmpty() && general.all { it.kind == Shelf.Kind.FILM }) "Films" else "Specials"
    val tabs: List<String> = buildList {
        if (sectioned) addAll(sections.map(::episodeTab))
        else if (show.episodes.isNotEmpty() && (show.specials.isNotEmpty() || show.extras.isNotEmpty())) add("Episodes")
        addAll(sideTabs.values.filter { it.isNotEmpty() && it !in this }.distinct())
        if (general.isNotEmpty()) add(generalName)
        if (show.extras.isNotEmpty()) add("Extras")
    }
    fun rowsOf(tab: String): List<Library.EpisodeRow> = when {
        tab == "Extras" -> show.extras
        tab == generalName && general.isNotEmpty() -> general
        else -> show.episodes.filter { episodeTab(it.section) == tab } + show.specials.filter { sideTabs[it.key] == tab }
    }
}
