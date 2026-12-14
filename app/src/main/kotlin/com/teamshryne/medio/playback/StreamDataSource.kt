package com.teamshryne.medio.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.RawResourceDataSource
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Resolves `medio-stream://<videoId>` URIs to signed googlevideo URLs
 * via NewPipe at load time (blocking resolve on ExoPlayer's loader
 * thread). Downloaded files use plain file:// URIs and never hit this.
 *
 * On HTTP 403/410 the cached URL is invalidated and the open retried
 * once with a fresh resolution.
 */
@OptIn(UnstableApi::class)
class ResolvingDataSource(
    private val resolver: NewPipeResolver,
    private val httpFactory: HttpDataSource.Factory,
    @Volatile var maxBitrateKbps: Int = Int.MAX_VALUE,
) : BaseDataSource(true) {

    private var delegate: HttpDataSource? = null
    private var videoId: String? = null
    private var httpError: HttpDataSource.HttpDataSourceException? = null

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        return when (uri.scheme) {
            "medio-stream" -> openStream(dataSpec)
            "file" -> openFile(dataSpec)
            else -> {
                delegate = httpFactory.createDataSource().also { it.addTransferListener(transferListener) }
                delegate!!.open(dataSpec)
            }
        }
    }

    private fun openStream(dataSpec: DataSpec): Long {
        val vid = dataSpec.uri.host ?: throw IOException("missing videoId in ${dataSpec.uri}")
        videoId = vid
        val url = resolveUrl(vid)
        val httpSpec = dataSpec.buildUpon().setUri(Uri.parse(url)).build()
        return openHttp(httpSpec, vid)
    }

    private fun openHttp(spec: DataSpec, vid: String): Long {
        val ds = httpFactory.createDataSource().also { it.addTransferListener(transferListener) }
        delegate = ds
        return try {
            ds.open(spec)
        } catch (e: HttpDataSource.HttpDataSourceException) {
            val code = e.responseCode
            if (code == 403 || code == 410 || code == 404) {
                // Signed URL expired/revoked — re-resolve once and retry.
                resolver.invalidate(vid)
                val fresh = resolveUrl(vid, force = true)
                val ds2 = httpFactory.createDataSource().also { it.addTransferListener(transferListener) }
                delegate = ds2
                ds2.open(spec.buildUpon().setUri(Uri.parse(fresh)).build())
            } else {
                httpError = e
                throw e
            }
        }
    }

    private fun resolveUrl(videoId: String, force: Boolean = false): String {
        if (!force) resolver.cachedStreamUrl(videoId, maxBitrateKbps)?.let { return it }
        val resolved = runBlocking { resolver.resolve(videoId, maxBitrateKbps) }
            ?: throw IOException("NewPipe failed to resolve stream for $videoId")
        return resolved.url
    }

    private var fileStream: InputStream? = null
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return delegate?.read(buffer, offset, length)
            ?: fileStream?.read(buffer, offset, length)
            ?: -1
    }

    override fun getUri(): Uri? = delegate?.uri

    override fun close() {
        try { delegate?.close() } catch (_: Exception) {}
        try { fileStream?.close() } catch (_: Exception) {}
        delegate = null
        fileStream = null
    }

    private fun openFile(dataSpec: DataSpec): Long {
        val path = dataSpec.uri.path ?: throw IOException("missing file path")
        val file = File(path)
        if (!file.exists()) throw IOException("downloaded file missing: $path")
        val start = dataSpec.position
        fileStream = FileInputStream(file).also { it.skip(start) }
        bytesTransferred(start.toInt())
        return file.length() - start
    }
}

@OptIn(UnstableApi::class)
class ResolvingDataSourceFactory(
    private val resolver: NewPipeResolver,
    private val httpFactory: HttpDataSource.Factory,
) : androidx.media3.datasource.DataSource.Factory {
    @Volatile var maxBitrateKbps: Int = Int.MAX_VALUE
    override fun createDataSource(): ResolvingDataSource =
        ResolvingDataSource(resolver, httpFactory, maxBitrateKbps).also {
            it.maxBitrateKbps = maxBitrateKbps
        }
}
