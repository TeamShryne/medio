package com.teamshryne.medio.ui.screens

import android.webkit.CookieManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.teamshryne.medio.core.cache.SyncRepository
import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.*
import com.teamshryne.medio.core.session.MedioSession
import com.teamshryne.medio.ui.components.*
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthState @Inject constructor(private val prefs: AppPrefs, private val session: MedioSession) {
    val loggedIn: kotlinx.coroutines.flow.Flow<Boolean> =
        prefs.cookieHeader.map { it.isNotBlank() }

    suspend fun loginWithCookie(cookie: String) {
        session.setCookieHeader(cookie)
        session.backupCookie(cookie)
        prefs.put("auth_cookie", cookie)
        runCatching { session.bootstrap() }
        session.visitorData().takeIf { it.isNotBlank() }?.let { prefs.put("visitor_data", it) }
    }

    suspend fun loginWithCookiesText(text: String) {
        session.setCookiesText(text)
        // Re-derive the header the Go side stored by reading prefs is not
        // available; persist the raw text — CookieAuth accepts either.
        session.backupCookie(text)
        prefs.put("auth_cookie", text)
    }

    suspend fun logout() {
        session.logout()
        session.clearCookieBackup()
        prefs.put("auth_cookie", "")
        prefs.put("visitor_data", "")
    }
}

private val LIBRARY_SECTIONS = listOf(
    "playlists" to "Playlists",
    "songs" to "Liked songs",
    "albums" to "Liked albums",
    "artists" to "Library artists",
    "subscriptions" to "Subscriptions",
    "history" to "History",
    "landing" to "Overview",
    "uploads-songs" to "Uploads · songs",
    "uploads-albums" to "Uploads · albums",
    "downloads" to "Downloads",
)

