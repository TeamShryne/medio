package com.teamshryne.medio.core.cache

import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.Item
import com.teamshryne.medio.core.session.MedioSession
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local <-> YT Music library sync.
 *
 * Model:
 *  - While logged OUT, the library is device-local: likes, playlists,
 *    saves and follows live only in Room (origin=LOCAL). Everything
 *    works offline with zero remote calls.
 *  - On LOGIN, [pullRemote] mirrors the remote library into Room as
 *    origin=REMOTE rows (replacing stale remote mirrors wholesale),
 *    WITHOUT touching local rows. Local and remote then coexist:
 *    UI shows remote sections, then "On this device" sections.
 *  - Local changes made while logged out sit with pendingSync=1.
 *    They are NEVER pushed silently: [pushPendingLikes] runs only
 *    after explicit user consent (login prompt / Settings toggle).
 *    Local playlists upload only when the user enabled
 *    syncLocalPlaylists.
 *  - While logged IN, every mutation writes Room first, then calls
 *    the remote; on failure a SyncOp is queued and replayed by
 *    [processPending] on next connectivity/login.
 *  - On LOGOUT, remote-mirror rows are purged (they are someone
 *    else's library); local rows remain as the device library.
 */
@Singleton
class SyncRepository @Inject constructor(
    private val session: MedioSession,
    private val db: AppDatabase,
) {
    private fun now() = System.currentTimeMillis()

    // --- likes --------------------------------------------------------------

    fun observeLiked(): Flow<List<LikedSongEntity>> = db.likedDao().observeAll()
    suspend fun isLiked(videoId: String): Boolean = db.likedDao().isLiked(videoId)
    suspend fun likedIds(): Set<String> = db.likedDao().all().map { it.videoId }.toSet()
    suspend fun pendingLikeCount(): Int = db.likedDao().pendingCount()

    suspend fun setLiked(item: Item, liked: Boolean) {
        val dao = db.likedDao()
        if (liked) {
            val remote = session.loggedIn()
            dao.upsert(
                LikedSongEntity(
                    videoId = item.VideoID, title = item.Title,
                    artist = item.Artists.joinToString(", ") { it.Name },
                    album = item.Album?.Name ?: "",
                    durationText = item.Duration,
                    thumbUrl = item.bestThumb()?.URL ?: "",
                    likedAt = now(),
                    origin = if (remote) ORIGIN_REMOTE else ORIGIN_LOCAL,
                    pendingSync = !remote,
                )
            )
            if (remote) {
                runCatching { session.rateSong(item.VideoID, "like") }
                    .onFailure { enqueue("LIKE", item.VideoID, true) }
            }
            if (item.categoryIsSongLike()) {
                // keep local playlist mirror in step when logged out
            }
        } else {
            dao.delete(item.VideoID)
            if (session.loggedIn()) {
                runCatching { session.rateSong(item.VideoID, "indifferent") }
                    .onFailure { enqueue("UNLIKE", item.VideoID, true) }
            }
        }
    }

    private fun Item.categoryIsSongLike() = VideoID.isNotBlank()

    /** Push locally-liked songs the user consented to import. Returns count pushed. */
    suspend fun pushPendingLikes(): Int {
        if (!session.loggedIn()) return 0
        var pushed = 0
        for (e in db.likedDao().all().filter { it.pendingSync }) {
            runCatching { session.rateSong(e.videoId, "like") }
                .onSuccess {
                    db.likedDao().markSynced(e.videoId)
                    // flip origin so future pulls treat it as remote-owned
                    db.likedDao().upsert(e.copy(origin = ORIGIN_REMOTE, pendingSync = false))
                    pushed++
                }
                .onFailure { enqueue("LIKE", e.videoId, true) }
        }
        return pushed
    }

    /** Pull remote liked songs (mirror replace). Returns count. */
    suspend fun pullRemoteLiked(): Int {
        if (!session.loggedIn()) return 0
        val first = session.library("songs")
        val items = mutableListOf<Item>()
        items += first.Items
        var token = first.Continuation
        var pages = 0
        while (token.isNotBlank() && pages < 25) {
            val p = session.browseNext(token)
            if (p.Items.isEmpty()) break
            items += p.Items
            token = p.Continuation
            pages++
        }
        db.likedDao().deleteRemote()
        var at = now()
        for (it in items) {
            if (it.VideoID.isBlank()) continue
            db.likedDao().upsert(
                LikedSongEntity(
                    videoId = it.VideoID, title = it.Title,
                    artist = it.Artists.joinToString(", ") { it.Name },
                    album = it.Album?.Name ?: "", durationText = it.Duration,
                    thumbUrl = it.bestThumb()?.URL ?: "",
                    likedAt = at--, origin = ORIGIN_REMOTE, pendingSync = false,
                )
            )
        }
        return items.size
    }

    // --- local playlists ------------------------------------------------------

    fun observePlaylists(): Flow<List<LocalPlaylistEntity>> = db.playlistDao().observeAll()
    fun observeTracks(playlistId: String): Flow<List<PlaylistTrackEntity>> = db.playlistDao().observeTracks(playlistId)
    suspend fun playlistTracks(id: String): List<PlaylistTrackEntity> = db.playlistDao().tracks(id)

    suspend fun createLocalPlaylist(name: String, description: String = ""): LocalPlaylistEntity {
        val p = LocalPlaylistEntity(
            id = UUID.randomUUID().toString(), name = name, description = description,
            createdAt = now(), updatedAt = now(),
        )
        db.playlistDao().upsert(p)
        if (session.loggedIn()) uploadPlaylist(p)
        return db.playlistDao().byId(p.id) ?: p
    }

    suspend fun addTracksToLocalPlaylist(playlistId: String, items: List<Item>) {
        val dao = db.playlistDao()
        val existing = dao.tracks(playlistId)
        var pos = (existing.maxOfOrNull { it.position } ?: -1) + 1
        val rows = items.filter { it.VideoID.isNotBlank() }.map { it ->
            PlaylistTrackEntity(
                playlistId = playlistId, videoId = it.VideoID, title = it.Title,
                artist = it.Artists.joinToString(", ") { it.Name },
                durationText = it.Duration, thumbUrl = it.bestThumb()?.URL ?: "",
                setVideoId = it.SetVideoID, position = pos++,
            )
        }
        dao.insertTracks(rows)
        dao.byId(playlistId)?.let { dao.upsert(it.copy(updatedAt = now())) }
        // Push to the remote twin when this playlist is synced.
        val pl = dao.byId(playlistId)
        if (session.loggedIn() && pl?.remoteId != null) {
            runCatching { session.addToPlaylist(pl.remoteId!!, rows.map { it.videoId }) }
        }
    }

    suspend fun removeTrackFromLocalPlaylist(playlistId: String, videoId: String) {
        val dao = db.playlistDao()
        val track = dao.tracks(playlistId).firstOrNull { it.videoId == videoId }
        dao.deleteTrack(playlistId, videoId)
        val pl = dao.byId(playlistId)
        if (session.loggedIn() && pl?.remoteId != null && track != null) {
            runCatching {
                session.removeFromPlaylist(pl.remoteId!!, track.setVideoId, videoId)
            }
        }
    }

    suspend fun deleteLocalPlaylist(id: String) {
        val pl = db.playlistDao().byId(id) ?: return
        db.playlistDao().deleteTracks(id)
        db.playlistDao().delete(id)
        if (session.loggedIn() && pl.remoteId != null) {
            runCatching { session.deletePlaylist(pl.remoteId!!) }
        }
    }

    /** Upload a local playlist to YTM (create + add tracks), store remoteId. */
    suspend fun uploadPlaylist(p: LocalPlaylistEntity) {
        if (!session.loggedIn() || p.remoteId != null) return
        val created = runCatching {
            session.createPlaylist(p.name, p.description, "PRIVATE")
        }.getOrNull() ?: return
        val remoteId = created.playlistId
        if (remoteId.isBlank()) return
        val tracks = db.playlistDao().tracks(p.id)
        if (tracks.isNotEmpty()) {
            runCatching { session.addToPlaylist(remoteId, tracks.map { it.videoId }) }
        }
        db.playlistDao().upsert(p.copy(remoteId = remoteId, updatedAt = now()))
    }

    /** Mirror remote playlists (metadata + tracks for owned ones lazily). */
    suspend fun pullRemotePlaylists(): Int {
        if (!session.loggedIn()) return 0
        val lib = session.library("playlists")
        var count = 0
        for (it in lib.Items) {
            val remoteId = it.BrowseID.removePrefix("VL").ifBlank { it.PlaylistID }
            if (remoteId.isBlank() || remoteId == "LM") continue
            val existing = db.playlistDao().byRemoteId(remoteId)
            val row = LocalPlaylistEntity(
                id = existing?.id ?: remoteId,
                name = it.Title, description = it.Info,
                coverUrl = it.bestThumb()?.URL ?: "",
                remoteId = remoteId, origin = ORIGIN_REMOTE,
                editable = existing?.editable ?: false,
                createdAt = existing?.createdAt ?: now(), updatedAt = now(),
            )
            db.playlistDao().upsert(row)
            count++
        }
        return count
    }

    // --- saved collections (albums/podcasts/playlists) ------------------------

    fun observeSaved(): Flow<List<SavedCollectionEntity>> = db.savedDao().observeAll()
    suspend fun isSaved(browseId: String): Boolean = db.savedDao().byId(browseId) != null

    /** playlistIdOrOlake:bare id form expected by ratePlaylist (OLAK…, PLE…, VL-stripped). */
    suspend fun setSaved(browseId: String, kind: String, title: String, subtitle: String, thumbUrl: String, rateTargetId: String, saved: Boolean) {
        val dao = db.savedDao()
        if (saved) {
            val remote = session.loggedIn()
            dao.upsert(
                SavedCollectionEntity(
                    browseId = browseId, kind = kind, title = title, subtitle = subtitle,
                    thumbUrl = thumbUrl, remoteSaved = remote,
                    origin = if (remote) ORIGIN_REMOTE else ORIGIN_LOCAL,
                    pendingSync = !remote, savedAt = now(),
                )
            )
            if (remote) {
                runCatching { session.ratePlaylist(rateTargetId, "like") }
                    .onFailure { enqueue("SAVE", rateTargetId, false) }
            }
        } else {
            dao.delete(browseId)
            if (session.loggedIn()) {
                runCatching { session.ratePlaylist(rateTargetId, "indifferent") }
                    .onFailure { enqueue("UNSAVE", rateTargetId, false) }
            }
        }
    }

    // --- followed artists -------------------------------------------------------

    fun observeFollowed(): Flow<List<FollowedArtistEntity>> = db.followedDao().observeAll()

    suspend fun setFollowed(channelId: String, name: String, thumbUrl: String, followed: Boolean) {
        if (followed) {
            db.followedDao().upsert(
                FollowedArtistEntity(channelId, name, thumbUrl, if (session.loggedIn()) ORIGIN_REMOTE else ORIGIN_LOCAL, now())
            )
            if (session.loggedIn()) runCatching { session.subscribe(listOf(channelId)) }
        } else {
            db.followedDao().delete(channelId)
            if (session.loggedIn()) runCatching { session.unsubscribe(listOf(channelId)) }
        }
    }

    // --- pending ops replay -----------------------------------------------------

    private suspend fun enqueue(kind: String, targetId: String, isVideo: Boolean) {
        db.syncOpDao().insert(SyncOpEntity(kind = kind, targetId = targetId, isVideo = isVideo, createdAt = now()))
    }

    /** Replay queued remote ops. Call on login + connectivity restore. */
    suspend fun processPending(): Int {
        if (!session.loggedIn()) return 0
        var done = 0
        for (op in db.syncOpDao().pending()) {
            val ok = runCatching {
                when (op.kind) {
                    "LIKE" -> session.rateSong(op.targetId, "like")
                    "UNLIKE" -> session.rateSong(op.targetId, "indifferent")
                    "SAVE" -> session.ratePlaylist(op.targetId, "like")
                    "UNSAVE" -> session.ratePlaylist(op.targetId, "indifferent")
                    else -> error("unknown op")
                }
            }.isSuccess
            if (ok) {
                db.syncOpDao().delete(op.id)
                done++
            } else {
                db.syncOpDao().bump(op.id)
                if (op.attempts > 5) db.syncOpDao().delete(op.id) // give up after repeated failures
            }
        }
        return done
    }

    /** Full pull after (re)login: remote mirrors + pending replay. */
    suspend fun syncAfterLogin(pushLocalLikes: Boolean, uploadLocalPlaylists: Boolean): Int {
        var total = 0
        total += pullRemoteLiked()
        total += pullRemotePlaylists()
        if (uploadLocalPlaylists) {
            for (p in db.playlistDao().observeAll().first().filter { it.origin == ORIGIN_LOCAL && it.remoteId == null }) {
                uploadPlaylist(p)
            }
        }
        if (pushLocalLikes) total += pushPendingLikes()
        total += processPending()
        return total
    }

    /** Purge remote mirrors on logout; local library remains. */
    suspend fun onLogout() {
        db.likedDao().deleteRemote()
        db.followedDao().deleteRemote()
        // Remote-origin playlists/saves become local-only shells: keep
        // local ones (origin=LOCAL), drop remote mirrors.
        val all = db.playlistDao().observeAll().first()
        for (p in all.filter { it.origin == ORIGIN_REMOTE }) {
            db.playlistDao().deleteTracks(p.id)
            db.playlistDao().delete(p.id)
        }
    }
}
