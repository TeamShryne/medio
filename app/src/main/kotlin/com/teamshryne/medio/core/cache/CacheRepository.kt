package com.teamshryne.medio.core.cache

import com.teamshryne.medio.core.db.CacheDao
import com.teamshryne.medio.core.db.CacheEntryEntity
import com.teamshryne.medio.core.prefs.CacheSettings
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Screen-data response cache (Room). Stale-while-revalidate:
 * [get] returns the cached body even when stale (UI shows it instantly
 * and refreshes in background); [isFresh] decides whether a refresh
 * is needed at all. TTLs per type, scaled by the user's multiplier,
 * with LRU eviction against the configured byte budget.
 */
@Singleton
class CacheRepository @Inject constructor(
    db: com.teamshryne.medio.core.db.AppDatabase,
    private val json: Json,
) {
    private val dao: CacheDao = db.cacheDao()
    private fun ttlMs(type: String, settings: CacheSettings): Long {
        val base = when (type) {
            "home" -> 15L * 60 * 1000
            "search", "suggestions" -> 30L * 60 * 1000
            "artist", "album", "playlist", "podcast", "episode" -> 60L * 60 * 1000
            "browse", "charts", "moods", "explore" -> 30L * 60 * 1000
            "library", "account" -> 5L * 60 * 1000
            "watch" -> 10L * 60 * 1000
            "lyrics" -> 24L * 60 * 60 * 1000
            "comments" -> 5L * 60 * 1000
            else -> 15L * 60 * 1000
        }
        return (base * settings.ttlMultiplier).toLong()
    }

    suspend fun get(key: String): String? {
        val e = dao.get(key) ?: return null
        dao.touch(key, System.currentTimeMillis())
        return e.body
    }

    suspend fun isFresh(key: String, type: String, settings: CacheSettings): Boolean {
        val e = dao.get(key) ?: return false
        return System.currentTimeMillis() - e.createdAt < ttlMs(type, settings)
    }

    suspend fun <T> getDecoded(key: String, serializer: kotlinx.serialization.KSerializer<T>): T? {
        val body = get(key) ?: return null
        return runCatching { json.decodeFromString(serializer, body) }.getOrNull()
    }

    suspend fun put(key: String, type: String, body: String, settings: CacheSettings) {
        val now = System.currentTimeMillis()
        dao.put(CacheEntryEntity(cacheKey = key, type = type, body = body, createdAt = now, lastAccess = now))
        enforceBudget(settings)
    }

    suspend fun <T> putEncoded(key: String, type: String, value: T, serializer: kotlinx.serialization.KSerializer<T>, settings: CacheSettings) {
        put(key, type, json.encodeToString(serializer, value), settings)
    }

    private suspend fun enforceBudget(settings: CacheSettings) {
        val maxBytes = settings.maxBytesMb * 1024 * 1024
        var stats = dao.stats() ?: return
        var guard = 0
        while (stats.bytes > maxBytes && stats.count > 0 && guard < 64) {
            val evict = minOf(stats.count, maxOf(1, ((stats.bytes - maxBytes) / 65536).toInt()))
            dao.evictOldest(evict)
            stats = dao.stats() ?: return
            guard++
        }
    }

    suspend fun typeBytes(type: String): Long = dao.bytesOf(type) ?: 0L
    suspend fun totalBytes(): Long = dao.stats()?.bytes ?: 0L
    suspend fun clearType(type: String) = dao.deleteType(type)
    suspend fun clearAll() = dao.clearAll()
}
