package com.teamshryne.medio.ui.components

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.DownloadSettings
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.playback.PlayerHolder
import com.teamshryne.medio.ui.vm.LibraryActions
import kotlinx.coroutines.launch

/**
 * Per-type option sheet. Actions differ where the data differs:
 *  - Song/Video/Episode: play next, add to queue, like, add to playlist,
 *    download, view artist/album/podcast, radio, share.
 *  - Album: play, shuffle (via queue order), save/unsave, add all to
 *    playlist, share.
 *  - Playlist: play, shuffle, save, share (+ delete when owned/local).
 *  - Artist: radio, subscribe, share.
 *  - Podcast: play latest, save show, share.
 *  - Episode: play (episode page handles), download, save (like),
 *    view podcast, share.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemMenuSheet(
    item: Item,
    actions: LibraryActions,
    nav: NavController,
    imageSettings: ImageSettings,
    downloadSettings: DownloadSettings,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPlaylistPicker by remember { mutableStateOf(false) }
    var liked by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val snackbar = remember { mutableStateOf<String?>(null) }

    LaunchedEffect(item.VideoID) {
        if (item.VideoID.isNotBlank()) liked = actions.isLiked(item.VideoID)
    }
    LaunchedEffect(item.BrowseID) {
        if (item.BrowseID.isNotBlank()) saved = actions.isSaved(item.BrowseID)
    }

    fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(send, "Share"))
    }
    fun msg(m: String) { snackbar.value = m }
    fun act(block: suspend () -> Unit) {
        scope.launch {
            busy = true
            runCatching { block() }
                .onFailure { msg(it.message ?: "Failed") }
            busy = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(item.Thumbnails, imageSettings, imageSettings.listWidth, Modifier.size(56.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.Title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(item.subtitleText(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (snackbar.value != null) {
                Text(snackbar.value!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.height(10.dp))

            val isSongLike = item.VideoID.isNotBlank()
            if (isSongLike) {
                MenuRow(Icons.Filled.PlayArrow, "Play") { act { actions.playItem(context, item) }; onDismiss() }
                MenuRow(Icons.Outlined.PlaylistPlay, "Play next") { actions.playNext(item); msg("Will play next") }
                MenuRow(Icons.Outlined.QueueMusic, "Add to queue") { actions.addToQueue(item); msg("Added to queue") }
                MenuRow(
                    if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    if (liked) "Remove like" else "Like",
                ) { act { actions.toggleLike(item); liked = !liked } }
                MenuRow(Icons.Outlined.PlaylistAdd, "Add to playlist") { showPlaylistPicker = true }
                MenuRow(Icons.Outlined.Download, "Download") {
                    act { actions.download(context, item, downloadSettings.wifiOnly, if (downloadSettings.quality == "data_saver") 128 else Int.MAX_VALUE) }
                    msg("Downloading…")
                }
                item.Artists.firstOrNull { it.ID.isNotBlank() }?.let { artist ->
                    MenuRow(Icons.Outlined.Mic, "View artist") { nav.navigate("artist/${artist.ID}"); onDismiss() }
                }
                item.Album?.ID?.takeIf { it.isNotBlank() }?.let { albumId ->
                    MenuRow(Icons.Outlined.Album, "View album") { nav.navigate("album/$albumId"); onDismiss() }
                }
                if (item.Category == Cat.EPISODE || item.BrowseID.startsWith("MPED")) {
                    MenuRow(Icons.Filled.Podcasts, "View podcast episode") {
                        nav.navigate("episode/${item.VideoID.ifBlank { item.BrowseID.removePrefix("MPED") }}"); onDismiss()
                    }
                }
                MenuRow(Icons.Outlined.Radio, "Play radio") { act { actions.playRadio(context, item.VideoID, item.PlaylistID) }; onDismiss() }
            }
            if (item.Category == Cat.ALBUM || item.BrowseID.startsWith("MPRE")) {
                MenuRow(Icons.Filled.PlayArrow, "Play album") { onDismiss(); nav.navigate("album/${item.BrowseID}") }
                MenuRow(Icons.Outlined.Shuffle, "Shuffle album") { onDismiss(); nav.navigate("album/${item.BrowseID}?shuffle=1") }
                MenuRow(
                    if (saved) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks,
                    if (saved) "Remove from library" else "Save to library",
                ) {
                    act {
                        val target = item.PlaylistID.ifBlank { item.BrowseID }
                        actions.toggleSave(item, target)
                        saved = !saved
                    }
                }
            }
            if (item.Category == Cat.PLAYLIST || item.BrowseID.startsWith("VL") || item.BrowseID.startsWith("OLAK")) {
                MenuRow(Icons.Filled.PlayArrow, "Play playlist") { onDismiss(); nav.navigate("playlist/${item.BrowseID}") }
                MenuRow(
                    if (saved) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks,
                    if (saved) "Remove from library" else "Save to library",
                ) {
                    act {
                        actions.toggleSave(item, item.BrowseID.removePrefix("VL"))
                        saved = !saved
                    }
                }
            }
            if (item.Category == Cat.ARTIST || item.BrowseID.startsWith("UC")) {
                MenuRow(Icons.Outlined.Radio, "Play artist radio") { act { actions.playRadio(context, item.BrowseID) } }
                MenuRow(Icons.Outlined.Mic, "View artist") { nav.navigate("artist/${item.BrowseID}"); onDismiss() }
            }
            if (item.Category == Cat.PODCAST || item.BrowseID.startsWith("MPSP")) {
                MenuRow(Icons.Filled.PlayArrow, "Play latest episode") { onDismiss(); nav.navigate("podcast/${item.BrowseID}") }
                MenuRow(
                    if (saved) Icons.Filled.LibraryBooks else Icons.Outlined.LibraryBooks,
                    if (saved) "Remove from library" else "Save show to library",
                ) {
                    act {
                        actions.toggleSave(item, item.BrowseID.removePrefix("MPSP"))
                        saved = !saved
                    }
                }
            }
            MenuRow(Icons.Outlined.Share, "Share") {
                val link = when {
                    item.VideoID.isNotBlank() -> "https://music.youtube.com/watch?v=${item.VideoID}"
                    item.BrowseID.startsWith("MPRE") -> "https://music.youtube.com/browse/${item.BrowseID}"
                    else -> "https://music.youtube.com/browse/${item.BrowseID}"
                }
                share("${item.Title}\n$link")
            }
            if (busy) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Working…", style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }

    if (showPlaylistPicker) {
        PlaylistPickerSheet(
            title = "Add to playlist",
            onDismiss = { showPlaylistPicker = false },
            onPick = { pid ->
                scope.launch {
                    runCatching { actions.addItemsToPlaylist(pid, listOf(item)) }
                        .onSuccess { msg("Added to playlist") }
                        .onFailure { msg(it.message ?: "Failed") }
                }
                showPlaylistPicker = false
            },
            onCreateNew = { name ->
                scope.launch {
                    runCatching {
                        val created = actions.createLocalPlaylist(name)
                        actions.addItemsToPlaylist(created.id, listOf(item))
                    }.onSuccess { msg("Created and added") }.onFailure { msg(it.message ?: "Failed") }
                }
                showPlaylistPicker = false
            },
        )
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    ListItem(
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(label) },
        modifier = Modifier.clickable { onClick() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistPickerSheet(
    title: String,
    onDismiss: () -> Unit,
    onPick: (playlistId: String) -> Unit,
    onCreateNew: ((name: String) -> Unit)? = null,
) {
    val actions = LocalLibraryActions.current
    var playlists by remember { mutableStateOf<List<com.teamshryne.medio.core.db.LocalPlaylistEntity>>(emptyList()) }
    var newName by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        playlists = actions.listPlaylists()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(10.dp))
            playlists.forEach { p ->
                ListItem(
                    headlineContent = { Text(p.name) },
                    supportingContent = { Text(p.origin) },
                    leadingContent = { Icon(Icons.Outlined.QueueMusic, null) },
                    modifier = Modifier.clickable { onPick(p.remoteId ?: p.id) },
                )
            }
            if (playlists.isEmpty()) Text("No playlists yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (onCreateNew != null) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(newName, { newName = it }, label = { Text("New playlist") }, modifier = Modifier.weight(1f), singleLine = true)
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { if (newName.isNotBlank()) onCreateNew(newName.trim()) }, enabled = newName.isNotBlank()) { Text("Create") }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

object LocalLibraryActions {
    // Set by MainActivity composition root; screens read through this
    // to avoid threading the actions object everywhere.
    @Volatile var currentRef: LibraryActions? = null
    val current: LibraryActions
        get() = currentRef ?: error("LibraryActions not initialized")
}

@Composable
fun ChipsRow(chips: List<Chip>, selectedLabel: String?, onPick: (Chip) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        items(chips) { chip ->
            val selected = chip.Selected || chip.Label == selectedLabel
            FilterChip(
                selected = selected,
                onClick = { onPick(chip) },
                label = { Text(chip.Label) },
            )
        }
    }
}

@Composable
fun SectionView(
    section: Section,
    settings: ImageSettings,
    nav: NavController,
    actions: LibraryActions,
    downloadSettings: DownloadSettings,
) {
    var menuItem by remember { mutableStateOf<Item?>(null) }
    Column(Modifier.padding(vertical = 10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(section.Title.ifBlank { section.Renderer }, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            section.ViewAll?.BrowseID?.let { bid ->
                TextButton(onClick = {
                    val q = section.ViewAll.Params?.let { "?params=${java.net.URLEncoder.encode(it, "UTF-8")}" } ?: ""
                    nav.navigate("browse/$bid$q")
                }) { Text("More"); Icon(Icons.Filled.ChevronRight, null, Modifier.size(18.dp)) }
            }
        }
        if (section.Description.isNotBlank()) {
            Text(section.Description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            items(section.Items) { item ->
                ItemCard(item, settings, onClick = { itemRoute(item)?.let { nav.navigate(it) } },
                    onLongClick = { menuItem = item })
            }
        }
    }
    menuItem?.let {
        ItemMenuSheet(it, actions, nav, settings, downloadSettings) { menuItem = null }
    }
}

@Composable
fun MiniPlayer(nav: NavController, settings: ImageSettings) {
    val manager = PlayerHolder.manager
    // Collect unconditionally with fallbacks: early returns after
    // collectAsState corrupt Compose's group stack when the queue
    // flips between empty and non-empty across recompositions.
    val queue by (manager?.queue ?: kotlinx.coroutines.flow.flowOf(emptyList())).collectAsState(initial = emptyList())
    val index by (manager?.currentIndex ?: kotlinx.coroutines.flow.flowOf(-1)).collectAsState(initial = -1)
    val isPlaying by (manager?.isPlaying ?: kotlinx.coroutines.flow.flowOf(false)).collectAsState(initial = false)
    val track = queue.getOrNull(index)
    if (manager != null && track != null) {
        val item = track.toItem()
        Surface(
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
                .clickable { nav.navigate("player") },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(item.Thumbnails, settings, settings.queueWidth, Modifier.size(48.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artists.joinToString(", ") { it.Name }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { manager.skipPrevious() }) { Icon(Icons.Filled.SkipPrevious, "Previous") }
                IconButton(onClick = { manager.togglePlayPause() }) {
                    Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (isPlaying) "Pause" else "Play")
                }
                IconButton(onClick = { manager.skipNext() }) { Icon(Icons.Filled.SkipNext, "Next") }
            }
        }
    }
}
