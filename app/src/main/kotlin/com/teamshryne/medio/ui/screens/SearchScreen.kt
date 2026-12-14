package com.teamshryne.medio.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.ImageSettings
import com.teamshryne.medio.core.session.MedioSession
import com.teamshryne.medio.ui.components.*
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private data class FilterDef(val key: String, val label: String, val param: String)
private val FILTERS = listOf(
    FilterDef("", "All", ""),
    FilterDef("songs", "Songs", MedioSession.searchParamSongs),
    FilterDef("videos", "Videos", MedioSession.searchParamVideos),
    FilterDef("albums", "Albums", MedioSession.searchParamAlbums),
    FilterDef("artists", "Artists", MedioSession.searchParamArtists),
    FilterDef("featured", "Featured playlists", MedioSession.searchParamFeatured),
    FilterDef("community", "Community playlists", MedioSession.searchParamCommunity),
    FilterDef("profiles", "Profiles", MedioSession.searchParamProfiles),
    FilterDef("episodes", "Episodes", MedioSession.searchParamEpisodes),
    FilterDef("podcasts", "Podcasts", MedioSession.searchParamPodcasts),
)

@Composable
fun SearchScreen(nav: NavController, actions: LibraryActions) {
    val vm: ScreenVM = hiltViewModel()
    val settings by vm.prefs().images.collectAsState(initial = ImageSettings())
    val dl by vm.prefs().downloads.collectAsState(initial = com.teamshryne.medio.core.prefs.DownloadSettings())
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var showSuggestions by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf(FILTERS[0]) }
    val items = remember { MutableStateFlow<List<Item>>(emptyList()) }
    val itemsState by items.collectAsState()
    var token by remember { mutableStateOf("") }
    var itct by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var topResult by remember { mutableStateOf<Item?>(null) }
    var serverFilters by remember { mutableStateOf<List<Chip>>(emptyList()) }
    val scope = rememberCoroutineScope()
    val sel = remember { mutableStateMapOf<String, Boolean>() }
    var selecting by remember { mutableStateOf(false) }

    fun runSearch(q: String, f: FilterDef, append: Boolean = false) {
        if (q.isBlank()) return
        loading = true
        error = null
        scope.launch {
            try {
                val sp = if (!append) vm.session().search(q, f.param) else {
                    vm.session().searchNext(token, itct)
                }
                if (!append) {
                    items.value = sp.Items
                    topResult = sp.TopResult
                    if (sp.Filters.isNotEmpty()) serverFilters = sp.Filters
                } else {
                    val seen = items.value.map { it.VideoID.ifBlank { it.BrowseID } }.toSet()
                    items.value = items.value + sp.Items.filter { it.VideoID.ifBlank { it.BrowseID } !in seen }
                }
                token = sp.Continuation
                itct = sp.ContinuationItct
            } catch (e: Throwable) {
                error = e.message ?: "Search failed"
            } finally {
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it; showSuggestions = true },
            placeholder = { Text("Search songs, albums, artists, podcasts") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { query = ""; items.value = emptyList(); topResult = null }) {
                    Icon(Icons.Filled.Clear, "Clear")
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
        LaunchedEffect(query) {
            if (query.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
            kotlinx.coroutines.delay(200)
            suggestions = runCatching { vm.session().suggestions(query) }.getOrDefault(emptyList())
        }
        if (showSuggestions && suggestions.isNotEmpty() && query.isNotBlank() && itemsState.isEmpty()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                suggestions.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clickable { query = s; showSuggestions = false; runSearch(s, filter) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Outlined.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Text(s, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider()
            }
        }

        val chips = serverFilters.ifEmpty { FILTERS.map { Chip(Label = it.label, Params = it.param) } }
        ChipsRow(chips, FILTERS.firstOrNull { it.key == filter.key }?.label) { chip ->
            val def = FILTERS.firstOrNull { it.label == chip.Label }
                ?: FilterDef("", chip.Label, chip.Params)
            filter = def
            if (query.isNotBlank()) runSearch(query, def)
        }

        when {
            loading && itemsState.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            error != null && itemsState.isEmpty() -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(error!!)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { runSearch(query, filter) }) { Text("Retry") }
            }
            itemsState.isEmpty() && query.isBlank() -> Column(Modifier.padding(16.dp)) {
                Text("Search everything on YouTube Music", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text("Try an artist, song, album or podcast name.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> {
                var menuItem by remember { mutableStateOf<Item?>(null) }
                LazyColumn(Modifier.weight(1f)) {
                    topResult?.let { top ->
                        if (filter.key.isEmpty()) item {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                                Text("TOP RESULT", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                ItemRow(top, settings, onClick = { itemRoute(top)?.let { nav.navigate(it) } }, onMenu = { menuItem = top })
                            }
                        }
                    }
                    items(itemsState) { item ->
                        ItemRow(item, settings,
                            onClick = { itemRoute(item)?.let { nav.navigate(it) } },
                            onMenu = { menuItem = item },
                            selectable = item.VideoID.isNotBlank(), selectionMode = selecting,
                            selected = sel[item.VideoID] == true,
                            onToggleSelect = {
                                if (sel[item.VideoID] == true) sel.remove(item.VideoID) else sel[item.VideoID] = true
                            },
                            onLongClick = { selecting = true; sel[item.VideoID] = true })
                    }
                    if (token.isNotBlank()) item {
                        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) {
                            Button(onClick = { runSearch(query, filter, append = true) }, enabled = !loading) {
                                Text(if (loading) "Loading…" else "Load more")
                            }
                        }
                    }
                }
                BulkAddBar(count = sel.size, videoIds = sel.keys.toList(), onClear = { sel.clear(); selecting = false })
                menuItem?.let { ItemMenuSheet(it, actions, nav, settings, dl) { menuItem = null } }
            }
        }
    }
}
