package com.teamshryne.medio.core.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "medio_prefs")

/** Image quality mode: controls which ladder entry Coil fetches per slot. */
enum class ImageQualityMode { DATA_SAVER, BALANCED, BEST_EXPERIENCE }

/** Per-surface target widths (dp) used by ThumbPicker in each mode. */
object ImageSlots {
    const val LIST = 48
    const val QUEUE = 56
    const val CARD = 180
    const val HERO = 320
    const val PLAYER = 420
    const val ARTIST_BANNER = 640
}

data class AppearanceSettings(
    val themeMode: String = "dark", // system | dark | light
    val amoled: Boolean = false,
    val dynamicColor: Boolean = false,
    val accent: String = "coral", // coral | violet | teal | amber | blue
)

data class PlaybackSettings(
    val audioQuality: String = "best", // best | data_saver (bitrate-capped resolve)
    val autoplayRadio: Boolean = true,
    val gapless: Boolean = true,
    val crossfadeSeconds: Int = 0,
    val normalizeVolume: Boolean = false,
    val rememberQueue: Boolean = true,
    val sleepDefaultMinutes: Int = 15,
    val sleepFadeOut: Boolean = true,
    val sleepEndOfTrack: Boolean = false,
)

data class CacheSettings(
    val maxBytesMb: Long = 512,
    val imageCacheMb: Long = 256,
    val ttlMultiplier: Float = 1f, // scales all response TTLs
    val prefetchNextTrack: Boolean = true,
    val cacheOnMetered: Boolean = true,
)

data class ImageSettings(
    val mode: ImageQualityMode = ImageQualityMode.BALANCED,
    val listWidth: Int = ImageSlots.LIST,
    val queueWidth: Int = ImageSlots.QUEUE,
    val cardWidth: Int = ImageSlots.CARD,
    val heroWidth: Int = ImageSlots.HERO,
    val playerWidth: Int = ImageSlots.PLAYER,
    val crossfadeArtwork: Boolean = true,
)

data class DownloadSettings(
    val wifiOnly: Boolean = false,
    val quality: String = "best", // best | data_saver
    val autoDownloadLiked: Boolean = false,
)

data class SyncSettings(
    val syncOnLogin: Boolean = true,
    val pushLocalLikesOnLogin: Boolean = false, // ask-first by default
    val syncLocalPlaylists: Boolean = false, // upload local playlists when logged in
    val hl: String = "en",
    val gl: String = "",
)

/**
 * Single DataStore-backed preferences holder. Every setting the UI
 * exposes lives here; streams are cold-start safe (defaults apply
 * before first emission).
 */
class AppPrefs(private val ds: DataStore<Preferences>) {

    constructor(context: Context) : this(context.applicationContext.dataStore)

    suspend fun put(key: String, value: String) {
        ds.edit { it[stringPreferencesKey(key)] = value }
    }
    suspend fun put(key: String, value: Boolean) {
        ds.edit { it[booleanPreferencesKey(key)] = value }
    }
    suspend fun put(key: String, value: Int) {
        ds.edit { it[intPreferencesKey(key)] = value }
    }
    suspend fun put(key: String, value: Long) {
        ds.edit { it[longPreferencesKey(key)] = value }
    }
    suspend fun put(key: String, value: Float) {
        ds.edit { it[floatPreferencesKey(key)] = value }
    }

    fun <T> flow(key: StringPreferencesKey, def: T): Flow<T> =
        ds.data.map { it[key] ?: def }
    fun boolFlow(key: String, def: Boolean): Flow<Boolean> =
        ds.data.map { it[booleanPreferencesKey(key)] ?: def }
    fun intFlow(key: String, def: Int): Flow<Int> =
        ds.data.map { it[intPreferencesKey(key)] ?: def }
    fun longFlow(key: String, def: Long): Flow<Long> =
        ds.data.map { it[longPreferencesKey(key)] ?: def }
    fun floatFlow(key: String, def: Float): Flow<Float> =
        ds.data.map { it[floatPreferencesKey(key)] ?: def }
    fun stringFlow(key: String, def: String): Flow<String> =
        ds.data.map { it[stringPreferencesKey(key)] ?: def }

