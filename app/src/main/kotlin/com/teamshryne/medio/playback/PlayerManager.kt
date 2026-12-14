package com.teamshryne.medio.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.Track
import com.teamshryne.medio.core.prefs.AppPrefs
import com.teamshryne.medio.core.session.MedioSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class PersistedTrack(
    val videoId: String, val title: String, val artist: String = "",
    val album: String = "", val durationText: String = "", val thumbUrl: String = "",
    val playlistId: String = "", val setVideoId: String = "",
)

enum class SleepMode { OFF, MINUTES, END_OF_TRACK, END_OF_QUEUE }

/**
 * Owns the ExoPlayer instance + queue + stats + sleep timer.
 * Created and attached by PlaybackService; UI reaches it through
 * [PlayerHolder] (same process) and/or MediaController.
 *
 * Reliability notes:
 *  - Queue persisted (DataStore) on every structural change; restored
 *    on service start when prefs.rememberQueue is on.
 *  - Stats segments flushed every 5s while playing + on every
 *    pause/track-change, so process death loses <5s of playtime.
 *  - Stream URLs resolve through ResolvingDataSource (NewPipe),
 *    downloaded files play directly from disk.
 */
@OptIn(UnstableApi::class)
@Singleton
class PlayerManager @Inject constructor(
    private val resolver: NewPipeResolver,
    private val eqProcessor: EqProcessor,
    private val session: MedioSession,
    private val db: AppDatabase,
    private val prefs: AppPrefs,
    private val downloadsDir: File,
) {
    lateinit var player: ExoPlayer
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { ignoreUnknownKeys = true }

    private val _queue = MutableStateFlow<List<Track>>(emptyList())
    val queue: StateFlow<List<Track>> = _queue.asStateFlow()
    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()
    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()
    private val _watchContinuation = MutableStateFlow("")
    val watchContinuation: StateFlow<String> = _watchContinuation.asStateFlow()
    private val _autoplay = MutableStateFlow(true)
    val autoplay: StateFlow<Boolean> = _autoplay.asStateFlow()

    // Sleep timer state (persisted deadline + alarm backstop).
    private val _sleepMode = MutableStateFlow(SleepMode.OFF)
    val sleepMode: StateFlow<SleepMode> = _sleepMode.asStateFlow()
    private val _sleepDeadlineMs = MutableStateFlow(0L)
    val sleepDeadlineMs: StateFlow<Long> = _sleepDeadlineMs.asStateFlow()
    @Volatile private var sleepFade = true
    private var sleepAlarm: SleepAlarmScheduler? = null

    // Stats segment tracking.
    @Volatile private var lastPositionMs = -1L
    @Volatile private var sessionPlayedMs = 0L
    @Volatile private var tickerJob: Job? = null

    fun attach(player: ExoPlayer, alarmScheduler: SleepAlarmScheduler) {
        this.player = player
        this.sleepAlarm = alarmScheduler
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                _isPlaying.value = player.isPlaying
                if (state == Player.STATE_ENDED) {
                    flushStats(completed = true)
                    onQueueEnded()
                }
                if (state == Player.STATE_READY) {
                    maybePrefetchNext()
                }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (!isPlaying) flushStats(completed = false)
                if (isPlaying) lastPositionMs = player.currentPosition
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                flushStats(completed = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
                _currentIndex.value = player.currentMediaItemIndex
                lastPositionMs = player.currentPosition
                maybePrefetchNext()
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    maybeExtendRadio()
                    if (_sleepMode.value == SleepMode.END_OF_TRACK) {
                        // Pause at the start of the next track (end of the one that was playing).
                        pause()
                        player.seekTo(player.currentMediaItemIndex, 0)
                        setSleep(SleepMode.OFF, 0)
                    }
                }
                persistQueue()
            }
            override fun onPlayerError(error: PlaybackException) {
                // 403/410 from an expired googlevideo URL: invalidate + retry current item.
                val vid = currentTrack()?.videoId
                if (vid != null) {
                    resolver.invalidate(vid)
                    scope.launch {
                        // rebuild current item URI and reload at same position
                        val pos = player.currentPosition
                        val idx = player.currentMediaItemIndex
                        if (idx in _queue.value.indices) {
                            player.replaceMediaItem(idx, mediaItem(_queue.value[idx]))
                            player.seekTo(idx, pos)
                            player.play()
                        }
                    }
                }
            }
        })
        startTicker()
        scope.launch { restoreQueue() }
        scope.launch {
            val deadline = prefs.longFlow("sleep_deadline_ms", 0L).first()
            if (deadline > System.currentTimeMillis()) {
                restoreSleepDeadline(deadline, SleepMode.MINUTES)
            }
        }
    }

    fun currentTrack(): Track? = _queue.value.getOrNull(_currentIndex.value)

    // --- queue ops ---------------------------------------------------------

    fun playTracks(tracks: List<Track>, startIndex: Int = 0, watchContinuation: String = "", autoplay: Boolean = true) {
        if (tracks.isEmpty()) return
        _watchContinuation.value = watchContinuation
        _autoplay.value = autoplay
        _queue.value = tracks
        player.setMediaItems(tracks.map { mediaItem(it) }, startIndex.coerceIn(0, tracks.lastIndex), 0L)
        player.prepare()
        player.play()
        _currentIndex.value = startIndex
        flushStats(completed = false)
        sessionPlayedMs = 0
        lastPositionMs = 0
        persistQueue()
        maybePrefetchNext()
    }

    fun playNext(track: Track) {
        val idx = (_currentIndex.value + 1).coerceIn(0, _queue.value.size)
        val q = _queue.value.toMutableList().apply { add(idx, track) }
        _queue.value = q
        player.addMediaItem(idx, mediaItem(track))
        persistQueue()
    }

    fun addToQueueEnd(track: Track) {
        _queue.value = _queue.value + track
        player.addMediaItem(mediaItem(track))
        persistQueue()
    }

    fun removeAt(index: Int) {
        if (index !in _queue.value.indices) return
        val q = _queue.value.toMutableList().apply { removeAt(index) }
        _queue.value = q
        player.removeMediaItem(index)
        if (index < _currentIndex.value) _currentIndex.value -= 1
        persistQueue()
    }

    fun move(from: Int, to: Int) {
        if (from !in _queue.value.indices || to !in _queue.value.indices) return
        val q = _queue.value.toMutableList().apply { add(to, removeAt(from)) }
        _queue.value = q
        player.moveMediaItem(from, to)
        persistQueue()
    }

    fun clearQueue(keepCurrent: Boolean = false) {
        val cur = currentTrack()
        _queue.value = if (keepCurrent && cur != null) listOf(cur) else emptyList()
        _currentIndex.value = if (keepCurrent && cur != null) 0 else -1
        player.clearMediaItems()
        if (keepCurrent && cur != null) {
            player.setMediaItem(mediaItem(cur))
            player.prepare()
        }
        persistQueue()
    }

    fun seekToIndex(index: Int) {
        if (index in _queue.value.indices) {
            flushStats(completed = false)
            player.seekTo(index, 0)
            player.play()
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying) pause() else player.play()
    }
    fun pause() {
        flushStats(completed = false)
        player.pause()
    }
    fun skipNext() {
        flushStats(completed = false)
        if (player.hasNextMediaItem() || _currentIndex.value < _queue.value.lastIndex) {
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
            else seekToIndex(_currentIndex.value + 1)
        } else {
            maybeExtendRadio()
        }
    }
    fun skipPrevious() {
        if (player.currentPosition > 3000) player.seekTo(0) else player.seekToPreviousMediaItem()
    }
    fun seekTo(positionMs: Long) {
        lastPositionMs = player.currentPosition
        player.seekTo(positionMs)
    }

    // --- radio extension -----------------------------------------------------

    private var extending = false
    private fun maybeExtendRadio() {
        if (!_autoplay.value || extending) return
        // Extend when we're at (or near) the last queued item.
        if (_currentIndex.value < _queue.value.lastIndex - 1) return
        val token = _watchContinuation.value
        val cur = currentTrack() ?: return
        extending = true
        scope.launch {
            try {
                val next = if (token.isNotBlank()) {
                    val w = session.watchNext(token)
                    _watchContinuation.value = w.QueueContinuation
                    w.Queue.map { Track.fromQueue(it, w.PlaylistID) }
                } else {
                    val w = session.watch(cur.videoId, cur.playlistId)
                    _watchContinuation.value = w.QueueContinuation
                    w.Queue.map { Track.fromQueue(it, w.PlaylistID) }
                }
                val existing = _queue.value.map { it.videoId }.toSet()
                val fresh = next.filter { it.videoId !in existing }
                if (fresh.isNotEmpty()) {
                    _queue.value = _queue.value + fresh
                    fresh.forEach { player.addMediaItem(mediaItem(it)) }
                    persistQueue()
                }
            } catch (_: Throwable) {
                // offline / auth — queue simply ends
            } finally {
                extending = false
            }
        }
    }

    private fun onQueueEnded() {
        if (_sleepMode.value == SleepMode.END_OF_QUEUE) setSleep(SleepMode.OFF, 0)
        if (_autoplay.value) maybeExtendRadio()
    }

    private fun maybePrefetchNext() {
        val nextIdx = _currentIndex.value + 1
        val next = _queue.value.getOrNull(nextIdx) ?: return
        if (downloadsDirFor(next.videoId) != null) return
        scope.launch(Dispatchers.IO) { resolver.prefetch(next.videoId) }
    }

    // --- stats -----------------------------------------------------------------

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(5000)
                if (::player.isInitialized && player.isPlaying) {
                    val pos = player.currentPosition
                    val delta = pos - lastPositionMs
                    if (delta in 1..7000) {
                        sessionPlayedMs += delta
                        flushStats(completed = false)
                    }
                    lastPositionMs = pos
                    applySleepFade()
                }
            }
        }
    }

    /** Flush accumulated play segment to Room (called on any pause/transition). */
    fun flushStats(completed: Boolean) {
        val cur = currentTrack() ?: return
        val played = sessionPlayedMs
        sessionPlayedMs = 0
        if (played <= 0) return
        val durationMs = runCatching { player.duration }.getOrDefault(C.TIME_UNSET)
            .takeIf { it > 0 } ?: 0L
        scope.launch {
            runCatching {
                db.playEventDao().insert(
                    PlayEventEntity(
                        videoId = cur.videoId, title = cur.title,
                        artist = cur.artists.joinToString(", ") { it.Name },
                        durationMs = durationMs, playedMs = played,
                        completed = completed, startedAt = System.currentTimeMillis() - played,
                    )
                )
            }
        }
    }

    // --- sleep timer -----------------------------------------------------------

    fun setSleep(mode: SleepMode, minutes: Int) {
        _sleepMode.value = mode
        sleepFade = true
        when (mode) {
            SleepMode.OFF -> {
                _sleepDeadlineMs.value = 0
                scope.launch { prefs.put("sleep_deadline_ms", 0L) }
                sleepAlarm?.cancel()
                if (::player.isInitialized) player.volume = 1f
            }
            SleepMode.MINUTES -> {
                val deadline = System.currentTimeMillis() + minutes * 60_000L
                _sleepDeadlineMs.value = deadline
                sleepAlarm?.schedule(deadline)
                scope.launch { prefs.put("sleep_deadline_ms", deadline) }
            }
            else -> {
                _sleepDeadlineMs.value = 0
                sleepAlarm?.cancel()
            }
        }
    }

    fun onSleepDeadlineReached() {
        setSleep(SleepMode.OFF, 0)
        pause()
        if (::player.isInitialized) player.volume = 1f
    }

    private fun applySleepFade() {
        if (_sleepMode.value != SleepMode.MINUTES || !sleepFade) return
        val remaining = _sleepDeadlineMs.value - System.currentTimeMillis()
        if (!::player.isInitialized) return
        player.volume = when {
            remaining <= 0 -> 0f
            remaining < 30_000 -> (remaining / 30_000f).coerceIn(0f, 1f)
            else -> 1f
        }
        if (remaining <= 0) onSleepDeadlineReached()
    }

    fun restoreSleepDeadline(deadlineMs: Long, mode: SleepMode) {
        if (deadlineMs <= System.currentTimeMillis()) {
            _sleepMode.value = SleepMode.OFF
            return
        }
        _sleepMode.value = mode
        _sleepDeadlineMs.value = deadlineMs
        sleepAlarm?.schedule(deadlineMs)
    }

    // --- persistence -----------------------------------------------------------

    private var persistJob: Job? = null
    fun persistQueue() {
        persistJob?.cancel()
        persistJob = scope.launch {
            prefs.put("queue_json", json.encodeToString(_queue.value.map { it.toPersisted() }))
            prefs.put("queue_index", _currentIndex.value)
            prefs.put("queue_position_ms", if (::player.isInitialized) player.currentPosition else 0L)
            prefs.put("watch_continuation", _watchContinuation.value)
        }
    }

    private suspend fun restoreQueue() {
        val remember = prefs.dtoPlaybackRemember()
        if (!remember) return
        val raw = prefs.stringFlow("queue_json", "").first()
        if (raw.isBlank()) return
        val tracks = runCatching {
            json.decodeFromString<List<PersistedTrack>>(raw).map { it.toTrack(downloadsDir) }
        }.getOrDefault(emptyList())
        if (tracks.isEmpty()) return
        _queue.value = tracks
        _watchContinuation.value = prefs.stringFlow("watch_continuation", "").first()
        val idx = prefs.intFlow("queue_index", 0).first()
        val pos = prefs.longFlow("queue_position_ms", 0L).first()
        runCatching {
            player.setMediaItems(tracks.map { mediaItem(it) }, idx.coerceIn(0, tracks.lastIndex), pos)
            player.prepare()
        }
    }

    private suspend fun AppPrefs.dtoPlaybackRemember(): Boolean =
        playback.first().rememberQueue

    // --- media items / downloads -------------------------------------------------

    fun downloadsDirFor(videoId: String): File? {
        val done = File(downloadsDir, videoId)
        return done.takeIf { it.exists() && it.length() > 0 }
    }

    fun mediaItem(track: Track): MediaItem {
        val local = downloadsDirFor(track.videoId)
        val uri = if (local != null) Uri.fromFile(local).toString()
            else "medio-stream://${track.videoId}"
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaId(track.videoId)
            .setMediaMetadata(
                androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artists.joinToString(", ") { it.Name })
                    .setAlbumTitle(track.album)
                    .build()
            )
            .build()
    }

    /** Set by the UI layer: invoked from the notification Like button. */
    @Volatile var onNotificationLike: (() -> Unit)? = null

    fun release() {
        flushStats(completed = false)
        tickerJob?.cancel()
        scope.cancel()
    }
}

private fun Track.toPersisted() = PersistedTrack(
    videoId = videoId, title = title,
    artist = artists.joinToString(", ") { it.Name },
    album = album, durationText = durationText,
    thumbUrl = thumbnails.maxByOrNull { it.Width }?.URL ?: "",
    playlistId = playlistId, setVideoId = setVideoId,
)

private fun PersistedTrack.toTrack(dir: File): Track = Track(
    videoId = videoId, title = title,
    artists = artist.split(", ").filter { it.isNotBlank() }.map { com.teamshryne.medio.core.model.Ref(Name = it) },
    album = album, durationText = durationText,
    thumbnails = thumbUrl.takeIf { it.isNotBlank() }?.let {
        listOf(com.teamshryne.medio.core.model.Thumb(URL = it, Width = 544, Height = 544))
    } ?: emptyList(),
    playlistId = playlistId, setVideoId = setVideoId,
)

/** Singleton access for UI + receivers (service-owned). */
object PlayerHolder {
    @Volatile var manager: PlayerManager? = null
}

/** Exact-alarm scheduling for the sleep timer (backstop if process dies). */
interface SleepAlarmScheduler {
    fun schedule(deadlineMs: Long)
    fun cancel()
}
