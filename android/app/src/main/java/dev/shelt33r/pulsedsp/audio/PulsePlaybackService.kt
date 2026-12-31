package dev.shelt33r.pulsedsp.audio

import android.app.PendingIntent
import android.content.Intent
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dev.shelt33r.pulsedsp.MainActivity
import dev.shelt33r.pulsedsp.PulseDSPApplication
import dev.shelt33r.pulsedsp.R

@OptIn(UnstableApi::class)
class PulsePlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private var isTaskRemovedKillPending = false

    override fun onCreate() {
        super.onCreate()
        val app = application as PulseDSPApplication
        app.playbackController.openAudioEffectSession()

        val player = PulseMedia3Player(
            context = this,
            controller = app.playbackController,
            library = app.libraryManager
        )

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notificationProvider = DefaultMediaNotificationProvider(this).apply {
            setSmallIcon(R.drawable.ic_stat_pulsedsp)
        }
        setMediaNotificationProvider(notificationProvider)

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivity)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as PulseDSPApplication
        if (app.uiPreferences.stopOnTaskRemoved.value) {
            app.playbackController.pauseForTaskRemoval()
            app.playbackController.persistStateSync()
            stopForeground(STOP_FOREGROUND_REMOVE)
            isTaskRemovedKillPending = true
            stopSelf()
        } else {
            app.playbackController.persistStateSync()
            if (!app.playbackController.isPlaying.value) {
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        val app = application as PulseDSPApplication
        app.playbackController.persistStateSync()
        val shouldKillProcess = isTaskRemovedKillPending
        isTaskRemovedKillPending = false
        app.playbackController.onMediaSessionStateChanged = null
        app.playbackController.closeAudioEffectSession()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
        if (shouldKillProcess) {
            app.playbackController.release()
            Process.killProcess(Process.myPid())
        }
    }
}
