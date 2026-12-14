package com.teamshryne.medio.ui.screens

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.teamshryne.medio.core.cache.ThumbPicker
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.ui.components.*
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ArtistScreen(id: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val state by vm.state<ArtistPage>("artist:$id").collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var following by remember { mutableStateOf(false) }
    LaunchedEffect(id) {
        vm.load("artist:$id", "artist", ArtistPage.serializer()) { vm.session().artist(id) }
    }
    StateBody(state, onRetry = { vm.load("artist:$id", "artist", ArtistPage.serializer(), force = true) { vm.session().artist(id) } }) {
        val ap = (state as UiState.Content<ArtistPage>).data
        var menuItem by remember { mutableStateOf<Item?>(null) }
        val scope2 = rememberCoroutineScope()
        LazyColumn(Modifier.fillMaxSize()) {
            item { PageHeaderView(ap.Page, settings, nav, actions) }
            item {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ap.Header?.ChannelID?.takeIf { it.isNotBlank() }?.let { chId ->
                        OutlinedButton(onClick = {
                            scope2.launch {
                                val name = ap.Header?.Title ?: ""
                                val thumb = ap.Header?.Thumbnails?.maxByOrNull { it.Width }?.URL ?: ""
                                actions.toggleFollow(chId, name, thumb)
                                following = !following
                            }
                        }) {
                            Icon(if (following) Icons.Filled.NotificationsActive else Icons.Outlined.Notifications, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (following) "Following" else "Follow")
                        }
                    }
                    ap.Header?.RadioVideoID?.takeIf { it.isNotBlank() }?.let { vid ->
                        OutlinedButton(onClick = { scope2.launch { actions.playRadio(context, vid) } }) {
                            Icon(Icons.Outlined.Radio, null); Spacer(Modifier.width(6.dp)); Text("Radio")
                        }
                    }
                    com.teamshryne.medio.core.session.MedioSession.discographyID(id).takeIf { it.isNotBlank() }?.let { discId ->
                        TextButton(onClick = { nav.navigate("browse/${discId}") }) { Text("Discography") }
                    }
                }
            }
            if (ap.TopSongs.isNotEmpty()) {
                item { Text("Top songs", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp)) }
                items(ap.TopSongs) { item ->
                    ItemRow(item, settings, onClick = { itemRoute(item)?.let { nav.navigate(it) } },
                        onMenu = { menuItem = item }, index = ap.TopSongs.indexOf(item), isCurrent = false)
                }
            }
            items(ap.Sections.size) { i -> SectionView(ap.Sections[i], settings, nav, actions, dl) }
            if (ap.Description.isNotBlank()) {
                item {
                    Column(Modifier.padding(16.dp)) {
                        Text("About", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(ap.Description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
        menuItem?.let { ItemMenuSheet(it, actions, nav, settings, dl) { menuItem = null } }
    }
}

@Composable
fun DiscographyScreen(kind: String, id: String, shuffle: Boolean, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val key = "$kind:$id"
    val state by vm.state<DiscographyView>(key).collectAsState()
    val sel = remember { mutableStateMapOf<String, Boolean>() }
    var selecting by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var extraTracks by remember { mutableStateOf<List<Item>>(emptyList()) }
    var extraToken by remember { mutableStateOf("") }

    LaunchedEffect(key) {
        if (kind == "album") vm.load(key, "album", DiscographyView.serializer()) { vm.session().album(id) }
        else vm.load(key, "playlist", DiscographyView.serializer()) { vm.session().playlist(id) }
    }
    StateBody(state, onRetry = {
        vm.load(key, kind, DiscographyView.serializer(), force = true) {
            if (kind == "album") vm.session().album(id) else vm.session().playlist(id)
        }
    }) {
        val view = (state as UiState.Content<DiscographyView>).data
        val tracks = view.Tracks + extraTracks
        var menuItem by remember { mutableStateOf<Item?>(null) }
        LaunchedEffect(view.Header?.Saved) { saved = view.Header?.Saved == true }
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f)) {
                item { PageHeaderView(view.Page ?: Page(Header = view.Header), settings, nav, actions) }
                item {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val saveTarget = view.Header?.PlayPlaylistID?.ifBlank { null }
                            ?: id.removePrefix("VL")
                        Button(onClick = {
                            scope.launch {
                                val item = Item(
                                    Category = if (kind == "album") Cat.ALBUM else Cat.PLAYLIST,
                                    Title = view.Header?.Title ?: "",
                                    BrowseID = if (kind == "album") id else id,
                                    PlaylistID = saveTarget,
                                    Thumbnails = view.Header?.Thumbnails ?: emptyList(),
                                )
                                actions.toggleSave(item, saveTarget)
                                saved = !saved
                            }
                        }) {
                            Icon(if (saved) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (saved) "Saved" else "Save to library")
                        }
                        if (tracks.isNotEmpty()) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    ensureService(context)
                                    val mgr = awaitManager() ?: return@launch
                                    val ordered = if (shuffle) tracks.shuffled() else tracks
                                    mgr.playTracks(ordered.map { Track.fromItem(it, id.removePrefix("VL")) }, 0, extraToken, true)
                                }
                            }) { Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Shuffle") }
                        }
                    }
                }
                items(tracks) { item ->
                    ItemRow(item, settings, onClick = {
                        scope.launch { actions.playItem(context, item) }
                    }, onMenu = { menuItem = item }, index = tracks.indexOf(item),
                        selectable = item.VideoID.isNotBlank(), selectionMode = selecting,
                        selected = sel[item.VideoID] == true,
                        onToggleSelect = { if (sel[item.VideoID] == true) sel.remove(item.VideoID) else sel[item.VideoID] = true },
                        onLongClick = { selecting = true; sel[item.VideoID] = true })
                }
                val contToken = extraToken.ifBlank { view.Continuation }
                if (contToken.isNotBlank()) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
                            Button(onClick = {
                                scope.launch {
                                    val p = vm.session().browseNext(contToken)
                                    extraTracks = extraTracks + p.Items
                                    extraToken = p.Continuation
                                }
                            }) { Text("Load more tracks") }
                        }
                    }
                }
                items(view.Sections.size) { i -> SectionView(view.Sections[i], settings, nav, actions, dl) }
                item { Spacer(Modifier.height(24.dp)) }
            }
            BulkAddBar(count = sel.size, videoIds = sel.keys.toList(), onClear = { sel.clear(); selecting = false })
        }
        menuItem?.let { ItemMenuSheet(it, actions, nav, settings, dl) { menuItem = null } }
    }
}

