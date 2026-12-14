package com.teamshryne.medio.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import coil.Coil
import com.teamshryne.medio.BuildConfig
import com.teamshryne.medio.core.cache.CacheRepository
import com.teamshryne.medio.core.db.AppDatabase
import com.teamshryne.medio.core.prefs.*
import com.teamshryne.medio.core.session.MedioSession
import com.teamshryne.medio.ui.theme.Accents
import com.teamshryne.medio.ui.vm.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsActions @Inject constructor(
    private val cache: CacheRepository,
    private val db: AppDatabase,
    private val prefs: AppPrefs,
    private val session: MedioSession,
    private val sync: com.teamshryne.medio.core.cache.SyncRepository,
) {
    suspend fun typeBytes(type: String): Long = cache.typeBytes(type)
    suspend fun totalBytes(): Long = cache.totalBytes()
    suspend fun clearType(type: String) = cache.clearType(type)
    suspend fun clearAllCache() = cache.clearAll()
    suspend fun playEventCount(): Long = db.playEventDao().playedMsSince(0)
    suspend fun pruneEvents(days: Long = 180) {
        db.playEventDao().pruneOlderThan(System.currentTimeMillis() - days * 24L * 3600 * 1000)
    }
    suspend fun syncNow(): Int = sync.syncAfterLogin(pushLocalLikes = false, uploadLocalPlaylists = false)
    suspend fun pushPendingLikes(): Int = sync.pushPendingLikes()
    suspend fun pendingLikes(): Int = sync.pendingLikeCount()
    fun prefs(): AppPrefs = prefs
    fun session(): MedioSession = session
}

@Composable
fun SettingsRootScreen(nav: NavController) {
    val vm: ScreenVM = hiltViewModel()
    val cookie by vm.prefs().cookieHeader.collectAsState(initial = "")
    LazyColumn(Modifier.fillMaxSize()) {
        item { Text("Settings", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(16.dp)) }
        item {
            ListItem(
                headlineContent = { Text(if (cookie.isBlank()) "Connect account" else "Account & sync") },
                supportingContent = { Text(if (cookie.isBlank()) "Sign in to sync your library" else "Signed in — manage sync & local library") },
                leadingContent = { Icon(Icons.Outlined.AccountCircle, null) },
                modifier = Modifier.clickable { nav.navigate("settings/sync") },
            )
        }
        item { settingRow(nav, "settings/appearance", Icons.Outlined.Palette, "Appearance", "Theme, accent color, AMOLED") }
        item { settingRow(nav, "settings/playback", Icons.Outlined.PlayCircle, "Playback", "Audio quality, autoplay, sleep timer defaults") }
        item { settingRow(nav, "settings/eq", Icons.Outlined.Equalizer, "Equalizer", "5-band EQ, presets, preamp") }
        item { settingRow(nav, "settings/cache", Icons.Outlined.Storage, "Cache & data", "Response cache, image cache, clear storage") }
        item { settingRow(nav, "settings/images", Icons.Outlined.Image, "Images", "Quality per place: home, queue, player…") }
        item { settingRow(nav, "settings/downloads", Icons.Outlined.Download, "Downloads", "Wi-Fi only, download quality") }
        item { settingRow(nav, "stats", Icons.Outlined.BarChart, "Your stats", "Plays, playtime, top artists & tracks") }
        item { settingRow(nav, "settings/about", Icons.Outlined.Info, "About", "Version and licenses") }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun settingRow(nav: NavController, route: String, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, null) },
        trailingContent = { Icon(Icons.Filled.ChevronRight, null) },
        modifier = Modifier.clickable { nav.navigate(route) },
    )
}

