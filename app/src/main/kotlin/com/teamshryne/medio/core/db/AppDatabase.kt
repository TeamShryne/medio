package com.teamshryne.medio.core.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

// ---------------------------------------------------------------------------
// Response cache (screen data): key -> JSON body with per-type TTL.
// Screens read cache first (instant), then refresh in background
// (stale-while-revalidate). TTLs scale with CacheSettings.ttlMultiplier.
// ---------------------------------------------------------------------------
@Entity(tableName = "cache_entry", indices = [Index(value = ["type", "createdAt"])])
data class CacheEntryEntity(
    @PrimaryKey val cacheKey: String,
    val type: String, // home | search | artist | album | playlist | browse | watch | library | episode | podcast | charts | moods
    val body: String,
    val createdAt: Long,
    val lastAccess: Long,
)

@Dao
interface CacheDao {
    @Query("SELECT * FROM cache_entry WHERE cacheKey = :key")
    suspend fun get(key: String): CacheEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entry: CacheEntryEntity)

    @Query("UPDATE cache_entry SET lastAccess = :now WHERE cacheKey = :key")
    suspend fun touch(key: String, now: Long)

    @Query("DELETE FROM cache_entry WHERE type = :type")
    suspend fun deleteType(type: String)

    @Query("DELETE FROM cache_entry")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) AS count, COALESCE(SUM(LENGTH(body)),0) AS bytes FROM cache_entry")
    suspend fun stats(): CacheStats?

    @Query("SELECT SUM(LENGTH(body)) FROM cache_entry WHERE type = :type")
    suspend fun bytesOf(type: String): Long?

    @Query("DELETE FROM cache_entry WHERE cacheKey IN (SELECT cacheKey FROM cache_entry ORDER BY lastAccess ASC LIMIT :count)")
    suspend fun evictOldest(count: Int)
}

data class CacheStats(val count: Int = 0, val bytes: Long = 0)

// ---------------------------------------------------------------------------
// Play events — the single source for stats. Written incrementally by
// StatsTracker (every 5s segment + on track change), so even a kill
// mid-track loses at most one segment. A "play" counts when a session
// for a video accumulates >= 30s OR >= 50% of duration (whichever is
// smaller) — YouTube-like counting, immune to accidental skips.
// ---------------------------------------------------------------------------
@Entity(tableName = "play_event", indices = [Index(value = ["videoId", "startedAt"])])
data class PlayEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val playedMs: Long,
    val completed: Boolean, // reached >=90% or ended naturally
    val startedAt: Long,
)

@Dao
interface PlayEventDao {
    @Insert suspend fun insert(e: PlayEventEntity): Long

    @Query("SELECT * FROM play_event ORDER BY startedAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<PlayEventEntity>

    @Query("SELECT COALESCE(SUM(playedMs),0) FROM play_event WHERE startedAt >= :since")
    suspend fun playedMsSince(since: Long): Long

    @Query("SELECT COUNT(*) FROM play_event WHERE startedAt >= :since AND (playedMs >= 30000 OR (durationMs > 0 AND playedMs * 2 >= durationMs))")
    suspend fun playCountSince(since: Long): Int

    @Query("SELECT artist, COUNT(*) AS plays, SUM(playedMs) AS ms FROM play_event WHERE startedAt >= :since AND artist != '' GROUP BY artist ORDER BY plays DESC LIMIT :limit")
    suspend fun topArtists(since: Long, limit: Int): List<ArtistStat>

    @Query("SELECT videoId, title, artist, COUNT(*) AS plays, SUM(playedMs) AS ms FROM play_event WHERE startedAt >= :since GROUP BY videoId ORDER BY plays DESC LIMIT :limit")
    suspend fun topTracks(since: Long, limit: Int): List<TrackStat>

    @Query("SELECT COUNT(DISTINCT videoId) FROM play_event WHERE startedAt >= :since")
    suspend fun uniqueTracksSince(since: Long): Int

    @Query("SELECT CAST(strftime('%w', startedAt/1000, 'unixepoch') AS INTEGER) AS dow, SUM(playedMs) AS ms FROM play_event WHERE startedAt >= :since GROUP BY dow")
    suspend fun byWeekday(since: Long): List<WeekdayStat>

    @Query("DELETE FROM play_event WHERE startedAt < :before")
    suspend fun pruneOlderThan(before: Long): Int
}

data class ArtistStat(val artist: String, val plays: Int, val ms: Long)
data class TrackStat(val videoId: String, val title: String, val artist: String, val plays: Int, val ms: Long)
data class WeekdayStat(val dow: Int, val ms: Long)

// ---------------------------------------------------------------------------
// Local library + sync.
//
// Origin model (see SyncRepository):
//  - REMOTE rows mirror the signed-in YT Music library (source of truth
//    while logged in). Pull replaces them wholesale per collection.
//  - LOCAL rows are device-only likes/playlists created while
//    anonymous/offline. They stay fully usable offline.
//  - pendingSync=1 marks a local change not yet pushed. On login the
//    user chooses whether to push pending likes (default: ask, never
//    silent) and local playlists upload only if the setting allows.
//    Until pushed, local and remote coexist side by side in the UI
//    (remote sections first, then "On this device" sections).
// ---------------------------------------------------------------------------
const val ORIGIN_LOCAL = "LOCAL"
const val ORIGIN_REMOTE = "REMOTE"

@Entity(tableName = "liked_song", indices = [Index(value = ["videoId"], unique = true)])
data class LikedSongEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationText: String,
    val thumbUrl: String,
    val likedAt: Long,
    val origin: String, // LOCAL | REMOTE
    val pendingSync: Boolean = false, // local like not yet pushed to YTM
)

