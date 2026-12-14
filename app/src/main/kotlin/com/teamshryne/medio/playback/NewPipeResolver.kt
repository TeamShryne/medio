package com.teamshryne.medio.playback

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NPRequest
import org.schabi.newpipe.extractor.downloader.Response as NPResponse
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** OkHttp-backed NewPipe downloader (the extractor is fully synchronous). */
private class OkHttpDownloader(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) : Downloader() {
    override fun execute(request: NPRequest): NPResponse {
        val builder = Request.Builder()
            .url(request.url())
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36")
        request.headers().forEach { (k, values) -> values.forEach { builder.header(k, it) } }
        val data = request.dataToSend()
        // Preserve the extractor's Content-Type (innertube JSON posts
        // must stay application/json; overriding it makes YouTube reply
        // without visitorData/player data and extraction fails).
        val contentType = request.headers()["Content-Type"]?.firstOrNull()
            ?: request.headers()["content-type"]?.firstOrNull()
            ?: "application/json"
        val mediaType = contentType.toMediaTypeOrNull()
        when (request.httpMethod()) {
            "POST" -> builder.post((data ?: ByteArray(0)).toRequestBody(mediaType))
            "PUT" -> builder.put((data ?: ByteArray(0)).toRequestBody(mediaType))
            else -> { /* GET/HEAD */ }
        }
        val resp = client.newCall(builder.build()).execute()
        val bodyStr = resp.body?.string() ?: ""
        val headers = resp.headers.toMultimap()
        val latest = resp.request.url.toString()
        val code = resp.code
        resp.close()
        return NPResponse(code, resp.message, headers, bodyStr, latest)
    }
}

data class ResolvedStream(val url: String, val bitrateKbps: Int, val mimeType: String)

/**
 * Resolves playable audio URLs from videoIds via NewPipeExtractor
 * (YouTube service), best-audio-stream by default. URLs are signed
 * and expire after hours: cached in-memory for 3h (64 entries, LRU-ish),
 * invalidated on playback errors (403/410) by the data source layer.
 */
@Singleton
class NewPipeResolver @Inject constructor() {

    private data class Cached(val stream: ResolvedStream, val at: Long)

    @Volatile private var inited = false
    private val initLock = Any()
    private val cache = ConcurrentHashMap<String, Cached>()

    private fun ensureInit() {
        if (inited) return
        synchronized(initLock) {
            if (inited) return
            try {
                NewPipe.init(OkHttpDownloader())
                inited = true
            } catch (e: Throwable) {
                Log.e("NewPipe", "init failed", e)
            }
        }
    }

    fun cachedStreamUrl(videoId: String, maxBitrateKbps: Int = Int.MAX_VALUE): String? {
        val c = cache[videoId] ?: return null
        if (System.currentTimeMillis() - c.at > CACHE_TTL_MS) {
            cache.remove(videoId); return null
        }
        if (c.stream.bitrateKbps > maxBitrateKbps) return null
        return c.stream.url
    }

    suspend fun resolve(videoId: String, maxBitrateKbps: Int = Int.MAX_VALUE): ResolvedStream? {
        cache[videoId]?.let { c ->
            if (System.currentTimeMillis() - c.at <= CACHE_TTL_MS && c.stream.bitrateKbps <= maxBitrateKbps) {
                return c.stream
            }
        }
        return withContext(Dispatchers.IO) {
            ensureInit()
            try {
                val svc = ServiceList.YouTube
                val extractor = svc.getStreamExtractor(svc.getStreamLHFactory().fromId(videoId))
                extractor.fetchPage()
                val audio = extractor.audioStreams
                val best = audio.filter { it.bitrate <= maxBitrateKbps }.maxByOrNull { it.bitrate }
                    ?: audio.maxByOrNull { it.bitrate }
                    ?: return@withContext null
                val resolved = ResolvedStream(
                    url = best.content,
                    bitrateKbps = best.averageBitrate,
                    mimeType = best.format?.mimeType ?: "audio/mp4",
                )
                putCached(videoId, resolved)
                resolved
            } catch (e: Throwable) {
                Log.e("NewPipe", "resolve failed $videoId", e)
                null
            }
        }
    }

    /** Warm the cache for the next queue track so skips start instantly. */
    suspend fun prefetch(videoId: String, maxBitrateKbps: Int = Int.MAX_VALUE) {
        if (cachedStreamUrl(videoId, maxBitrateKbps) != null) return
        resolve(videoId, maxBitrateKbps)
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    private fun putCached(videoId: String, stream: ResolvedStream) {
        if (cache.size >= MAX_CACHE_ENTRIES) {
            cache.entries.minByOrNull { it.value.at }?.key?.let { cache.remove(it) }
        }
        cache[videoId] = Cached(stream, System.currentTimeMillis())
    }

    private companion object {
        const val CACHE_TTL_MS = 3 * 60 * 60_000L
        const val MAX_CACHE_ENTRIES = 64
    }
}