@Composable
fun AppearanceSettingsScreen() {
    val vm: ScreenVM = hiltViewModel()
    val prefs = vm.prefs()
    val appearance by prefs.appearance.collectAsState(initial = AppearanceSettings())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Appearance", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        Text("Theme", style = MaterialTheme.typography.titleMedium)
        listOf("system" to "Follow system", "dark" to "Dark", "light" to "Light").forEach { (key, label) ->
            Row(Modifier.fillMaxWidth().clickable { scope.launch { prefs.put("theme_mode", key) } }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = appearance.themeMode == key, onClick = { scope.launch { prefs.put("theme_mode", key) } })
                Spacer(Modifier.width(10.dp)); Text(label)
            }
        }
        SwitchRow("AMOLED true black", appearance.amoled) { scope.launch { prefs.put("amoled", it) } }
        SwitchRow("Dynamic color (Android 12+)", appearance.dynamicColor) { scope.launch { prefs.put("dynamic_color", it) } }
        Spacer(Modifier.height(14.dp))
        Text("Accent color", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Accents.all.forEach { (name, color) ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Canvas(Modifier.size(44.dp).clickable { scope.launch { prefs.put("accent", name) } }) {
                        drawCircle(color)
                        if (appearance.accent == name) drawCircle(androidx.compose.ui.graphics.Color.White, radius = size.minDimension / 4)
                    }
                    Text(name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun PlaybackSettingsScreen() {
    val vm: ScreenVM = hiltViewModel()
    val prefs = vm.prefs()
    val s by prefs.playback.collectAsState(initial = PlaybackSettings())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Playback", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        Text("Audio quality", style = MaterialTheme.typography.titleMedium)
        listOf("best" to "Best available", "data_saver" to "Data saver (≤128 kbps)").forEach { (key, label) ->
            Row(Modifier.fillMaxWidth().clickable { scope.launch { prefs.put("audio_quality", key) } }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.audioQuality == key, onClick = { scope.launch { prefs.put("audio_quality", key) } })
                Spacer(Modifier.width(10.dp)); Text(label)
            }
        }
        SwitchRow("Autoplay radio at queue end", s.autoplayRadio) { scope.launch { prefs.put("autoplay_radio", it) } }
        SwitchRow("Gapless transitions", s.gapless) { scope.launch { prefs.put("gapless", it) } }
        SwitchRow("Remember queue between sessions", s.rememberQueue) { scope.launch { prefs.put("remember_queue", it) } }
        Spacer(Modifier.height(12.dp))
        Text("Default sleep timer: ${s.sleepDefaultMinutes} min", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = s.sleepDefaultMinutes.toFloat(),
            onValueChange = { scope.launch { prefs.put("sleep_default_min", it.toInt()) } },
            valueRange = 5f..120f, steps = 22,
        )
        SwitchRow("Sleep timer fade-out (last 30s)", s.sleepFadeOut) { scope.launch { prefs.put("sleep_fade", it) } }
        SwitchRow("Sleep timer ends at track end by default", s.sleepEndOfTrack) { scope.launch { prefs.put("sleep_end_track", it) } }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun EqualizerScreen() {
    val vm: ScreenVM = hiltViewModel()
    // EqManager is a singleton accessed via entry point from the player too.
    val context = LocalContext.current
    val entry: EqManagerHolderVM = hiltViewModel()
    val eq = entry.eq
    val gains by eq.gains.collectAsState()
    val preamp by eq.preamp.collectAsState()
    val enabled by eq.enabled.collectAsState()
    val preset by eq.preset.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Equalizer", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = { eq.setEnabled(it) })
        }
        Spacer(Modifier.height(8.dp))
        Text("Preamp: ${"%.1f".format(preamp)} dB", style = MaterialTheme.typography.titleSmall)
        Slider(value = preamp, onValueChange = { eq.setPreamp(it) }, valueRange = -15f..15f)
        Spacer(Modifier.height(12.dp))
        val freqs = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            freqs.forEachIndexed { i, label ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                    Text("${"%.0f".format(gains.getOrElse(i) { 0f })} dB", style = MaterialTheme.typography.labelMedium)
                    // Vertical slider approximation: use a rotated slider via height trick is complex;
                    // horizontal sliders stacked are clearer and accessible.
                    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        freqs.forEachIndexed { i, label ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, modifier = Modifier.width(64.dp), style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = gains.getOrElse(i) { 0f },
                    onValueChange = { eq.setGain(i, it) },
                    valueRange = -12f..12f,
                    modifier = Modifier.weight(1f),
                )
                Text("${"%.0f".format(gains.getOrElse(i) { 0f })}", modifier = Modifier.width(36.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Presets", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        com.teamshryne.medio.playback.EqPresets.all.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                row.forEach { p ->
                    FilterChip(
                        selected = preset == p.name,
                        onClick = { eq.applyPreset(p) },
                        label = { Text(p.name) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size < 3) repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Custom gains are saved automatically when you move a slider.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

class EqManagerHolderVM @javax.inject.Inject constructor(val eq: EqManager) : androidx.lifecycle.ViewModel()

@Composable
fun CacheSettingsScreen() {
    val vm: ScreenVM = hiltViewModel()
    val settingsActions: SettingsActions = hiltViewModel<SettingsActionsVM>().actions
    val prefs = vm.prefs()
    val cache by prefs.cache.collectAsState(initial = CacheSettings())
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var total by remember { mutableLongStateOf(0L) }
    var typeBytes by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var refreshKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(refreshKey) {
        total = settingsActions.totalBytes()
        typeBytes = listOf("home", "search", "artist", "album", "playlist", "browse", "library", "watch", "lyrics", "comments")
            .associateWith { settingsActions.typeBytes(it) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Cache & data", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(14.dp))
        Text("Response cache: ${total / 1024} KB", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        typeBytes.forEach { (type, bytes) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(type.replaceFirstChar { it.uppercase() }, modifier = Modifier.weight(1f))
                Text("${bytes / 1024} KB", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                TextButton(onClick = { scope.launch { settingsActions.clearType(type); refreshKey++ } }, enabled = bytes > 0) { Text("Clear") }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Cache budget", style = MaterialTheme.typography.titleMedium)
        Text("${cache.maxBytesMb} MB (oldest entries evicted automatically)", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Slider(value = cache.maxBytesMb.toFloat(), onValueChange = { scope.launch { prefs.put("cache_max_mb", it.toLong()) } }, valueRange = 64f..2048f, steps = 24)
        Text("Image cache budget", style = MaterialTheme.typography.titleMedium)
        Text("${cache.imageCacheMb} MB (applies via Coil on restart)", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Slider(value = cache.imageCacheMb.toFloat(), onValueChange = { scope.launch { prefs.put("image_cache_mb", it.toLong()) } }, valueRange = 32f..1024f, steps = 20)
        Text("Freshness (TTL multiplier)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0.5f, 1f, 2f, 4f).forEach { m ->
                FilterChip(selected = cache.ttlMultiplier == m, onClick = { scope.launch { prefs.put("ttl_mult", m) } }, label = { Text("${m}x") })
            }
        }
        SwitchRow("Prefetch next track stream", cache.prefetchNextTrack) { scope.launch { prefs.put("prefetch_next", it) } }
        SwitchRow("Cache on metered connections", cache.cacheOnMetered) { scope.launch { prefs.put("cache_metered", it) } }
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = {
            scope.launch {
                settingsActions.clearAllCache()
                withContext(Dispatchers.IO) {
                    runCatching { Coil.imageLoader(context).diskCache?.clear() }
                    runCatching { Coil.imageLoader(context).memoryCache?.clear() }
                }
                refreshKey++
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Clear all caches") }
        Spacer(Modifier.height(24.dp))
    }
}

@dagger.hilt.android.lifecycle.HiltViewModel
class SettingsActionsVM @Inject constructor(val actions: SettingsActions) : androidx.lifecycle.ViewModel()

@Composable
fun ImagesSettingsScreen() {
    val vm: ScreenVM = hiltViewModel()
    val prefs = vm.prefs()
    val s by prefs.images.collectAsState(initial = ImageSettings())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Images", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(14.dp))
        Text("Quality mode", style = MaterialTheme.typography.titleMedium)
        Text("Data saver picks the smallest adequate size (max 320px small slots). Best experience always fetches the widest original.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        ImageQualityMode.entries.forEach { mode ->
            Row(Modifier.fillMaxWidth().clickable { scope.launch { prefs.put("image_mode", mode.name) } }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.mode == mode, onClick = { scope.launch { prefs.put("image_mode", mode.name) } })
                Spacer(Modifier.width(10.dp))
                Text(when (mode) {
                    ImageQualityMode.DATA_SAVER -> "Data saver"
                    ImageQualityMode.BALANCED -> "Balanced (recommended)"
                    ImageQualityMode.BEST_EXPERIENCE -> "Best experience (originals)"
                })
            }
        }
        Spacer(Modifier.height(12.dp))
        Text("Target widths per place (px)", style = MaterialTheme.typography.titleMedium)
        WidthSlider("List rows", s.listWidth, 32..240) { scope.launch { prefs.put("img_list", it) } }
        WidthSlider("Queue", s.queueWidth, 32..320) { scope.launch { prefs.put("img_queue", it) } }
        WidthSlider("Cards (home/carousels)", s.cardWidth, 96..544) { scope.launch { prefs.put("img_card", it) } }
        WidthSlider("Heroes (artist/album)", s.heroWidth, 160..1080) { scope.launch { prefs.put("img_hero", it) } }
        WidthSlider("Player artwork", s.playerWidth, 240..1280) { scope.launch { prefs.put("img_player", it) } }
        SwitchRow("Crossfade artwork changes", s.crossfadeArtwork) { scope.launch { prefs.put("img_crossfade", it) } }
    }
}

@Composable
private fun WidthSlider(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.width(150.dp), style = MaterialTheme.typography.bodyMedium)
        Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = range.first.toFloat()..range.last.toFloat(), modifier = Modifier.weight(1f))
        Text("${value}px", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun DownloadsSettingsScreen() {
    val vm: ScreenVM = hiltViewModel()
    val prefs = vm.prefs()
    val s by prefs.downloads.collectAsState(initial = DownloadSettings())
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Downloads", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(14.dp))
        SwitchRow("Download only on Wi-Fi", s.wifiOnly) { scope.launch { prefs.put("dl_wifi_only", it) } }
        Text("Download quality", style = MaterialTheme.typography.titleMedium)
        listOf("best" to "Best available", "data_saver" to "Data saver (≤128 kbps)").forEach { (key, label) ->
            Row(Modifier.fillMaxWidth().clickable { scope.launch { prefs.put("dl_quality", key) } }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = s.quality == key, onClick = { scope.launch { prefs.put("dl_quality", key) } })
                Spacer(Modifier.width(10.dp)); Text(label)
            }
        }
        SwitchRow("Auto-download songs you like", s.autoDownloadLiked) { scope.launch { prefs.put("dl_auto_liked", it) } }
        Text("Downloads are stored in app storage and play offline. Manage individual files in Library → Downloads.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SyncAccountSettingsScreen(nav: NavController) {
    val vm: ScreenVM = hiltViewModel()
    val actionsVm: SettingsActionsVM = hiltViewModel()
    val prefs = vm.prefs()
    val sync by prefs.sync.collectAsState(initial = SyncSettings())
    val cookie by prefs.cookieHeader.collectAsState(initial = "")
    val scope = rememberCoroutineScope()
    var pending by remember { mutableIntStateOf(0) }
    var syncMsg by remember { mutableStateOf("") }
    var hl by remember { mutableStateOf(sync.hl) }
    var gl by remember { mutableStateOf(sync.gl) }
    LaunchedEffect(Unit) { pending = actionsVm.actions.pendingLikes() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Account & sync", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(14.dp))
        if (cookie.isBlank()) {
            Text("Not connected. Your library is local to this device.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Button(onClick = { nav.navigate("login") }, modifier = Modifier.fillMaxWidth()) { Text("Connect account") }
        } else {
            Text("Connected to YouTube Music.", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                scope.launch { runCatching { vm.session().logout() }; vm.prefs().put("auth_cookie", "") }
            }, modifier = Modifier.fillMaxWidth()) { Text("Disconnect") }
        }
        Spacer(Modifier.height(16.dp))
        SwitchRow("Sync on login", sync.syncOnLogin) { scope.launch { prefs.put("sync_on_login", it) } }
        SwitchRow("Upload local playlists to YouTube Music", sync.syncLocalPlaylists) { scope.launch { prefs.put("sync_local_playlists", it) } }
        Text(
            "Local likes are never uploaded silently. $pending liked song(s) on this device are not on YouTube Music yet.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                scope.launch {
                    val n = actionsVm.actions.pushPendingLikes()
                    syncMsg = "Imported $n liked songs"
                    pending = actionsVm.actions.pendingLikes()
                }
            }, enabled = pending > 0 && cookie.isNotBlank()) { Text("Import local likes") }
            OutlinedButton(onClick = {
                scope.launch {
                    val n = actionsVm.actions.syncNow()
                    syncMsg = "Synced $n items"
                }
            }, enabled = cookie.isNotBlank()) { Text("Sync now") }
        }
        if (syncMsg.isNotBlank()) Text(syncMsg, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
        HorizontalDivider(Modifier.padding(vertical = 18.dp))
        Text("Language & region", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(hl, { hl = it }, label = { Text("Language (hl)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(gl, { gl = it }, label = { Text("Region (gl, blank = auto)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(10.dp))
        Button(onClick = {
            scope.launch {
                prefs.put("hl", hl); prefs.put("gl", gl)
                vm.session().resetWithLocale(hl, gl)
                syncMsg = "Locale updated — pull to refresh screens"
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Apply language/region") }
    }
}

@Composable
fun AboutScreen() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text("Medio", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Text(
            "Medio is a metadata-first YouTube Music client powered by the medio-core Go library. Playback streams are resolved with NewPipeExtractor; no audio is hosted by this app.\n\n" +
                "Open-source components: AndroidX Media3, Coil, Room, Hilt, OkHttp, NewPipeExtractor (GPLv3), kotlinx.serialization.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun StatsScreen() {
    val vm: StatsVM = hiltViewModel()
    val range by vm.range.collectAsState()
    val summary by vm.summary.collectAsState()
    val maxDayMs = summary.byWeekday.values.maxOrNull() ?: 1L
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Your listening", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7 to "Week", 30 to "Month", 3650 to "All time").forEach { (days, label) ->
                FilterChip(selected = range == days, onClick = { vm.setRange(days) }, label = { Text(label) })
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp)) {
                Text("${summary.plays}", style = MaterialTheme.typography.displayMedium)
                Text("plays", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StatCell("${summary.playedMs / 3600000}h ${(summary.playedMs % 3600000) / 60000}m", "playtime")
                    StatCell("${summary.uniqueTracks}", "unique songs")
                    StatCell("${summary.topArtists.size}", "top artists listed")
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Playtime by weekday", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
                    val labels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
                    labels.forEachIndexed { dow, label ->
                        val ms = summary.byWeekday[dow] ?: 0L
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Box(Modifier.width(22.dp).height((90f * (ms.toFloat() / maxDayMs.coerceAtLeast(1))).dp.coerceAtLeast(2.dp))) {
                                Card(Modifier.fillMaxSize(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)) {}
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (summary.topArtists.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("Top artists", style = MaterialTheme.typography.titleMedium)
            summary.topArtists.forEachIndexed { i, a ->
                ListItem(
                    headlineContent = { Text(a.artist) },
                    supportingContent = { Text("${a.plays} plays · ${a.ms / 60000} min") },
                    leadingContent = { Text("${i + 1}", style = MaterialTheme.typography.titleMedium) },
                )
            }
        }
        if (summary.topTracks.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text("Top tracks", style = MaterialTheme.typography.titleMedium)
            summary.topTracks.forEachIndexed { i, t ->
                ListItem(
                    headlineContent = { Text(t.title, maxLines = 1) },
                    supportingContent = { Text("${t.artist} · ${t.plays} plays") },
                    leadingContent = { Text("${i + 1}", style = MaterialTheme.typography.titleMedium) },
                )
            }
        }
        if (summary.plays == 0) {
            Spacer(Modifier.height(20.dp))
            Text("Play some music — your plays and listening time will show up here (counted from 30s of listening or half the track).", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatCell(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleMedium)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
