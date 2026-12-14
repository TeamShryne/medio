package com.teamshryne.medio.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.ui.components.*
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.launch

@Composable
fun StateBody(state: UiState<*>, onRetry: () -> Unit, content: @Composable () -> Unit) {
    when (state) {
        is UiState.Loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        is UiState.Error -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Outlined.CloudOff, null, Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            Text(state.message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onRetry) { Text("Retry") }
        }
        is UiState.Content -> content()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullRefreshContainer(refreshing: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    LaunchedEffect(state.isRefreshing) {
        if (state.isRefreshing) onRefresh()
    }
    androidx.compose.foundation.layout.Box(
        Modifier.fillMaxSize().nestedScroll(state.nestedScrollConnection)
    ) {
        content()
        androidx.compose.material3.pulltorefresh.PullToRefreshContainer(
            state = state,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

@Composable
fun PageList(
    page: Page,
    settings: ImageSettings,
    nav: NavController,
    actions: LibraryActions,
    downloadSettings: com.teamshryne.medio.core.prefs.DownloadSettings,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            PageHeaderView(page, settings, nav, actions)
        }
        items(page.Sections.size) { i ->
            SectionView(page.Sections[i], settings, nav, actions, downloadSettings)
        }
        if (page.Sections.isEmpty()) {
            items(page.Items.size) { i ->
                var menu by remember { mutableStateOf(false) }
                ItemRow(page.Items[i], settings, onClick = { itemRoute(page.Items[i])?.let { nav.navigate(it) } },
                    onMenu = { menu = true })
                if (menu) ItemMenuSheet(page.Items[i], actions, nav, settings, downloadSettings) { menu = false }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun PageHeaderView(page: Page, settings: ImageSettings, nav: NavController, actions: LibraryActions) {
    val h = page.Header ?: return
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (h.Thumbnails.isNotEmpty()) {
                Artwork(h.Thumbnails, settings, settings.heroWidth, Modifier.size(140.dp))
                Spacer(Modifier.width(16.dp))
            }
            Column(Modifier.weight(1f)) {
                if (h.Artists.isNotEmpty()) {
                    Text(h.Artists.joinToString(", ") { it.Name }, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(h.Title, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val sub = listOf(h.Subtitle, h.Stats, h.TrackStatsCount).filter { it.isNotBlank() }.distinct().joinToString(" • ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (h.SubscriberCount.isNotBlank() || h.MonthlyAudience.isNotBlank()) {
                    Text(listOf(h.SubscriberCount, h.MonthlyAudience).filter { it.isNotBlank() }.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (h.Description.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(h.Description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4)
        }
        if (h.PlayPlaylistID.isNotBlank() || h.PlayVideoID.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val scope = rememberCoroutineScope()
                Button(onClick = {
                    scope.launch {
                        ensureService(context)
                        val mgr = awaitManager() ?: return@launch
                        val seed = h.PlayVideoID.ifBlank { null }
                        if (seed != null) {
                            actions.playRadio(context, seed, h.PlayPlaylistID)
                        }
                    }
                }) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text("Play") }
                if (h.ShufflePlaylistID.isNotBlank()) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            ensureService(context)
                            val mgr = awaitManager() ?: return@launch
                            val items = actions.playlistTracks(h.ShufflePlaylistID)
                            val tracks = items.filter { it.VideoID.isNotBlank() }.map { Track.fromItem(it, h.ShufflePlaylistID) }
                            if (tracks.isNotEmpty()) mgr.playTracks(tracks.shuffled(), 0, "", true)
                        }
                    }) { Icon(Icons.Filled.Shuffle, null); Spacer(Modifier.width(6.dp)); Text("Shuffle") }
                }
                if (h.RadioVideoID.isNotBlank() || h.RadioPlaylistID.isNotBlank()) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val vid = h.RadioVideoID.ifBlank { h.PlayVideoID }
                            if (vid.isNotBlank()) actions.playRadio(context, vid, h.RadioPlaylistID)
                        }
                    }) { Icon(Icons.Outlined.Radio, null); Spacer(Modifier.width(6.dp)); Text("Radio") }
                }
            }
        }
    }
}

@Composable
fun HomeScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dlSettings by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    var chipParams by remember { mutableStateOf("") }
    var chipLabel by remember { mutableStateOf("") }
    val key = "home:$chipParams"
    val state by vm.state<Page>(key).collectAsState()
    LaunchedEffect(key) {
        vm.load(key, "home", Page.serializer(), force = chipParams.isEmpty().not()) {
            vm.session().home(chipParams)
        }
    }
    var refreshing by remember { mutableStateOf(false) }
    PullRefreshContainer(refreshing, {
        refreshing = true
        vm.load(key, "home", Page.serializer(), force = true) { vm.session().home(chipParams) }
        refreshing = false
    }) {
        StateBody(state, onRetry = {
            vm.load(key, "home", Page.serializer(), force = true) { vm.session().home(chipParams) }
        }) {
            val page = (state as UiState.Content<Page>).data
            Column {
                if (page.Chips.isNotEmpty()) {
                    ChipsRow(page.Chips, chipLabel) { chip ->
                        chipLabel = chip.Label
                        chipParams = chip.BrowseParams
                    }
                }
                PageList(page, settings, nav, actions, dlSettings)
            }
        }
    }
}

