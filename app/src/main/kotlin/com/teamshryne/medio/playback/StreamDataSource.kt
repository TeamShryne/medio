package com.teamshryne.medio.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Turns `medio-stream://<videoId>` requests into signed googlevideo
 * URLs via NewPipe at load time. Everything else (file:// downloads,
 * direct http) passes through DefaultDataSource untouched.
 * On 403-ish failures ExoPlayer retries upstream; PlayerManager's
 * error listener invalidates the URL cache and reloads the item.
 */
@OptIn(UnstableApi::class)
class StreamDataSourceFactory(
    context: Context,
    private val resolver: NewPipeResolver,
) : DataSource.Factory {

    private val upstreamFactory = DefaultDataSource.Factory(context)

    @Volatile var maxBitrateKbps: Int = Int.MAX_VALUE

    override fun createDataSource(): DataSource =
        ResolvingDataSource(upstreamFactory.createDataSource(), ResolvingDataSource.Resolver { resolve(it) })

    private fun resolve(spec: DataSpec): DataSpec {
        val uri = spec.uri
        if (uri.scheme != "medio-stream") return spec
        val videoId = uri.host ?: throw IOException("missing videoId in $uri")
        val url = resolver.cachedStreamUrl(videoId, maxBitrateKbps)
            ?: runBlocking { resolver.resolve(videoId, maxBitrateKbps) }?.url
            ?: throw IOException("NewPipe failed to resolve stream for $videoId")
        return spec.buildUpon().setUri(Uri.parse(url)).build()
    }
}
