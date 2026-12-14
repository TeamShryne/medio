package com.teamshryne.medio.playback

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.*
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.teamshryne.medio.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * MediaSessionService: the single source of truth for playback.
 *
 * Notification reliability (per Android docs + Media3 guidance):
 *  - DefaultMediaNotification.Provider builds the system media
 *    notification (lock screen, shade, Android Auto, wearables) —
 *    no hand-rolled notification, so every OEM renders it correctly.
 *  - Service goes foreground IMMEDIATELY with a placeholder
 *    notification in onCreate (before any heavy I/O) to respect the
 *    startForegroundService() 10s rule on Android 12+.
 *  - Declared foregroundServiceType="mediaPlayback" in the manifest
 *    (required on targetSdk 34+), POST_NOTIFICATIONS requested at
 *    runtime by MainActivity (Android 13+).
 *  - Custom layout adds a Like button (session command) whose state
 *    mirrors the in-app like via PlayerManager callbacks here.
 */
@AndroidEntryPoint
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    @Inject lateinit var resolver: NewPipeResolver
    @Inject lateinit var eqProcessor: EqProcessor
    @Inject lateinit var manager: PlayerManager

    private var session: MediaSession? = null
    private var latestNotification: Notification? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "medio_playback"
        const val SLEEP_CHANNEL_ID = "medio_sleep"
        const val SLEEP_NOTIFICATION_ID = 1002
        const val ACTION_TOGGLE_LIKE = "com.teamshryne.medio.TOGGLE_LIKE"
        const val ACTION_SLEEP_PAUSE = "com.teamshryne.medio.SLEEP_PAUSE"
        const val ACTION_SET_SLEEP = "com.teamshryne.medio.SET_SLEEP"
        const val EXTRA_SLEEP_MINUTES = "sleep_minutes"
        const val EXTRA_SLEEP_MODE = "sleep_mode"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, PlaybackService::class.java)
            )
        }

        /** Ask the running service to pause (used by the alarm receiver). */
        fun pauseViaService(context: Context) {
            context.startService(
                Intent(context, PlaybackService::class.java).setAction(ACTION_SLEEP_PAUSE)
            )
        }
    }

    private fun ensureChannels() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.music_player), NotificationManager.IMPORTANCE_LOW).apply {
                description = "Playback controls"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(SLEEP_CHANNEL_ID, getString(R.string.sleep_timer), NotificationManager.IMPORTANCE_LOW).apply {
                description = "Sleep timer status"
                setShowBadge(false)
            }
        )
    }

    private fun placeholderNotification(): Notification {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Preparing playback…")
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun ensureForeground(notification: Notification) {
        try {
            startForeground(NOTIFICATION_ID, notification)
        } catch (_: Throwable) {
            // ForegroundServiceStartNotAllowedException on restricted boots; retry once after build.
            try { startForeground(NOTIFICATION_ID, notification) } catch (_: Throwable) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() { /* handled in ensureForeground */ }
        })
        ensureChannels()
        ensureForeground(placeholderNotification())

        // Media notification provider, wrapped to capture the latest
        // notification so onStartCommand re-promotion keeps artwork.
        val defaultProvider = DefaultMediaNotificationProvider(
            this, { NOTIFICATION_ID }, CHANNEL_ID, R.string.music_player
        ).apply { setSmallIcon(R.mipmap.ic_launcher) }

        setMediaNotificationProvider(object : MediaNotification.Provider {
            override fun createNotification(
                mediaSession: MediaSession,
                mediaButtonPreferences: ImmutableList<CommandButton>,
                actionFactory: MediaNotification.ActionFactory,
                onNotificationChangedCallback: MediaNotification.Provider.Callback,
            ): MediaNotification {
                val tracking = MediaNotification.Provider.Callback { incoming ->
                    latestNotification = incoming.notification
                    onNotificationChangedCallback.onNotificationChanged(incoming)
                }
                return defaultProvider.createNotification(
                    mediaSession, mediaButtonPreferences, actionFactory, tracking
                ).also { latestNotification = it.notification }
            }
            override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean =
                defaultProvider.handleCustomCommand(session, action, extras)
        })

        // Player: resolving data source (NewPipe) + in-pipeline EQ via a
        // custom audio sink (DefaultAudioProcessorChain with our processor
        // ahead of ExoPlayer's stock trimming/Sonic processors).
        val streamFactory = StreamDataSourceFactory(this, resolver)
        val mediaSourceFactory = DefaultMediaSourceFactory(streamFactory)
        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessorChain(
                        androidx.media3.exoplayer.audio.DefaultAudioSink.DefaultAudioProcessorChain(
                            arrayOf(eqProcessor),
                            androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor(2_000_000, 20_000, 256),
                            androidx.media3.exoplayer.audio.SonicAudioProcessor(),
                        )
                    )
                    .build()
        }
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBackBuffer(30_000, true)
            .build()
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setRenderersFactory(renderersFactory)
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true,
            )
            .build().also { it.volume = 1f }

        val scheduler = object : SleepAlarmScheduler {
            override fun schedule(deadlineMs: Long) {
                val am = getSystemService(AlarmManager::class.java) ?: return
                val pi = sleepPendingIntent()
                val triggerAt = deadlineMs
                try {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(
                            this@PlaybackService, android.Manifest.permission.SCHEDULE_EXACT_ALARM
                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 31) {
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    } else {
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    }
                } catch (_: SecurityException) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            }
            override fun cancel() {
                val am = getSystemService(AlarmManager::class.java) ?: return
                am.cancel(sleepPendingIntent())
            }
        }

        manager.attach(player, scheduler)
        PlayerHolder.manager = manager

        val forwarding = object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()
            override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)
            override fun seekToNext() { manager.skipNext() }
            override fun seekToNextMediaItem() { manager.skipNext() }
            override fun seekToPrevious() { manager.skipPrevious() }
            override fun seekToPreviousMediaItem() { manager.skipPrevious() }
        }

        val builder = MediaSession.Builder(this, forwarding)
            .setCallback(object : MediaSession.Callback {
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult {
                    val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                        .add(SessionCommand(ACTION_TOGGLE_LIKE, Bundle.EMPTY))
                        .build()
                    return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                        .setAvailableSessionCommands(commands)
                        .build()
                }

                override fun onCustomCommand(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    customCommand: SessionCommand,
                    args: Bundle,
                ) = if (customCommand.customAction == ACTION_TOGGLE_LIKE) {
                    manager.onNotificationLike?.invoke()
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                } else {
                    Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                }
            })
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            builder.setSessionActivity(
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
        }
        session = builder.build()
        if (latestNotification != null) ensureForeground(latestNotification!!)
    }

    private fun sleepPendingIntent(): PendingIntent {
        val intent = Intent(this, SleepAlarmReceiver::class.java)
        return PendingIntent.getBroadcast(
            this, 4242, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val result = super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_SLEEP_PAUSE) {
            manager.onSleepDeadlineReached()
        }
        // Re-promote with the latest real notification (artwork included).
        latestNotification?.let { ensureForeground(it) }
        return result
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        PlayerHolder.manager = null
        manager.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep playing after swipe-away from recents (standard music-app behavior).
        super.onTaskRemoved(rootIntent)
    }
}

/** Exact-alarm fallback: wakes the service to pause (survives process death). */
class SleepAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        PlaybackService.pauseViaService(context)
    }
}

