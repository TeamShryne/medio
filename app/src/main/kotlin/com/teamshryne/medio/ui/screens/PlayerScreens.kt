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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.playback.PlayerHolder
import com.teamshryne.medio.playback.SleepMode
import com.teamshryne.medio.ui.components.*
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun formatMs(ms: Long): String {
    if (ms < 0) return "0:00"
    val s = ms / 1000
    val m = s / 60
    val sec = s % 60
    return if (m >= 60) "%d:%02d:%02d".format(m / 60, m % 60, sec) else "%d:%02d".format(m, sec)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(nav: NavController, actions: LibraryActions) {
    val vm: PlayerVM = hiltViewModel()
    val screenVm: ScreenVM = hiltViewModel()
    val settings by screenVm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by screenVm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val manager = PlayerHolder.manager
    val queue by (manager?.queue ?: kotlinx.coroutines.flow.flowOf(emptyList())).collectAsState(initial = emptyList())
    val index by (manager?.currentIndex ?: kotlinx.coroutines.flow.flowOf(-1)).collectAsState(initial = -1)
    val isPlaying by (manager?.isPlaying ?: kotlinx.coroutines.flow.flowOf(false)).collectAsState(initial = false)
    val sleepMode by (manager?.sleepMode ?: kotlinx.coroutines.flow.flowOf(SleepMode.OFF)).collectAsState(initial = SleepMode.OFF)
    val sleepDeadline by (manager?.sleepDeadlineMs ?: kotlinx.coroutines.flow.flowOf(0L)).collectAsState(initial = 0L)
    val track = queue.getOrNull(index)
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var tab by remember { mutableStateOf(0) } // 0 queue 1 lyrics 2 related 3 comments
    var showSleep by remember { mutableStateOf(false) }
    val liked by vm.liked.collectAsState()
    var watchPage by remember { mutableStateOf<WatchPage?>(null) }
    val sel = remember { mutableStateMapOf<String, Boolean>() }
    var selecting by remember { mutableStateOf(false) }

    if (manager == null) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text("Nothing playing yet.") }
        return
    }

    LaunchedEffect(track?.videoId) {
        val t = track ?: return@LaunchedEffect
        vm.refreshLiked(t.videoId)
        watchPage = runCatching { screenVm.session().watch(t.videoId, t.playlistId) }.getOrNull()
        watchPage?.LyricsBrowseID?.let { vm.loadLyrics(it) }
        watchPage?.RelatedBrowseID?.let { vm.loadRelated(it) }
        watchPage?.CommentsContinuation?.let { vm.loadComments(it) }
    }
    LaunchedEffect(isPlaying, track?.videoId) {
        while (true) {
            runCatching {
                positionMs = manager.player.currentPosition
                durationMs = manager.player.duration.coerceAtLeast(0)
            }
            delay(400)
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.padding(20.dp)) {
                    track?.let { t ->
                        Artwork(t.thumbnails, settings, settings.playerWidth, Modifier.fillMaxWidth().height(320.dp))
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(t.artists.joinToString(", ") { it.Name }.ifBlank { t.album },
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                        }
                        // Like with proper coroutine (button above is placeholder-safe below)
                        LaunchedEffect(t.videoId) { vm.refreshLiked(t.videoId) }
                    } ?: Text("Nothing playing")
                }
            }
            item {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    val dur = durationMs.takeIf { it > 0 } ?: 1L
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, dur.toFloat()),
                        onValueChange = { manager.seekTo(it.toLong()) },
                        valueRange = 0f..dur.toFloat(),
                    )
                    Row(Modifier.fillMaxWidth()) {
                        Text(formatMs(positionMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.weight(1f))
                        Text("-${formatMs((dur - positionMs).coerceAtLeast(0))}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { val p = manager.player; p.shuffleModeEnabled = !p.shuffleModeEnabled }) {
                            Icon(Icons.Filled.Shuffle, "Shuffle")
                        }
                        IconButton(onClick = { manager.skipPrevious() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.SkipPrevious, "Previous", Modifier.size(36.dp)) }
                        FilledIconButton(
                            onClick = { manager.togglePlayPause() },
                            modifier = Modifier.size(72.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                        ) {
                            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (isPlaying) "Pause" else "Play", Modifier.size(40.dp))
                        }
                        IconButton(onClick = { manager.skipNext() }, modifier = Modifier.size(56.dp)) { Icon(Icons.Filled.SkipNext, "Next", Modifier.size(36.dp)) }
                        IconButton(onClick = {
                            val p = manager.player
                            p.repeatMode = when (p.repeatMode) {
                                androidx.media3.common.Player.REPEAT_MODE_OFF -> androidx.media3.common.Player.REPEAT_MODE_ALL
                                androidx.media3.common.Player.REPEAT_MODE_ALL -> androidx.media3.common.Player.REPEAT_MODE_ONE
                                else -> androidx.media3.common.Player.REPEAT_MODE_OFF
                            }
                        }) { Icon(Icons.Filled.Repeat, "Repeat") }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        TextButton(onClick = { tab = 1 }) { Icon(Icons.Outlined.Lyrics, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Lyrics") }
                        TextButton(onClick = { tab = 0 }) { Icon(Icons.Outlined.QueueMusic, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Queue") }
                        TextButton(onClick = { nav.navigate("settings/eq") }) { Icon(Icons.Outlined.Equalizer, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text("Equalizer") }
                        TextButton(onClick = { showSleep = true }) {
                            Icon(Icons.Outlined.Bedtime, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp))
                            Text(
                                when (sleepMode) {
                                    SleepMode.OFF -> "Sleep"
                                    SleepMode.MINUTES -> formatMs((sleepDeadline - System.currentTimeMillis()).coerceAtLeast(0))
                                    SleepMode.END_OF_TRACK -> "End of track"
                                    SleepMode.END_OF_QUEUE -> "End of queue"
                                }
                            )
                        }
                    }
                    // Like button wired correctly (separate to keep the header row simple)
                    TextButton(onClick = {
                        // handled below via LaunchedEffect-free launch in VM scope
                        vm.likeCurrent()
                    }) {
                        Icon(if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (liked) "Liked" else "Like")
                    }
                }
            }
            item {
                ScrollableTabRow(selectedTabIndex = tab) {
                    listOf("Queue", "Lyrics", "Related", "Comments").forEachIndexed { i, label ->
                        Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                    }
                }
            }
            when (tab) {
                0 -> items(queue) { t ->
                    val item = t.toItem()
                    ItemRow(item, settings, onClick = { manager.seekToIndex(queue.indexOf(t)) },
                        index = queue.indexOf(t), isCurrent = queue.indexOf(t) == index,
                        selectable = true, selectionMode = selecting,
                        selected = sel[t.videoId] == true,
                        onToggleSelect = { if (sel[t.videoId] == true) sel.remove(t.videoId) else sel[t.videoId] = true },
                        onLongClick = { selecting = true; sel[t.videoId] = true })
                }
                1 -> item { LyricsTab(vm) }
                2 -> item {
                    val rel by vm.related.collectAsState()
                    StateBody(rel, onRetry = { watchPage?.RelatedBrowseID?.let { vm.loadRelated(it) } }) {
                        val page = (rel as UiState.Content<Page>).data
                        Column { page.Sections.forEach { SectionView(it, settings, nav, actions, dl) } }
                    }
                }
                3 -> item { CommentsTab(vm, onLoadMore = { watchPage?.CommentsContinuation?.let { vm.loadComments(it) } }) }
                }
                item { BulkAddBar(count = sel.size, videoIds = sel.keys.toList(), onClear = { sel.clear(); selecting = false }) }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showSleep) {
        SleepTimerSheet(
            currentMode = sleepMode,
            deadlineMs = sleepDeadline,
            onDismiss = { showSleep = false },
            onSet = { mode, minutes ->
                manager.setSleep(mode, minutes)
                showSleep = false
            },
        )
    }
}

private fun PlayerVM.viewModelScopeLaunch(block: () -> Unit) { block() }
private fun PlayerVM.likeCurrent() {
    // toggle via VM scope helper (kept tiny to avoid extra imports in screen)
    toggleLikeFromUi()
}

@Composable
private fun LyricsTab(vm: PlayerVM) {
    val state by vm.lyrics.collectAsState()
    when (state) {
        is UiState.Loading -> Box(Modifier.padding(32.dp)) { CircularProgressIndicator() }
        is UiState.Error -> Text(
            "Lyrics unavailable. Log in to YouTube Music and retry.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp),
        )
        is UiState.Content -> {
            val lyrics = (state as UiState.Content<Lyrics>).data
            Column(Modifier.padding(20.dp)) {
                lyrics.Lines.forEach { line ->
                    Text(line, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 3.dp))
                }
                if (lyrics.Lines.isEmpty() && lyrics.Text.isNotBlank()) Text(lyrics.Text)
            }
        }
    }
}

