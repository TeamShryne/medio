package com.teamshryne.medio

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.teamshryne.medio.core.prefs.AppPrefs
import com.teamshryne.medio.core.session.MedioSession
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.*
import javax.inject.Inject

@HiltAndroidApp
class MedioApp : Application(), ImageLoaderFactory {

    @Inject lateinit var session: MedioSession
    @Inject lateinit var prefs: AppPrefs

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            // Restore persisted identity + login, then bootstrap in bg.
            val visitor = prefs.visitorDataFirst()
            if (visitor.isNotBlank()) session.restoreVisitor(visitor)
            val cookie = prefs.cookieHeaderFirst()
            if (cookie.isNotBlank()) {
                runCatching { session.setCookieHeader(cookie) }
                session.backupCookie(cookie)
            }
            val hl = prefs.syncFirst().hl
            val gl = prefs.syncFirst().gl
            if (hl.isNotBlank() || gl.isNotBlank()) {
                session.resetWithLocale(hl, gl)
                if (visitor.isNotBlank()) session.restoreVisitor(visitor)
                if (cookie.isNotBlank()) runCatching { session.setCookieHeader(cookie) }
            }
            runCatching {
                session.bootstrap()
                val vd = session.visitorData()
                if (vd.isNotBlank()) prefs.put("visitor_data", vd)
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil"))
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            .components { add(SvgDecoder.Factory()) }
            .crossfade(true)
            .build()
    }
}