@Composable
fun ExploreScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val state by vm.state<Page>("explore").collectAsState()
    LaunchedEffect(Unit) { vm.load("explore", "explore", Page.serializer()) { vm.session().explore() } }
    StateBody(state, onRetry = { vm.load("explore", "explore", Page.serializer(), force = true) { vm.session().explore() } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}

@Composable
fun NewReleasesScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val state by vm.state<Page>("new-releases").collectAsState()
    LaunchedEffect(Unit) { vm.load("new-releases", "explore", Page.serializer()) { vm.session().newReleases() } }
    StateBody(state, onRetry = { vm.load("new-releases", "explore", Page.serializer(), force = true) { vm.session().newReleases() } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}

@Composable
fun ChartsScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    var country by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    val key = "charts:$country"
    val state by vm.state<ChartsPage>(key).collectAsState()
    LaunchedEffect(key) { vm.load(key, "charts", ChartsPage.serializer()) { vm.session().charts(country) } }
    StateBody(state, onRetry = { vm.load(key, "charts", ChartsPage.serializer(), force = true) { vm.session().charts(country) } }) {
        val charts = (state as UiState.Content<ChartsPage>).data
        Column {
            PageHeaderView(charts.Page, settings, nav, actions)
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Country: ${charts.SelectedCountry.ifBlank { "Auto" }}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Button(onClick = { menuOpen = true }) { Text("Change") }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(charts.Page.Sections.size) { i ->
                    SectionView(charts.Page.Sections[i], settings, nav, actions, dl)
                }
            }
        }
    }
    if (menuOpen) {
        val charts = (state as? UiState.Content<ChartsPage>)?.data
        if (charts != null) {
        AlertDialog(
            onDismissRequest = { menuOpen = false },
            title = { Text("Select country") },
            text = {
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    items(charts.Countries) { c ->
                        ListItem(
                            headlineContent = { Text(c.Label) },
                            supportingContent = { Text(c.Code) },
                            trailingContent = { if (c.Selected) Icon(Icons.Filled.Check, null) },
                            modifier = Modifier.clickable { country = c.Code; menuOpen = false },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { menuOpen = false }) { Text("Close") } },
            )
        }
    }
}

@Composable
fun MoodsScreen(nav: NavController) {
    val vm: ScreenVM = hiltViewModel()
    val state by vm.state<Page>("moods").collectAsState()
    LaunchedEffect(Unit) { vm.load("moods", "moods", Page.serializer()) { vm.session().moods() } }
    StateBody(state, onRetry = { vm.load("moods", "moods", Page.serializer(), force = true) { vm.session().moods() } }) {
        val page = (state as UiState.Content<Page>).data
        LazyColumn(Modifier.fillMaxSize()) {
            item { Text("Moods & genres", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp)) }
            page.Sections.forEach { section ->
                item {
                    Text(section.Title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
                item {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        section.Items.chunked(2).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(vertical = 5.dp)) {
                                row.forEach { tile ->
                                    Card(
                                        Modifier.weight(1f).height(72.dp)
                                            .clickable { nav.navigate("moodCat?params=${java.net.URLEncoder.encode(tile.BrowseParams, "UTF-8")}") },
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        Box(Modifier.fillMaxSize().padding(14.dp), contentAlignment = Alignment.CenterStart) {
                                            Text(tile.Title, style = MaterialTheme.typography.titleMedium)
                                        }
                                    }
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MoodCategoryScreen(params: String, nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val key = "mood:$params"
    val state by vm.state<Page>(key).collectAsState()
    LaunchedEffect(key) { vm.load(key, "moods", Page.serializer()) { vm.session().moodCategory(params) } }
    StateBody(state, onRetry = { vm.load(key, "moods", Page.serializer(), force = true) { vm.session().moodCategory(params) } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}

@Composable
fun PodcastsHubScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    val state by vm.state<Page>("podcasts-hub").collectAsState()
    LaunchedEffect(Unit) { vm.load("podcasts-hub", "browse", Page.serializer()) { vm.session().podcasts() } }
    StateBody(state, onRetry = { vm.load("podcasts-hub", "browse", Page.serializer(), force = true) { vm.session().podcasts() } }) {
        PageList((state as UiState.Content<Page>).data, settings, nav, actions, dl)
    }
}