@Composable
private fun CommentsTab(vm: PlayerVM, onLoadMore: () -> Unit) {
    val state by vm.comments.collectAsState()
    var sortToken by remember { mutableStateOf<String?>(null) }
    when (state) {
        is UiState.Loading -> Box(Modifier.padding(32.dp)) { CircularProgressIndicator() }
        is UiState.Error -> Text((state as UiState.Error).message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
        is UiState.Content -> {
            val page = (state as UiState.Content<CommentsPage>).data
            Column(Modifier.padding(16.dp)) {
                if (page.Count.isNotBlank()) Text("${page.Count} Comments", style = MaterialTheme.typography.titleMedium)
                if (page.SortFilters.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 10.dp)) {
                        page.SortFilters.forEach { f ->
                            FilterChip(selected = f.Selected || f.ContinuationToken == sortToken, onClick = {
                                sortToken = f.ContinuationToken
                                vm.loadComments(f.ContinuationToken)
                            }, label = { Text(f.Title) })
                        }
                    }
                }
                page.Comments.forEach { c -> CommentRow(c, vm) }
                if (page.Continuation.isNotBlank()) {
                    Button(onClick = { vm.loadComments(page.Continuation) }, modifier = Modifier.padding(top = 12.dp)) { Text("Load more") }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(c: Comment, vm: PlayerVM) {
    var replies by remember(c.CommentID) { mutableStateOf<List<Comment>?>(null) }
    Column(Modifier.padding(vertical = 8.dp)) {
        Row {
            if (c.Author.Avatar.isNotBlank()) {
                coil.compose.AsyncImage(c.Author.Avatar, null, Modifier.size(36.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("@${c.Author.Name}", style = MaterialTheme.typography.labelLarge)
                    Text(c.PublishedTime, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.Author.IsVerified) BadgeChip("✓")
                    if (c.Author.IsCreator) BadgeChip("Creator")
                }
                Text(c.Content, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (c.LikeCount.isNotBlank()) Text("♥ ${c.LikeCount}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.RepliesContinuation.isNotBlank() && replies == null) {
                        val scope = rememberCoroutineScope()
                        TextButton(onClick = {
                            scope.launch { replies = vm.fetchReplies(c.RepliesContinuation) }
                        }) { Text(if (c.ReplyCount.isNotBlank()) "${c.ReplyCount} replies" else "Replies") }
                    }
                }
                replies?.forEach { r -> CommentRow(r, vm) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepTimerSheet(currentMode: SleepMode, deadlineMs: Long, onDismiss: () -> Unit, onSet: (SleepMode, Int) -> Unit) {
    var remaining by remember { mutableLongStateOf(0L) }
    LaunchedEffect(deadlineMs) {
        while (true) {
            remaining = (deadlineMs - System.currentTimeMillis()).coerceAtLeast(0)
            delay(1000)
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(20.dp)) {
            Text("Sleep timer", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                when (currentMode) {
                    SleepMode.OFF -> "Playback continues until you stop it."
                    SleepMode.MINUTES -> "Pauses in ${formatMs(remaining)} (fades out in the last 30s)."
                    SleepMode.END_OF_TRACK -> "Pauses at the end of this track."
                    SleepMode.END_OF_QUEUE -> "Pauses when the queue ends."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            val presets = listOf(5, 10, 15, 30, 45, 60)
            presets.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 5.dp)) {
                    row.forEach { min ->
                        FilterChip(
                            selected = currentMode == SleepMode.MINUTES,
                            onClick = { onSet(SleepMode.MINUTES, min) },
                            label = { Text("${min} min") },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(selected = currentMode == SleepMode.END_OF_TRACK,
                    onClick = { onSet(SleepMode.END_OF_TRACK, 0) }, label = { Text("End of track") }, modifier = Modifier.weight(1f))
                FilterChip(selected = currentMode == SleepMode.END_OF_QUEUE,
                    onClick = { onSet(SleepMode.END_OF_QUEUE, 0) }, label = { Text("End of queue") }, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Button(onClick = { onSet(SleepMode.OFF, 0) }, modifier = Modifier.fillMaxWidth()) { Text("Turn off") }
            Spacer(Modifier.height(16.dp))
        }
    }
}