@Composable
fun PodcastShowScreen(id: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val state by vm.state<Page>("podcast:$id").collectAsState()
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(id) { vm.load("podcast:$id", "podcast", Page.serializer()) { vm.session().podcastShow(id) } }
    StateBody(state, onRetry = { vm.load("podcast:$id", "podcast", Page.serializer(), force = true) { vm.session().podcastShow(id) } }) {
        val page = (state as UiState.Content<Page>).data
        LaunchedEffect(page.Header?.Saved) { saved = page.Header?.Saved == true }
        Column(Modifier.fillMaxSize()) {
            LazyColumn {
                item { PageHeaderView(page, settings, nav, actions) }
                item {
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        Button(onClick = {
                            scope.launch {
                                val item = Item(
                                    Category = Cat.PODCAST, Title = page.Header?.Title ?: "",
                                    BrowseID = id, Thumbnails = page.Header?.Thumbnails ?: emptyList(),
                                )
                                actions.toggleSave(item, id.removePrefix("MPSP"))
                                saved = !saved
                            }
                        }) {
                            Icon(if (saved) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (saved) "Saved" else "Save show")
                        }
                    }
                }
                items(page.Sections.size) { i -> SectionView(page.Sections[i], settings, nav, actions, dl) }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun EpisodeScreen(id: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val epId = id.removePrefix("MPED")
    val state by vm.state<EpisodePage>("episode:$epId").collectAsState()
    var liked by remember { mutableStateOf(false) }
    LaunchedEffect(epId) { vm.load("episode:$epId", "episode", EpisodePage.serializer()) { vm.session().episode(epId) } }
    StateBody(state, onRetry = { vm.load("episode:$epId", "episode", EpisodePage.serializer(), force = true) { vm.session().episode(epId) } }) {
        val ep = (state as UiState.Content<EpisodePage>).data
        val h = ep.Header
        LaunchedEffect(ep.VideoID) { liked = actions.isLiked(ep.VideoID) }
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp)) {
                    if (ep.ShowName.isNotBlank() && ep.ShowBrowseID.isNotBlank()) {
                        TextButton(onClick = { nav.navigate("podcast/${ep.ShowBrowseID}") }) {
                            Icon(Icons.Filled.Podcasts, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(ep.ShowName.uppercase())
                        }
                    }
                    h?.Thumbnails?.let { thumbs ->
                        Artwork(thumbs, settings, settings.heroWidth, Modifier.fillMaxWidth().height(220.dp))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(h?.Title ?: "", style = MaterialTheme.typography.headlineSmall)
                    val meta = listOf(ep.Subtitle, ep.DurationText).filter { it.isNotBlank() }.joinToString(" • ")
                    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                    if (ep.ProgressPct > 0) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { (ep.ProgressPct / 100f).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("${ep.ProgressPct.toInt()}% played", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = {
                            scope.launch {
                                ensureService(context)
                                val mgr = awaitManager() ?: return@launch
                                val track = Track(videoId = ep.VideoID, title = h?.Title ?: "", thumbnails = h?.Thumbnails ?: emptyList(),
                                    playlistId = ep.ShowPlaylistID, category = Cat.EPISODE)
                                mgr.playTracks(listOf(track), 0, "", true)
                            }
                        }) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Play episode") }
                        OutlinedButton(onClick = {
                            scope.launch {
                                val item = Item(Category = Cat.EPISODE, Title = h?.Title ?: "", VideoID = ep.VideoID,
                                    BrowseID = ep.BrowseID, Thumbnails = h?.Thumbnails ?: emptyList())
                                actions.toggleLike(item)
                                liked = !liked
                            }
                        }) {
                            Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (liked) "Liked" else "Like")
                        }
                        OutlinedButton(onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "https://music.youtube.com/podcast/${ep.VideoID}")
                            }
                            context.startActivity(android.content.Intent.createChooser(send, "Share episode"))
                        }) { Icon(Icons.Outlined.Share, null) }
                    }
                }
            }
            if (ep.Chapters.isNotEmpty()) {
                item { Text("Chapters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                items(ep.Chapters) { ch ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            scope.launch {
                                ensureService(context)
                                val mgr = awaitManager() ?: return@launch
                                val track = Track(videoId = ep.VideoID, title = h?.Title ?: "", playlistId = ep.ShowPlaylistID, category = Cat.EPISODE)
                                mgr.playTracks(listOf(track), 0, "", true)
                                delay(600)
                                mgr.seekTo(ch.Seconds * 1000)
                            }
                        }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(ch.TimeText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(64.dp))
                        Text(ch.Title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (ep.Description.isNotBlank()) {
                item {
                    Column(Modifier.padding(16.dp)) {
                        Text("Description", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(ep.Description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun BrowseScreen(browseId: String, params: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val key = "browse:$browseId:$params"
    val state by vm.state<Page>(key).collectAsState()
    LaunchedEffect(key) { vm.load(key, "browse", Page.serializer()) { vm.session().browse(browseId, params) } }
    StateBody(state, onRetry = { vm.load(key, "browse", Page.serializer(), force = true) { vm.session().browse(browseId, params) } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}

@Composable
fun ChannelScreen(id: String, params: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val key = "channel:$id:$params"
    val state by vm.state<Page>(key).collectAsState()
    LaunchedEffect(key) { vm.load(key, "artist", Page.serializer()) { vm.session().channel(id, params) } }
    StateBody(state, onRetry = { vm.load(key, "artist", Page.serializer(), force = true) { vm.session().channel(id, params) } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}
