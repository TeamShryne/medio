package com.teamshryne.medio.ui.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.teamshryne.medio.core.cache.CacheRepository
import com.teamshryne.medio.core.db.AppDatabase
import com.teamshryne.medio.core.db.DownloadEntity
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.prefs.AppPrefs
import com.teamshryne.medio.core.session.MedioSession
import com.teamshryne.medio.playback.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Content<T>(val data: T, val stale: Boolean = false) : UiState<T>
    data class Error(val message: String, val cached: Any? = null) : UiState<Nothing>
}

/**
 * Screen-state store: one StateFlow per cache key, surviving
 * navigation + rotation. Loads are cache-first (Room) with
 * stale-while-revalidate; pull-to-refresh forces network.
 */
@HiltViewModel
class ScreenVM @Inject constructor(
    private val session: MedioSession,
    private val cache: CacheRepository,
    private val prefs: AppPrefs,
) : ViewModel() {

    private val states = mutableMapOf<String, MutableStateFlow<UiState<Any>>>()

    @Suppress("UNCHECKED_CAST")
    fun <T> state(key: String): StateFlow<UiState<T>> =
        states.getOrPut(key) { MutableStateFlow(UiState.Loading) } as StateFlow<UiState<T>>

    @Suppress("UNCHECKED_CAST")
    fun <T> load(
        key: String,
        type: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        force: Boolean = false,
        loader: suspend () -> T,
    ) {
        val flow = states.getOrPut(key) { MutableStateFlow(UiState.Loading) } as MutableStateFlow<UiState<T>>
        if (!force && flow.value is UiState.Content) return
        viewModelScope.launch {
            val settings = prefs.cache.first()
            val cached = cache.getDecoded(key, serializer)
            val fresh = cached != null && cache.isFresh(key, type, settings)
            if (cached != null) {
                flow.value = UiState.Content(cached, stale = !fresh)
                if (fresh && !force) return@launch
            } else if (flow.value !is UiState.Content) {
                flow.value = UiState.Loading
            }
            try {
                val data = loader()
                cache.putEncoded(key, type, data, serializer, settings)
                flow.value = UiState.Content(data, stale = false)
            } catch (e: Throwable) {
                if (cached == null) {
                    flow.value = UiState.Error(e.message ?: "Failed to load")
                } else {
                    flow.value = UiState.Content(cached, stale = true)
                }
            }
        }
    }

    fun session(): MedioSession = session
    fun prefs(): AppPrefs = prefs
}

@HiltViewModel
class PlayerVM @Inject constructor(
    private val session: MedioSession,
    private val actions: LibraryActions,
) : ViewModel() {

    val queue: StateFlow<List<Track>>
        get() = PlayerHolder.manager?.queue ?: MutableStateFlow(emptyList())
    val currentIndex: StateFlow<Int>
        get() = PlayerHolder.manager?.currentIndex ?: MutableStateFlow(-1)
    val isPlaying: StateFlow<Boolean>
        get() = PlayerHolder.manager?.isPlaying ?: MutableStateFlow(false)

    private val _lyrics = MutableStateFlow<UiState<Lyrics>>(UiState.Loading)
    val lyrics: StateFlow<UiState<Lyrics>> = _lyrics
    private val _related = MutableStateFlow<UiState<Page>>(UiState.Loading)
    val related: StateFlow<UiState<Page>> = _related
    private val _comments = MutableStateFlow<UiState<CommentsPage>>(UiState.Loading)
    val comments: StateFlow<UiState<CommentsPage>> = _comments
    private val _liked = MutableStateFlow(false)
    val liked: StateFlow<Boolean> = _liked

    init {
        PlayerHolder.manager?.onNotificationLike = {
            viewModelScope.launch {
                val cur = PlayerHolder.manager?.currentTrack() ?: return@launch
                val item = cur.toItem()
                actions.toggleLike(item)
                _liked.value = actions.isLiked(cur.videoId)
            }
        }
    }

    fun loadLyrics(browseId: String) {
        if (browseId.isBlank()) return
        viewModelScope.launch {
            _lyrics.value = UiState.Loading
            _lyrics.value = runCatching { UiState.Content(session.lyrics(browseId)) }
                .getOrElse { UiState.Error(it.message ?: "Lyrics unavailable") }
        }
    }

    fun loadRelated(browseId: String) {
        if (browseId.isBlank()) return
        viewModelScope.launch {
            _related.value = UiState.Loading
            _related.value = runCatching { UiState.Content(session.browse(browseId)) }
                .getOrElse { UiState.Error(it.message ?: "Failed") }
        }
    }

    fun loadComments(token: String) {
        if (token.isBlank()) return
        viewModelScope.launch {
            _comments.value = UiState.Loading
            _comments.value = runCatching { UiState.Content(session.comments(token)) }
                .getOrElse { UiState.Error(it.message ?: "Failed") }
        }
    }

    fun refreshLiked(videoId: String) {
        viewModelScope.launch { _liked.value = actions.isLiked(videoId) }
    }

    fun toggleLikeFromUi() {
        viewModelScope.launch { toggleLikeCurrent() }
    }

    suspend fun fetchReplies(token: String): List<Comment> =
        runCatching { session.comments(token).Comments }.getOrDefault(emptyList())

    suspend fun toggleLikeCurrent() {
        val cur = PlayerHolder.manager?.currentTrack() ?: return
        actions.toggleLike(cur.toItem())
        _liked.value = actions.isLiked(cur.videoId)
    }
}