@Dao
interface LikedDao {
    @Query("SELECT * FROM liked_song ORDER BY likedAt DESC")
    fun observeAll(): Flow<List<LikedSongEntity>>

    @Query("SELECT * FROM liked_song ORDER BY likedAt DESC")
    suspend fun all(): List<LikedSongEntity>

    @Query("SELECT COUNT(*) FROM liked_song WHERE pendingSync = 1")
    suspend fun pendingCount(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM liked_song WHERE videoId = :id)")
    suspend fun isLiked(id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: LikedSongEntity)

    @Query("DELETE FROM liked_song WHERE videoId = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM liked_song WHERE origin = 'REMOTE'")
    suspend fun deleteRemote()

    @Query("UPDATE liked_song SET pendingSync = 0 WHERE videoId = :id")
    suspend fun markSynced(id: String)
}

@Entity(tableName = "local_playlist")
data class LocalPlaylistEntity(
    @PrimaryKey val id: String, // UUID locally; remote playlistId once synced
    val name: String,
    val description: String = "",
    val coverUrl: String = "",
    val remoteId: String? = null, // PL… once uploaded/synced from YTM
    val origin: String = ORIGIN_LOCAL,
    val editable: Boolean = true, // false for auto playlists (Liked Music etc.)
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "playlist_track", indices = [Index(value = ["playlistId", "position"])])
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val playlistId: String,
    val videoId: String,
    val title: String,
    val artist: String,
    val durationText: String = "",
    val thumbUrl: String = "",
    val setVideoId: String = "", // YTM entry id for remove/move (synced playlists)
    val position: Int,
)

@Dao
interface LocalPlaylistDao {
    @Query("SELECT * FROM local_playlist ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<LocalPlaylistEntity>>

    @Query("SELECT * FROM local_playlist WHERE id = :id")
    suspend fun byId(id: String): LocalPlaylistEntity?

    @Query("SELECT * FROM local_playlist WHERE remoteId = :remoteId")
    suspend fun byRemoteId(remoteId: String): LocalPlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(p: LocalPlaylistEntity)

    @Query("DELETE FROM local_playlist WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM playlist_track WHERE playlistId = :pid ORDER BY position ASC")
    fun observeTracks(pid: String): Flow<List<PlaylistTrackEntity>>

    @Query("SELECT * FROM playlist_track WHERE playlistId = :pid ORDER BY position ASC")
    suspend fun tracks(pid: String): List<PlaylistTrackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTracks(tracks: List<PlaylistTrackEntity>)

    @Query("DELETE FROM playlist_track WHERE playlistId = :pid")
    suspend fun deleteTracks(pid: String)

    @Query("DELETE FROM playlist_track WHERE playlistId = :pid AND videoId = :vid")
    suspend fun deleteTrack(pid: String, vid: String)
}

/** Saved albums / podcasts / playlists (remote like state + local mirror). */
@Entity(tableName = "saved_collection", indices = [Index(value = ["browseId"], unique = true)])
data class SavedCollectionEntity(
    @PrimaryKey val browseId: String, // MPREb… album | MPSP… podcast | VL… playlist
    val kind: String, // ALBUM | PODCAST | PLAYLIST
    val title: String,
    val subtitle: String = "",
    val thumbUrl: String = "",
    val remoteSaved: Boolean = false,
    val origin: String = ORIGIN_LOCAL,
    val pendingSync: Boolean = false,
    val savedAt: Long,
)

@Dao
interface SavedDao {
    @Query("SELECT * FROM saved_collection ORDER BY savedAt DESC")
    fun observeAll(): Flow<List<SavedCollectionEntity>>