@Composable
fun LibraryScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val syncSettings by vm.prefs().sync.collectAsState(initial = SyncSettings())
    val cookie by vm.prefs().cookieHeader.collectAsState(initial = "")
    val loggedIn = cookie.isNotBlank()
    var section by remember { mutableStateOf("playlists") }
    var loginPrompt by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize()) {
        Text("Your library", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp))
        if (!loggedIn) {
            Card(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Key, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Connect your account", style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Sign in to sync liked songs, playlists and history. Or keep a fully local library on this device — it stays yours either way.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { nav.navigate("login") }, modifier = Modifier.fillMaxWidth()) {
                        Text("Connect with browser sign-in")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // On-this-device library (local likes + local playlists + downloads entry)
        LocalLibraryBlock(nav, actions, settings, dl)
        HorizontalDivider()
        ScrollableTabRow(selectedTabIndex = LIBRARY_SECTIONS.indexOfFirst { it.first == section }.coerceAtLeast(0)) {
            LIBRARY_SECTIONS.forEachIndexed { i, (key, label) ->
                Tab(selected = section == key, onClick = { section = key }, text = { Text(label) })
            }
        }

        val key = "library:$section"
        val state by vm.state<LibraryPage>(key).collectAsState()
        LaunchedEffect(key) {
            vm.load(key, "library", LibraryPage.serializer()) { vm.session().library(section) }
        }
        var refreshing by remember { mutableStateOf(false) }

        if (!loggedIn) {
            Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(40.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("This section needs your YouTube Music login.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { nav.navigate("login") }) { Text("Connect account") }
                }
            }
        } else {

        PullRefreshContainer(refreshing, {
            refreshing = true
            vm.load(key, "library", LibraryPage.serializer(), force = true) { vm.session().library(section) }
            refreshing = false
        }) {
            StateBody(state, onRetry = {
                vm.load(key, "library", LibraryPage.serializer(), force = true) { vm.session().library(section) }
            }) {
                val lib = (state as UiState.Content<LibraryPage>).data
                var menuItem by remember { mutableStateOf<Item?>(null) }
                val sel = remember { mutableStateMapOf<String, Boolean>() }
                var selecting by remember { mutableStateOf(false) }
                LazyColumn(Modifier.fillMaxSize()) {
                    if (section == "playlists") {
                        item {
                            var newName by remember { mutableStateOf("") }
                            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") }, modifier = Modifier.weight(1f), singleLine = true)
                                Spacer(Modifier.width(8.dp))
                                Button(onClick = {
                                    if (newName.isBlank()) return@Button
                                    scope.launch {
                                        runCatching { actions.createLocalPlaylist(newName.trim()) }
                                        newName = ""
                                        vm.load(key, "library", LibraryPage.serializer(), force = true) { vm.session().library(section) }
                                    }
                                }) { Text("Create") }
                            }
                        }
                    }
                    items(lib.Items) { item ->
                        ItemRow(item, settings, onClick = { itemRoute(item)?.let { nav.navigate(it) } },
                            onMenu = { menuItem = item },
                            selectable = section == "songs" && item.VideoID.isNotBlank(),
                            selectionMode = selecting,
                            onLongClick = { selecting = true; sel[item.VideoID] = true },
                            selected = sel[item.VideoID] == true,
                            onToggleSelect = { if (sel[item.VideoID] == true) sel.remove(item.VideoID) else sel[item.VideoID] = true })
                    }
                    if (lib.Items.isEmpty()) {
                        item { Text("Nothing here yet.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    item { BulkAddBar(count = sel.size, videoIds = sel.keys.toList(), onClear = { sel.clear(); selecting = false }) }
                }
                menuItem?.let { ItemMenuSheet(it, actions, nav, settings, dl) { menuItem = null } }
            }
        }
    }
        }
}
@Composable
private fun LocalLibraryBlock(nav: NavController, actions: LibraryActions, settings: ImageSettings, dl: DownloadSettings) {
    val db = rememberDb()
    val liked by db.likedDao().observeAll().collectAsState(initial = emptyList())
    val playlists by db.playlistDao().observeAll().collectAsState(initial = emptyList())
    val downloadsCount by db.downloadDao().observeAll().collectAsState(initial = emptyList())
    val pendingLikes = liked.count { it.pendingSync }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text("On this device", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (liked.isNotEmpty()) {
            ListItem(
                headlineContent = { Text("Liked songs (local)") },
                supportingContent = { Text("${liked.size} songs" + if (pendingLikes > 0) " · $pendingLikes not yet synced" else "") },
                leadingContent = { Icon(Icons.Filled.Favorite, null, tint = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable { nav.navigate("localPlaylist/__liked__") },
            )
        }
        playlists.take(5).forEach { p ->
            ListItem(
                headlineContent = { Text(p.name) },
                supportingContent = { Text(if (p.remoteId != null) "Synced" else "Local only") },
                leadingContent = { Icon(Icons.Outlined.QueueMusic, null) },
                modifier = Modifier.clickable { nav.navigate("localPlaylist/${p.id}") },
            )
        }
        ListItem(
            headlineContent = { Text("Downloads") },
            supportingContent = { Text("${downloadsCount.count { it.status == DL_DONE }} downloaded") },
            leadingContent = { Icon(Icons.Outlined.Download, null) },
            modifier = Modifier.clickable { nav.navigate("downloads") },
        )
    }
}

@Composable
private fun rememberDb(): AppDatabase {
    val context = LocalContext.current
    val entry = remember {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, com.teamshryne.medio.di.AppEntryPoint::class.java
        )
    }
    return entry.database()
}

@Composable
fun LocalPlaylistScreen(playlistId: String, nav: NavController, actions: LibraryActions) {
    val db = rememberDb()
    val settingsVm: ScreenVM = hiltViewModel()
    val settings by settingsVm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by settingsVm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tracks by remember { mutableStateOf<List<PlaylistTrackEntity>>(emptyList()) }
    var title by remember { mutableStateOf("Liked songs (local)") }
    var deleteArmed by remember { mutableStateOf(false) }

    LaunchedEffect(playlistId) {
        if (playlistId == "__liked__") {
            title = "Liked songs (local)"
            tracks = db.likedDao().all().map {
                PlaylistTrackEntity(playlistId = playlistId, videoId = it.videoId, title = it.title, artist = it.artist,
                    durationText = it.durationText, thumbUrl = it.thumbUrl, position = 0)
            }
        } else {
            val p = db.playlistDao().byId(playlistId)
            title = p?.name ?: "Playlist"
            tracks = db.playlistDao().tracks(playlistId)
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1)
            if (playlistId != "__liked__") {
                IconButton(onClick = {
                    if (!deleteArmed) { deleteArmed = true }
                    else scope.launch { runCatching { actions.deleteLocalPlaylist(playlistId) }; nav.popBackStack() }
                }) { Icon(Icons.Outlined.Delete, if (deleteArmed) "Tap again to delete" else "Delete playlist") }
            }
            if (tracks.isNotEmpty()) {
                IconButton(onClick = {
                    scope.launch {
                        actions.playList(context, tracks.map { it.toItem() }, 0)
                    }
                }) { Icon(Icons.Filled.PlayArrow, "Play all") }
            }
        }
        if (deleteArmed) Text("Tap delete again to confirm.", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(tracks) { t ->
                val item = t.toItem()
                var menu by remember { mutableStateOf(false) }
                ItemRow(item, settings, onClick = {
                    scope.launch { actions.playList(context, tracks.map { it.toItem() }, tracks.indexOf(t)) }
                }, onMenu = { menu = true })
                if (menu) ItemMenuSheet(item, actions, nav, settings, dl) { menu = false }
            }
            if (tracks.isEmpty()) item { Text("No songs yet. Like songs or add tracks from any list.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

private fun PlaylistTrackEntity.toItem(): Item = Item(
    Category = Cat.SONG, Title = title, VideoID = videoId,
    Artists = artist.split(", ").filter { it.isNotBlank() }.map { Ref(Name = it) },
    Duration = durationText, SetVideoID = setVideoId,
    Thumbnails = thumbUrl.takeIf { it.isNotBlank() }?.let { listOf(Thumb(URL = it, Width = 120, Height = 120)) } ?: emptyList(),
)

@Composable
fun LoginScreen(nav: NavController, sync: SyncRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var cookieHeader by remember { mutableStateOf("") }
    var cookiesText by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pendingLikes by remember { mutableIntStateOf(0) }
    val vm: ScreenVM = hiltViewModel()

    fun afterLogin() {
        scope.launch {
            pendingLikes = runCatching { sync.pendingLikeCount() }.getOrDefault(0)
            // syncAfterLogin without pushing local likes (consent handled below)
            runCatching { sync.syncAfterLogin(pushLocalLikes = false, uploadLocalPlaylists = false) }
            nav.popBackStack()
        }
    }

    Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text("Connect your account", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(10.dp))
        Text(
            "Sign in to sync liked songs, playlists and history with YouTube Music. Or keep everything on this device — local likes and playlists stay available either way.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(18.dp))
        Button(
            onClick = { nav.navigate("weblogin") },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(Icons.Outlined.Public, null)
            Spacer(Modifier.width(8.dp))
            Text("Sign in with browser")
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Opens music.youtube.com in a secure web view and captures the session cookies automatically.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(Modifier.padding(vertical = 18.dp))
        Text("…or paste credentials", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = cookieHeader, onValueChange = { cookieHeader = it },
            label = { Text("Cookie header") },
            placeholder = { Text("SAPISID=…; SID=…; __Secure-3PAPISID=…") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
            minLines = 2,
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = cookiesText, onValueChange = { cookiesText = it },
            label = { Text("cookies.txt contents") },
            placeholder = { Text(".youtube.com  TRUE  /  TRUE  …  SAPISID  …") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
            minLines = 3,
        )
        if (error.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(error, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                busy = true; error = ""
                scope.launch {
                    try {
                        if (cookiesText.isNotBlank()) vm.session().setCookiesText(cookiesText)
                        else vm.session().setCookieHeader(cookieHeader)
                        vm.session().backupCookie(cookiesText.ifBlank { cookieHeader })
                        vm.prefs().put("auth_cookie", cookiesText.ifBlank { cookieHeader })
                        runCatching { vm.session().bootstrap() }
                        vm.session().visitorData().takeIf { it.isNotBlank() }?.let { vm.prefs().put("visitor_data", it) }
                        afterLogin()
                    } catch (e: Throwable) {
                        error = e.message ?: "Login failed — check the cookies include SAPISID."
                    } finally { busy = false }
                }
            },
            enabled = !busy && (cookieHeader.isNotBlank() || cookiesText.isNotBlank()),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Connecting…" else "Connect") }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Shield, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text("Stored only on this device (app-private storage).", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pendingLikes > 0) {
            Spacer(Modifier.height(14.dp))
            Text("You have $pendingLikes local liked songs not yet on YouTube Music.", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { scope.launch { runCatching { sync.pushPendingLikes() }; nav.popBackStack() } }) { Text("Import them") }
                OutlinedButton(onClick = { nav.popBackStack() }) { Text("Keep separate") }
            }
        }
    }
}

@Composable
fun DownloadsScreen(nav: NavController) {
    val vm: DownloadsVM = hiltViewModel()
    val downloads by vm.downloadsFlow.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    LazyColumn(Modifier.fillMaxSize()) {
        item { Text("Downloads", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp)) }
        if (downloads.isEmpty()) {
            item { Text("No downloads yet. Download any song from its ••• menu.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        items(downloads) { d ->
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text(d.title, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(d.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Spacer(Modifier.height(8.dp))
                    when (d.status) {
                        DL_DOWNLOADING, DL_QUEUED -> {
                            val pct = if (d.totalBytes > 0) (d.bytesDownloaded.toFloat() / d.totalBytes).coerceIn(0f, 1f) else null
                            if (pct != null) LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                            else LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text("${d.bytesDownloaded / 1024} KB" + if (d.totalBytes > 0) " / ${d.totalBytes / 1024} KB" else "", style = MaterialTheme.typography.bodySmall)
                        }
                        DL_DONE -> Text("Downloaded", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        DL_FAILED -> Text("Failed: ${d.error}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        else -> Text(d.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        if (d.status == DL_DOWNLOADING) OutlinedButton(onClick = { scope.launch { vm.pause(d.videoId) } }) { Text("Pause") }
                        if (d.status == DL_PAUSED || d.status == DL_FAILED) OutlinedButton(onClick = {
                            scope.launch { vm.resume(d.videoId) }
                        }) { Text("Resume") }
                        OutlinedButton(onClick = { scope.launch { vm.delete(d.videoId) } }) { Text("Delete") }
                    }
                }
            }
        }
    }
}
