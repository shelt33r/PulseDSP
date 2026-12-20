package dev.shelt33r.pulsedsp.audio

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.shelt33r.pulsedsp.library.LibraryManager
import dev.shelt33r.pulsedsp.library.Track
import java.io.ByteArrayOutputStream

@OptIn(UnstableApi::class)
class PulseMedia3Player(
    private val context: Context,
    private val controller: PlaybackController,
    private val library: LibraryManager
) : SimpleBasePlayer(Looper.getMainLooper()) {

    init {
        controller.onMediaSessionStateChanged = {
            invalidateState()
        }
    }

    override fun getState(): State {
        val queue = controller.queue.value
        val currentIdx = controller.currentIndex.value
        val isPlaying = controller.isPlaying.value
        val speed = controller.dspSettings.value.speed
        val repeatMode = when (controller.repeatMode.value) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }

        val mediaItems = queue.mapIndexed { index, track ->
            val artworkBytes = if (index == currentIdx) {
                library.artworkBitmap(track)?.let { bmpToBytes(it) }
            } else {
                null
            }
            val metadata = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .apply {
                    if (artworkBytes != null) {
                        setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }
                }
                .build()

            val durUs = if (track.durationSec > 0.0) {
                (track.durationSec * 1_000_000.0).toLong()
            } else {
                C.TIME_UNSET
            }

            MediaItemData.Builder("${track.id}#$index")
                .setMediaItem(
                    MediaItem.Builder()
                        .setMediaId(track.id)
                        .setMediaMetadata(metadata)
                        .build()
                )
                .setMediaMetadata(metadata)
                .setDurationUs(durUs)
                .build()
        }

        val commands = Player.Commands.Builder()
            .addAll(
                COMMAND_PLAY_PAUSE,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                COMMAND_SEEK_TO_MEDIA_ITEM,
                COMMAND_SET_SHUFFLE_MODE,
                COMMAND_SET_REPEAT_MODE,
                COMMAND_SET_SPEED_AND_PITCH,
                COMMAND_GET_CURRENT_MEDIA_ITEM,
                COMMAND_GET_METADATA,
                COMMAND_GET_TIMELINE,
                COMMAND_STOP
            )
            .build()

        val posMs = controller.currentPositionMs()
        val playbackState = if (queue.isEmpty()) Player.STATE_IDLE else Player.STATE_READY

        return State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(isPlaying, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setPlaybackParameters(PlaybackParameters(speed))
            .setRepeatMode(repeatMode)
            .setShuffleModeEnabled(controller.isShuffleEnabled.value)
            .setPlaylist(mediaItems)
            .setCurrentMediaItemIndex(
                if (currentIdx in mediaItems.indices) currentIdx else C.INDEX_UNSET
            )
            .setContentPositionMs(
                PositionSupplier.getExtrapolating(
                    posMs,
                    if (isPlaying) speed else 0f
                )
            )
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) controller.play() else controller.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int
    ): ListenableFuture<*> {
        when (seekCommand) {
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> controller.nextTrack()
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> controller.previousTrack()
            COMMAND_SEEK_TO_MEDIA_ITEM -> {
                if (mediaItemIndex in controller.queue.value.indices &&
                    mediaItemIndex != controller.currentIndex.value
                ) {
                    controller.jumpToQueueIndex(mediaItemIndex)
                }
                if (positionMs != C.TIME_UNSET && positionMs >= 0) {
                    controller.seekToSeconds(positionMs / 1000.0)
                }
            }
            else -> {
                if (positionMs != C.TIME_UNSET && positionMs >= 0) {
                    controller.seekToSeconds(positionMs / 1000.0)
                }
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        controller.stop()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        val mapped = when (repeatMode) {
            Player.REPEAT_MODE_ALL -> RepeatMode.ALL
            Player.REPEAT_MODE_ONE -> RepeatMode.ONE
            else -> RepeatMode.OFF
        }
        controller.setRepeatMode(mapped)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        controller.setShuffleEnabled(shuffleModeEnabled)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        val clamped = ((playbackParameters.speed.coerceIn(0.50f, 2.00f)) * 100f).toInt() / 100f
        controller.updateDspSettings { it.copy(speed = clamped) }
        return Futures.immediateVoidFuture()
    }

    private fun bmpToBytes(bmp: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }
}
