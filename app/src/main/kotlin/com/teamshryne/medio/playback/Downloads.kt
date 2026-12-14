package com.teamshryne.medio.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.teamshryne.medio.R
import com.teamshryne.medio.core.db.*
import com.teamshryne.medio.core.model.Track
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Download engine: OkHttp with Range-resume into files/downloads,
 * Room-tracked progress, one foreground service for the whole batch
 * (single notification, updated throttled). Honors wifiOnly and
 * quality prefs; paused jobs resume from .part file size.
 */
@Singleton
class DownloadManager @Inject constructor(
    private val resolver: NewPipeResolver,
    private val db: AppDatabase,
    private val downloadsDir: File,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    @Volatile var onProgress: ((active: Int, completed: Int) -> Unit)? = null

    private fun notifyProgress() {
        scope.launch {
            val active = db.downloadDao().active().size
            val done = withContext(Dispatchers.IO) {
                // cheap count via recent list would need a query; use active only
                0
            }
            onProgress?.invoke(active, done)
        }
    }

    fun enqueue(context: Context, track: Track, wifiOnly: Boolean, maxBitrateKbps: Int) {
        scope.launch {
            val dao = db.downloadDao()
            val existing = dao.byId(track.videoId)
            if (existing?.status == DL_DONE) return@launch
            dao.upsert(
                DownloadEntity(
                    videoId = track.videoId, title = track.title,
                    artist = track.artists.joinToString(", ") { it.Name },
                    album = track.album,
                    thumbUrl = track.thumbnails.maxByOrNull { it.Width }?.URL ?: "",
                    fileName = track.videoId, status = DL_QUEUED,
                    createdAt = System.currentTimeMillis(),
                )
            )
            DownloadService.start(context)
            startJob(context, track.videoId, wifiOnly, maxBitrateKbps)
        }
    }

    fun pause(videoId: String) {
        jobs[videoId]?.cancel()
        jobs.remove(videoId)
        scope.launch {
            db.downloadDao().byId(videoId)?.let {
                db.downloadDao().updateProgress(videoId, DL_PAUSED, it.bytesDownloaded, it.totalBytes, "")
            }
        }
    }

    fun resume(context: Context, videoId: String, wifiOnly: Boolean, maxBitrateKbps: Int) {
        DownloadService.start(context)
        startJob(context, videoId, wifiOnly, maxBitrateKbps)
    }

    fun cancel(videoId: String) {
        jobs[videoId]?.cancel()
        jobs.remove(videoId)
        scope.launch {
            db.downloadDao().byId(videoId)?.let {
                db.downloadDao().updateProgress(videoId, DL_CANCELLED, it.bytesDownloaded, it.totalBytes, "")
                File(downloadsDir, it.fileName + ".part").delete()
            }
        }
    }

    suspend fun delete(videoId: String) {
        jobs[videoId]?.cancel()
        jobs.remove(videoId)
        db.downloadDao().byId(videoId)?.let {
            File(downloadsDir, it.fileName).delete()
            File(downloadsDir, it.fileName + ".part").delete()
            db.downloadDao().delete(videoId)
        }
    }

    private fun isWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun startJob(context: Context, videoId: String, wifiOnly: Boolean, maxBitrateKbps: Int) {
        if (jobs.containsKey(videoId)) return
        val job = scope.launch {
            val dao = db.downloadDao()
            try {
                if (wifiOnly) {
                    var waited = 0
                    while (!isWifi(context) && waited < 30 * 60_000) {
                        delay(10_000); waited += 10_000
                    }
                    if (!isWifi(context)) {
                        dao.updateProgress(videoId, DL_PAUSED, 0, -1, "Waiting for Wi-Fi")
                        return@launch
                    }
                }
                val entity = dao.byId(videoId) ?: return@launch
                dao.updateProgress(videoId, DL_DOWNLOADING, entity.bytesDownloaded, entity.totalBytes, "")
                notifyProgress()
                val stream = resolver.resolve(videoId, maxBitrateKbps)
                    ?: throw IOException("Could not resolve stream")
                val partFile = File(downloadsDir, entity.fileName + ".part")
                downloadsDir.mkdirs()
                val already = if (partFile.exists()) partFile.length() else 0L
                val request = Request.Builder().url(stream.url).apply {
                    if (already > 0) header("Range", "bytes=$already-")
                }.build()
                client.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw IOException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IOException("Empty body")
                    val total = if (resp.code == 206) {
                        val range = resp.header("Content-Range")?.substringAfter("/")?.toLongOrNull()
                        range ?: (already + body.contentLength())
                    } else body.contentLength()
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(partFile, already > 0 && resp.code == 206).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var downloaded = already
                            var lastUpdate = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                currentCoroutineContext().ensureActive()
                                out.write(buf, 0, n)
                                downloaded += n
                                val now = System.currentTimeMillis()
                                if (now - lastUpdate > 500) {
                                    lastUpdate = now
                                    dao.updateProgress(videoId, DL_DOWNLOADING, downloaded, total, "")
                                    notifyProgress()
                                }
                            }
                            out.flush()
                        }
                    }
                    val dest = File(downloadsDir, entity.fileName)
                    if (dest.exists()) dest.delete()
                    partFile.renameTo(dest)
                    dao.updateProgress(videoId, DL_DONE, dest.length(), dest.length(), "")
                }
            } catch (e: CancellationException) {
                // pause/cancel already wrote status
            } catch (e: Throwable) {
                runCatching { dao.updateProgress(videoId, DL_FAILED, 0, -1, e.message ?: "failed") }
            } finally {
                jobs.remove(videoId)
                notifyProgress()
                if (dao.active().isEmpty()) {
                    DownloadService.stop(context)
                }
            }
        }
        jobs[videoId] = job
    }
}

/**
 * Foreground service hosting the batch notification. Declared
 * dataSync type (Android 14+); promoted promptly in onStartCommand.
 */
class DownloadService : Service() {

    companion object {
        const val CHANNEL_ID = "medio_downloads"
        const val NOTIFICATION_ID = 2001
        fun start(context: Context) {
            context.startForegroundService(Intent(context, DownloadService::class.java))
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, DownloadService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW)
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Downloading")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        super.onDestroy()
    }
}