/** Equalizer state holder: single EqProcessor instance shared with the player. */
@Singleton
class EqManager @Inject constructor(
    val processor: EqProcessor,
    private val prefs: AppPrefs,
) {
    private val _preset = MutableStateFlow("Flat")
    val preset: StateFlow<String> = _preset
    private val _gains = MutableStateFlow(FloatArray(5))
    val gains: StateFlow<FloatArray> = _gains
    private val _preamp = MutableStateFlow(0f)
    val preamp: StateFlow<Float> = _preamp
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled

    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate + kotlinx.coroutines.SupervisorJob())

    init {
        scope.launch {
            // Restore persisted EQ.
            val name = prefs.stringFlow("eq_preset", "Flat").first()
            val presetDef = EqPresets.byName(name)
            val saved = FloatArray(5) { i ->
                prefs.stringFlow("eq_g$i", presetDef.gains.getOrElse(i) { 0f }.toString()).first().toFloatOrNull() ?: 0f
            }
            _preset.value = name
            _gains.value = saved
            _preamp.value = prefs.stringFlow("eq_preamp", presetDef.preamp.toString()).first().toFloatOrNull() ?: 0f
            _enabled.value = prefs.boolFlow("eq_enabled", false).first()
            apply()
        }
    }

    fun applyPreset(preset: EqPresets.Preset) {
        _preset.value = preset.name
        _gains.value = preset.gains.copyOf()
        _preamp.value = preset.preamp
        apply()
        persist()
    }

    fun setGain(band: Int, db: Float) {
        val g = _gains.value.copyOf()
        if (band in g.indices) g[band] = db.coerceIn(-12f, 12f)
        _gains.value = g
        _preset.value = "Custom"
        apply()
        persist()
    }

    fun setPreamp(db: Float) {
        _preamp.value = db.coerceIn(-15f, 15f)
        apply()
        persist()
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        apply()
        scope.launch { prefs.put("eq_enabled", on) }
    }

    fun apply() {
        processor.gainsDb = _gains.value
        processor.preamp = _preamp.value
        processor.enabled = _enabled.value
    }

    private fun persist() {
        scope.launch {
            prefs.put("eq_preset", _preset.value)
            _gains.value.forEachIndexed { i, v -> prefs.put("eq_g$i", v.toString()) }
            prefs.put("eq_preamp", _preamp.value.toString())
        }
    }
}

data class StatsSummary(
    val plays: Int = 0,
    val playedMs: Long = 0,
    val uniqueTracks: Int = 0,
    val topArtists: List<com.teamshryne.medio.core.db.ArtistStat> = emptyList(),
    val topTracks: List<com.teamshryne.medio.core.db.TrackStat> = emptyList(),
    val byWeekday: Map<Int, Long> = emptyMap(),
)

@HiltViewModel
class StatsVM @Inject constructor(private val db: AppDatabase) : ViewModel() {
    private val _range = MutableStateFlow(7)
    val range: StateFlow<Int> = _range
    val summary: StateFlow<StatsSummary> = _range.mapLatest { days ->
        val since = System.currentTimeMillis() - days * 24L * 60 * 60 * 1000
        val dao = db.playEventDao()
        StatsSummary(
            plays = dao.playCountSince(since),
            playedMs = dao.playedMsSince(since),
            uniqueTracks = dao.uniqueTracksSince(since),
            topArtists = dao.topArtists(since, 5),
            topTracks = dao.topTracks(since, 10),
            byWeekday = dao.byWeekday(since).associate { it.dow to it.ms },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StatsSummary())

    fun setRange(days: Int) { _range.value = days }
}

@HiltViewModel
class DownloadsVM @Inject constructor(
    private val db: AppDatabase,
    private val downloads: DownloadManager,
    private val prefs: AppPrefs,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {
    val downloadsFlow: Flow<List<DownloadEntity>> = db.downloadDao().observeAll()
    suspend fun pause(id: String) = downloads.pause(id)
    suspend fun resume(id: String) {
        val dl = prefs.downloads.first()
        val maxBitrate = if (dl.quality == "data_saver") 128 else Int.MAX_VALUE
        downloads.resume(appContext, id, dl.wifiOnly, maxBitrate)
    }
    suspend fun delete(id: String) { downloads.delete(id) }
}