    @Query("SELECT * FROM saved_collection WHERE browseId = :id")
    suspend fun byId(id: String): SavedCollectionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: SavedCollectionEntity)

    @Query("DELETE FROM saved_collection WHERE browseId = :id")
    suspend fun delete(id: String)
}

@Entity(tableName = "followed_artist", indices = [Index(value = ["channelId"], unique = true)])
data class FollowedArtistEntity(
    @PrimaryKey val channelId: String,
    val name: String,
    val thumbUrl: String = "",
    val origin: String = ORIGIN_REMOTE,
    val followedAt: Long,
)

@Dao
interface FollowedDao {
    @Query("SELECT * FROM followed_artist ORDER BY followedAt DESC")
    fun observeAll(): Flow<List<FollowedArtistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: FollowedArtistEntity)

    @Query("DELETE FROM followed_artist WHERE channelId = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM followed_artist WHERE origin = 'REMOTE'")
    suspend fun deleteRemote()
}

// ---------------------------------------------------------------------------
// Downloads: one row per track. File lives in filesDir/downloads/<videoId>
// (+ .part while downloading for range resume).
// ---------------------------------------------------------------------------
const val DL_QUEUED = "QUEUED"
const val DL_DOWNLOADING = "DOWNLOADING"
const val DL_PAUSED = "PAUSED"
const val DL_DONE = "DONE"
const val DL_FAILED = "FAILED"
const val DL_CANCELLED = "CANCELLED"

@Entity(tableName = "download", indices = [Index(value = ["videoId"], unique = true)])
data class DownloadEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val thumbUrl: String = "",
    val fileName: String,
    val status: String = DL_QUEUED,
    val bytesDownloaded: Long = 0,
    val totalBytes: Long = -1,
    val error: String = "",
    val createdAt: Long,
    val completedAt: Long = 0,
)

@Dao
interface DownloadDao {
    @Query("SELECT * FROM download ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM download WHERE videoId = :id")
    suspend fun byId(id: String): DownloadEntity?

    @Query("SELECT * FROM download WHERE status IN ('QUEUED','DOWNLOADING') ORDER BY createdAt ASC")
    suspend fun active(): List<DownloadEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: DownloadEntity)

    @Query("UPDATE download SET status = :status, bytesDownloaded = :bytes, totalBytes = :total, error = :error WHERE videoId = :id")
    suspend fun updateProgress(id: String, status: String, bytes: Long, total: Long, error: String)

    @Query("DELETE FROM download WHERE videoId = :id")
    suspend fun delete(id: String)
}

// ---------------------------------------------------------------------------
// Pending sync operations (offline queue, FIFO). Replayed on login /
// connectivity restore by SyncRepository.
// ---------------------------------------------------------------------------
@Entity(tableName = "sync_op")
data class SyncOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String, // LIKE | UNLIKE | SAVE | UNSAVE
    val targetId: String, // videoId for LIKE/UNLIKE, playlistId for SAVE/UNSAVE
    val isVideo: Boolean = true,
    val createdAt: Long,
    val attempts: Int = 0,
)

@Dao
interface SyncOpDao {
    @Insert suspend fun insert(op: SyncOpEntity)

    @Query("SELECT * FROM sync_op ORDER BY id ASC")
    suspend fun pending(): List<SyncOpEntity>

    @Query("DELETE FROM sync_op WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE sync_op SET attempts = attempts + 1 WHERE id = :id")
    suspend fun bump(id: Long)
}

@Database(
    entities = [
        CacheEntryEntity::class, PlayEventEntity::class, LikedSongEntity::class,
        LocalPlaylistEntity::class, PlaylistTrackEntity::class, SavedCollectionEntity::class,
        FollowedArtistEntity::class, DownloadEntity::class, SyncOpEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
@TypeConverters()
abstract class AppDatabase : RoomDatabase() {
    abstract fun cacheDao(): CacheDao
    abstract fun playEventDao(): PlayEventDao
    abstract fun likedDao(): LikedDao
    abstract fun playlistDao(): LocalPlaylistDao
    abstract fun savedDao(): SavedDao
    abstract fun followedDao(): FollowedDao
    abstract fun downloadDao(): DownloadDao
    abstract fun syncOpDao(): SyncOpDao
}
