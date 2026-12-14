package com.teamshryne.medio.ui.components

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import coil.compose.AsyncImage
import com.teamshryne.medio.core.cache.ThumbPicker
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.playback.PlaybackService
import com.teamshryne.medio.playback.PlayerHolder
import com.teamshryne.medio.ui.vm.LibraryActions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Navigation targets per item type (episodes get their own page, like the
// web client: /podcast/<videoId>).
// ---------------------------------------------------------------------------
fun itemRoute(it: Item): String? {
    val epId = when {
        it.BrowseID.startsWith("MPED") -> it.BrowseID.removePrefix("MPED")
        it.Category == Cat.EPISODE && it.VideoID.isNotBlank() -> it.VideoID
        else -> null
    }
    if (epId != null) return "episode/$epId"
    if (it.VideoID.isNotBlank()) return "player"
    val bid = it.BrowseID
    if (bid.isBlank()) return null
    val q = if (it.BrowseParams.isNotBlank()) "?params=${java.net.URLEncoder.encode(it.BrowseParams, "UTF-8")}" else ""
    return when {
        bid.startsWith("MPRE") -> "album/$bid"
        bid.startsWith("MPSP") -> "podcast/$bid"
        bid.startsWith("UC") -> "artist/$bid$q"
        bid.startsWith("VL") || bid.startsWith("OLAK") || bid.startsWith("PL") || bid.startsWith("RD") -> "playlist/$bid"
        else -> "browse/$bid$q"
    }
}

suspend fun awaitManager(timeoutMs: Long = 4000): com.teamshryne.medio.playback.PlayerManager? {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        PlayerHolder.manager?.let { return it }
        delay(100)
    }
    return PlayerHolder.manager
}

fun ensureService(context: Context) {
    try { PlaybackService.start(context) } catch (_: Throwable) {}
}

// ---------------------------------------------------------------------------
// Artwork
// ---------------------------------------------------------------------------
@Composable
fun Artwork(thumbs: List<Thumb>, settings: ImageSettings, slot: Int, modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(10.dp)) {
    val url = remember(thumbs, slot, settings.mode) { ThumbPicker.pick(thumbs, slot, settings) }
    Box(
        modifier.background(MaterialTheme.colorScheme.surfaceVariant)
            .clip(shape)
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url, contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(Icons.Outlined.MusicNote, null, Modifier.align(Alignment.Center), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun ItemArtwork(item: Item, settings: ImageSettings, slot: Int, modifier: Modifier = Modifier) {
    Artwork(item.Thumbnails, settings, slot, modifier)
}

// ---------------------------------------------------------------------------
// Cards + rows
// ---------------------------------------------------------------------------
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemCard(item: Item, settings: ImageSettings, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    Column(
        Modifier.width(168.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(4.dp)
    ) {
        Artwork(item.Thumbnails, settings, settings.cardWidth, Modifier.size(160.dp))
        Spacer(Modifier.height(8.dp))
        Text(item.Title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            item.subtitleText().ifBlank { categoryLabel(item.Category) },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item.Explicit) BadgeChip("E")
            item.Badges.firstOrNull()?.let { BadgeChip(it) }
        }
    }
}

@Composable
fun BadgeChip(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 5.dp, vertical = 1.dp)
    ) { Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

fun categoryLabel(c: Int): String = when (c) {
    Cat.SONG -> "Song"; Cat.VIDEO -> "Video"; Cat.ALBUM -> "Album"; Cat.ARTIST -> "Artist"
    Cat.PLAYLIST -> "Playlist"; Cat.EPISODE -> "Episode"; Cat.PODCAST -> "Podcast"; Cat.PROFILE -> "Profile"
    else -> ""
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ItemRow(
    item: Item,
    settings: ImageSettings,
    onClick: () -> Unit,
    onMenu: (() -> Unit)? = null,
    index: Int? = null,
    selectable: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    isCurrent: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (isCurrent) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f) else Color.Transparent)
            .combinedClickable(onClick = { if (selectionMode) onToggleSelect?.invoke() else onClick() }, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectable && selectionMode) {
            Checkbox(checked = selected, onCheckedChange = { onToggleSelect?.invoke() })
        }
        if (index != null) {
            Box(Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                if (isCurrent) {
                    PlayingBars(color = MaterialTheme.colorScheme.primary)
                } else {
                    Text(item.Rank.ifBlank { item.TrackNumber }.ifBlank { (index + 1).toString() },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(4.dp))
        }
        Artwork(item.Thumbnails, settings, settings.listWidth, Modifier.size(48.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.Title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            Text(item.subtitleText(), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (item.Explicit) BadgeChip("E")
        if (item.Duration.isNotBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(item.Duration, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onMenu != null) {
            IconButton(onClick = onMenu) { Icon(Icons.Outlined.MoreVert, "More options") }
        }
    }
}

@Composable
fun PlayingBars(color: Color) {
    val transition = rememberInfiniteTransition(label = "eq")
    val h0 by transition.animateFloat(0.35f, 1f, infiniteRepeatable(tween(420), RepeatMode.Reverse), label = "b0")
    val h1 by transition.animateFloat(0.35f, 1f, infiniteRepeatable(tween(560, delayMillis = 90), RepeatMode.Reverse), label = "b1")
    val h2 by transition.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700, delayMillis = 180), RepeatMode.Reverse), label = "b2")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.height(14.dp)) {
        listOf(h0, h1, h2).forEach { h ->
            Box(Modifier.width(3.dp).height((14 * h).dp).background(color, RoundedCornerShape(2.dp)))
        }
    }
}

// ---------------------------------------------------------------------------
// Multi-select bulk add-to-playlist (checkboxes on rows -> sticky bar -> picker)
// ---------------------------------------------------------------------------
@Composable
fun rememberSelection(): androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean> =
    remember { mutableStateMapOf() }

@Composable
fun BulkAddBar(count: Int, videoIds: List<String>, onClear: () -> Unit) {
    if (count == 0) return
    val actions = LocalLibraryActions.current
    var open by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp), tonalElevation = 6.dp, shadowElevation = 8.dp) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$count selected", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(12.dp))
                Button(onClick = { open = true }) {
                    Icon(Icons.Outlined.PlaylistAdd, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add to playlist")
                }
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
    }
    if (open) {
        PlaylistPickerSheet(
            title = "Add $count songs to playlist",
            onDismiss = { open = false },
            onPick = { pid ->
                scope.launch {
                    runCatching {
                        actions.addItemsToPlaylistByIds(pid, videoIds)
                    }.onSuccess { msg = "Added $count songs" }.onFailure { msg = it.message ?: "Failed" }
                }
                open = false
                onClear()
            },
        )
    }
    if (msg.isNotBlank()) {
        Text(msg, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    }
}
