package dev.shelt33r.pulsedsp

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.shelt33r.pulsedsp.audio.AudioEffectSessionManager
import dev.shelt33r.pulsedsp.audio.PlaybackController
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.lyrics.LyricsManager
import dev.shelt33r.pulsedsp.ui.theme.ArtworkBackdropCache
import dev.shelt33r.pulsedsp.ui.theme.UiPreferencesManager

class PulseDSPApplication : Application() {

    lateinit var uiPreferences: UiPreferencesManager
        private set
    lateinit var libraryManager: LibraryManager
        private set
    lateinit var audioEffectSessionManager: AudioEffectSessionManager
        private set
    lateinit var playbackController: PlaybackController
        private set
    lateinit var lyricsManager: LyricsManager
        private set

    override fun onCreate() {
        super.onCreate()

        uiPreferences = UiPreferencesManager(this)
        libraryManager = LibraryManager(this)
        audioEffectSessionManager = AudioEffectSessionManager(this)
        playbackController = PlaybackController(this, libraryManager, audioEffectSessionManager)
        playbackController.setPowerSavingMode(uiPreferences.powerSavingMode.value)
        playbackController.setDeepBufferInBackground(uiPreferences.deepBufferBackground.value)
        lyricsManager = LyricsManager(this, playbackController, uiPreferences)

        // Pre-load local .lrc / embedded lyrics immediately when track starts playing
        playbackController.onTrackChangedForLyrics = { track ->
            lyricsManager.loadLyrics(track)
        }
        libraryManager.onFavoriteChanged = { id, fav ->
            playbackController.syncFavoriteState(id, fav)
        }
        playbackController.restorePersistedState()

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                playbackController.setAppInBackground(false)
                libraryManager.checkForChangesSilently()
            }

            override fun onStop(owner: LifecycleOwner) {
                libraryManager.pauseScanningForBackground()
                playbackController.setAppInBackground(true)
            }
        })
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) {
            ArtworkBackdropCache.clear()
            if (::libraryManager.isInitialized) {
                libraryManager.clearMemoryCaches()
            }
        }
    }
}
