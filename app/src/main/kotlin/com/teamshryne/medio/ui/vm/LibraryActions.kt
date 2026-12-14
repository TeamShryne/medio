package com.teamshryne.medio.ui.vm

import android.content.Context
import com.teamshryne.medio.core.cache.SyncRepository
import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.*
import com.teamshryne.medio.core.session.MedioSession
import com.teamshryne.medio.playback.DownloadManager
import com.teamshryne.medio.playback.PlayerHolder
import com.teamshryne.medio.ui.components.awaitManager
import com.teamshryne.medio.ui.components.ensureService
import kotlinx.coroutines.flow.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * All library mutation actions from the UI, routed through
 * SyncRepository so local DB + remote stay consistent (and queue
 * offline ops when the network/auth is unavailable).
 */
@Singleton
class LibraryActions @Inject constructor(
    private val session: MedioSession,
    private val sync: SyncRepository,
    private val db: AppDatabase,
    private val downloads: DownloadManager,
    private val prefs: com.teamshryne.medio.core.prefs.AppPrefs,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: Context,
) {
    suspend fun isLiked(videoId: String): Boolean = sync.isLiked(videoId)
    fun likedIdsFlow(): Flow<Set<String>> =
        sync.observeLiked().map { list -> list.map { it.videoId }.toSet() }

    suspend fun toggleLike(item: Item) {
        val now = sync.isLiked(item.VideoID)
        sync.setLiked(item, !now)
        if (!now && item.VideoID.isNotBlank()) {
            val dl = prefs.downloads.first()
            if (dl.autoDownloadLiked) {
                downloads.enqueue(appContext, Track.fromItem(item), dl.wifiOnly, if (dl.quality == "data_saver") 128 else Int.MAX_VALUE)
            }
        }
    }

    /** Save/remove album (MPREb…), podcast (MPSP…), or playlist (VL…) to library. */
    suspend fun toggleSave(item: Item, rateTargetId: String) {
        val browseId = item.BrowseID
        val kind = when (item.Category) {
            Cat.ALBUM -> "ALBUM"
            Cat.PODCAST -> "PODCAST"
            else -> "PLAYLIST"
        }
        val saved = sync.isSaved(browseId)
        sync.setSaved(
            browseId = browseId, kind = kind, title = item.Title,
            subtitle = item.subtitleText(),
            thumbUrl = item.bestThumb()?.URL ?: "",
            rateTargetId = rateTargetId, saved = !saved,
        )
    }

    suspend fun isSaved(browseId: String): Boolean = sync.isSaved(browseId)
    fun savedFlow(): Flow<List<SavedCollectionEntity>> = sync.observeSaved()
    fun followedFlow(): Flow<List<FollowedArtistEntity>> = sync.observeFollowed()

    suspend fun toggleFollow(channelId: String, name: String, thumbUrl: String) {
        val followed = sync.observeFollowed().first().any { it.channelId == channelId }
        sync.setFollowed(channelId, name, thumbUrl, !followed)
    }

    suspend fun playItem(context: Context, item: Item) {
        ensureService(context)
        val mgr = awaitManager() ?: return
        val track = Track.fromItem(item)
        if (track.videoId.isBlank()) return
        context.startService(android.content.Intent(context, com.teamshryne.medio.playback.PlaybackService::class.java))
        mgr.playTracks(listOf(track), 0, watchContinuation = "", autoplay = true)
    }

    /** Play a list (album/playlist/artist top songs) from [startIndex]. */
    suspend fun playList(context: Context, items: List<Item>, startIndex: Int = 0, playlistContext: String = "", watchContinuation: String = "") {
        ensureService(context)
        val mgr = awaitManager() ?: return
        val tracks = items.filter { it.VideoID.isNotBlank() }.map { Track.fromItem(it, playlistContext) }
        if (tracks.isEmpty()) return
        mgr.playTracks(tracks, startIndex.coerceIn(0, tracks.lastIndex), watchContinuation, autoplay = true)
    }

    suspend fun playRadio(context: Context, seedVideoId: String, playlistId: String = "") {
        ensureService(context)
        val mgr = awaitManager() ?: return
        val w = session.watch(seedVideoId, playlistId)
        val tracks = w.Queue.map { Track.fromQueue(it, w.PlaylistID) }
        if (tracks.isEmpty()) return
        mgr.playTracks(tracks, 0, w.QueueContinuation, autoplay = true)
    }

    fun playNext(item: Item) {
        val mgr = PlayerHolder.manager ?: return
        mgr.playNext(Track.fromItem(item))
    }

    fun addToQueue(item: Item) {
        val mgr = PlayerHolder.manager ?: return
        mgr.addToQueueEnd(Track.fromItem(item))
    }

    suspend fun download(context: Context, item: Item, wifiOnly: Boolean, maxBitrateKbps: Int) {
        downloads.enqueue(context, Track.fromItem(item), wifiOnly, maxBitrateKbps)
    }

    suspend fun createLocalPlaylist(name: String): LocalPlaylistEntity = sync.createLocalPlaylist(name)

    suspend fun listPlaylists(): List<LocalPlaylistEntity> = sync.observePlaylists().first()

    suspend fun addItemsToPlaylistByIds(playlistId: String, videoIds: List<String>) {
        // Resolve through the playlist-add API first (remote playlists),
        // then mirror locally when the target is a local playlist.
        val local = sync.observePlaylists().first().firstOrNull { it.id == playlistId || it.remoteId == playlistId }
        if (local != null) {
            val items = videoIds.map { vid -> Item(Category = Cat.SONG, Title = vid, VideoID = vid) }
            sync.addTracksToLocalPlaylist(local.id, items)
        } else {
            session.addToPlaylist(playlistId, videoIds)
        }
    }

    suspend fun playlistTracks(playlistId: String): List<Item> {
        val v = session.playlist(playlistId)
        return v.Tracks
    }

    suspend fun addItemsToPlaylist(playlistId: String, items: List<Item>) {
        sync.addTracksToLocalPlaylist(playlistId, items)
    }

    fun observeDownloads(): Flow<List<DownloadEntity>> = db.downloadDao().observeAll()
    suspend fun deleteDownload(videoId: String) = downloads.delete(videoId)

    suspend fun deleteLocalPlaylist(id: String) = sync.deleteLocalPlaylist(id)
}