    val appearance: Flow<AppearanceSettings> = ds.data.map { p ->
        AppearanceSettings(
            themeMode = p[stringPreferencesKey("theme_mode")] ?: "dark",
            amoled = p[booleanPreferencesKey("amoled")] ?: false,
            dynamicColor = p[booleanPreferencesKey("dynamic_color")] ?: false,
            accent = p[stringPreferencesKey("accent")] ?: "coral",
        )
    }

    val playback: Flow<PlaybackSettings> = ds.data.map { p ->
        PlaybackSettings(
            audioQuality = p[stringPreferencesKey("audio_quality")] ?: "best",
            autoplayRadio = p[booleanPreferencesKey("autoplay_radio")] ?: true,
            gapless = p[booleanPreferencesKey("gapless")] ?: true,
            crossfadeSeconds = p[intPreferencesKey("crossfade_s")] ?: 0,
            normalizeVolume = p[booleanPreferencesKey("normalize_volume")] ?: false,
            rememberQueue = p[booleanPreferencesKey("remember_queue")] ?: true,
            sleepDefaultMinutes = p[intPreferencesKey("sleep_default_min")] ?: 15,
            sleepFadeOut = p[booleanPreferencesKey("sleep_fade")] ?: true,
            sleepEndOfTrack = p[booleanPreferencesKey("sleep_end_track")] ?: false,
        )
    }

    val cache: Flow<CacheSettings> = ds.data.map { p ->
        CacheSettings(
            maxBytesMb = p[longPreferencesKey("cache_max_mb")] ?: 512L,
            imageCacheMb = p[longPreferencesKey("image_cache_mb")] ?: 256L,
            ttlMultiplier = p[floatPreferencesKey("ttl_mult")] ?: 1f,
            prefetchNextTrack = p[booleanPreferencesKey("prefetch_next")] ?: true,
            cacheOnMetered = p[booleanPreferencesKey("cache_metered")] ?: true,
        )
    }

    val images: Flow<ImageSettings> = ds.data.map { p ->
        val mode = runCatching {
            ImageQualityMode.valueOf(p[stringPreferencesKey("image_mode")] ?: "BALANCED")
        }.getOrDefault(ImageQualityMode.BALANCED)
        ImageSettings(
            mode = mode,
            listWidth = p[intPreferencesKey("img_list")] ?: ImageSlots.LIST,
            queueWidth = p[intPreferencesKey("img_queue")] ?: ImageSlots.QUEUE,
            cardWidth = p[intPreferencesKey("img_card")] ?: ImageSlots.CARD,
            heroWidth = p[intPreferencesKey("img_hero")] ?: ImageSlots.HERO,
            playerWidth = p[intPreferencesKey("img_player")] ?: ImageSlots.PLAYER,
            crossfadeArtwork = p[booleanPreferencesKey("img_crossfade")] ?: true,
        )
    }

    val downloads: Flow<DownloadSettings> = ds.data.map { p ->
        DownloadSettings(
            wifiOnly = p[booleanPreferencesKey("dl_wifi_only")] ?: false,
            quality = p[stringPreferencesKey("dl_quality")] ?: "best",
            autoDownloadLiked = p[booleanPreferencesKey("dl_auto_liked")] ?: false,
        )
    }

    val sync: Flow<SyncSettings> = ds.data.map { p ->
        SyncSettings(
            syncOnLogin = p[booleanPreferencesKey("sync_on_login")] ?: true,
            pushLocalLikesOnLogin = p[booleanPreferencesKey("sync_push_likes")] ?: false,
            syncLocalPlaylists = p[booleanPreferencesKey("sync_local_playlists")] ?: false,
            hl = p[stringPreferencesKey("hl")] ?: "en",
            gl = p[stringPreferencesKey("gl")] ?: "",
        )
    }

    /** Auth cookie header (app-private DataStore; never logged). */
    val cookieHeader: Flow<String> = stringFlow("auth_cookie", "")

    /** Visitor token persistence across restarts (continuations stay valid). */
    val visitorData: Flow<String> = stringFlow("visitor_data", "")

    suspend fun clearAll() = ds.edit { it.clear() }
}

suspend fun AppPrefs.visitorDataFirst(): String = visitorData.first()
suspend fun AppPrefs.cookieHeaderFirst(): String = cookieHeader.first()
suspend fun AppPrefs.syncFirst(): SyncSettings = sync.first()
