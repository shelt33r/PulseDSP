package dev.shelt33r.pulsedsp

import android.Manifest
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dev.shelt33r.pulsedsp.audio.PulsePlaybackService
import dev.shelt33r.pulsedsp.ui.screens.RootScreen
import dev.shelt33r.pulsedsp.ui.theme.PulseDSPTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            (application as PulseDSPApplication).libraryManager.rescan()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }

        requestRequiredPermissions()
        connectMediaSessionService()
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        val app = application as PulseDSPApplication

        setContent {
            val fontOption by app.uiPreferences.fontOption.collectAsState()
            val language by app.uiPreferences.language.collectAsState()
            val oledMode by app.uiPreferences.oledModeEnabled.collectAsState()
            PulseDSPTheme(fontOption = fontOption, language = language, oledMode = oledMode) {
                val lifecycleOwner = LocalLifecycleOwner.current
                val isPlaying by app.playbackController.isPlaying.collectAsState()
                var highFreqProgress by remember { mutableStateOf(false) }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_START -> {
                                app.lyricsManager.setForeground(true)
                                app.playbackController.samplePositionNow()
                            }
                            Lifecycle.Event.ON_STOP -> {
                                app.lyricsManager.setForeground(false)
                                app.playbackController.persistStateSync()
                            }
                            else -> Unit
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                // Energy-efficient UI progress polling: strictly stops when Activity is below STARTED or paused.
                // Uses 250 ms when FullPlayer/LrcEditor is open, and 1000 ms for MiniPlayer bar.
                LaunchedEffect(lifecycleOwner, isPlaying, highFreqProgress) {
                    if (!isPlaying) return@LaunchedEffect
                    val intervalMs = if (highFreqProgress) 250L else 1000L
                    lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (true) {
                            app.playbackController.samplePositionNow()
                            delay(intervalMs)
                        }
                    }
                }

                RootScreen(
                    library = app.libraryManager,
                    playback = app.playbackController,
                    lyricsManager = app.lyricsManager,
                    uiPreferences = app.uiPreferences,
                    onHighFreqProgressChange = { highFreqProgress = it }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        (application as PulseDSPApplication).playbackController.persistStateSync()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }

    private fun connectMediaSessionService() {
        val token = SessionToken(this, ComponentName(this, PulsePlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
    }

    private fun requestRequiredPermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        val uris = extractUrisFromIntent(intent, action)
        if (uris.isEmpty()) return

        val app = application as PulseDSPApplication
        val isEnglish = app.uiPreferences.language.value == dev.shelt33r.pulsedsp.ui.theme.AppLanguage.EN
        app.libraryManager.importIncomingUris(
            uris = uris,
            action = action,
            isEnglish = isEnglish,
            activeTrack = app.playbackController.currentTrack.value,
            onAutoPlaySingle = { track, queue ->
                app.playbackController.playTrack(track, queue, startShuffled = false)
            },
            onImportLrc = { lrcUri, lrcName, allTracks, activeTrack ->
                app.lyricsManager.applyImportedLrcFromUri(lrcUri, lrcName, allTracks, activeTrack)
            }
        )
    }

    private fun extractUrisFromIntent(intent: Intent, action: String): List<Uri> {
        val collected = LinkedHashSet<Uri>()
        when (action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { collected.add(it) }
                collectClipDataUris(intent.clipData, collected)
            }
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    collected.add(streamUri)
                }
                collectClipDataUris(intent.clipData, collected)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val streamUris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (!streamUris.isNullOrEmpty()) {
                    collected.addAll(streamUris)
                }
                collectClipDataUris(intent.clipData, collected)
            }
        }
        return collected.toList()
    }

    private fun collectClipDataUris(clipData: ClipData?, out: MutableSet<Uri>) {
        if (clipData == null) return
        for (i in 0 until clipData.itemCount) {
            clipData.getItemAt(i)?.uri?.let { out.add(it) }
        }
    }
}
