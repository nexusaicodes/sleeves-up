package com.checkin.app.ui.welcome

import android.content.res.Resources
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.checkin.app.platform.Diagnostics
import com.checkin.app.ui.theme.SparkDark
import java.io.IOException
import kotlin.math.max

/**
 * The tour's clip, as [IntroVideo] draws it and the tour's bar reads it. [progress] is read only in
 * draw lambdas, so a frame of playback redraws the bar without recomposing anything.
 */
@Stable
internal class VideoPlayback {
    var progress by mutableFloatStateOf(0f)
        internal set

    /** The clip's own width and height once the player knows them; null until then. */
    internal var videoSize by mutableStateOf<Pair<Int, Int>?>(null)

    internal var surface by mutableStateOf<Surface?>(null)

    /** True once the clip has proved it cannot be played; it stays so for the tour. */
    var failed by mutableStateOf(false)
        internal set

    /**
     * Whether the clip has played through and not yet been started over: the tour is then moving on
     * to the next page, so a tap on the clip waits for it to get there.
     */
    var ended by mutableStateOf(false)
        internal set

    /** Where a recreated tour picks the clip up, 0 to 1; 0 plays it from its start. */
    internal var resumeAt = 0f

    /** The player drawing into [surface] once prepared, which lets go of it before it is released. */
    internal var attached: MediaPlayer? = null

    /**
     * Lets the clip's surface go: the player first, then the surface, since a player still decoding
     * into a released surface raises a media error that would fail the clip for the rest of the tour.
     */
    internal fun dropSurface() {
        val gone = surface ?: return
        surface = null
        attached?.setSurface(null)
        gone.release()
    }

    /** How many times the clip has been asked to play from its start, each answered once. */
    internal var restarts by mutableIntStateOf(0)
        private set

    /**
     * Plays the clip from its start, now if it is playing, or when it next plays if not; its bar
     * empties at once, before the player has answered.
     */
    fun restart() {
        progress = 0f
        restarts++
    }

    internal companion object {
        /**
         * The furthest a recreated clip picks up from: a clip saved at its end resumes just short of
         * it, so it ends again and the tour moves on as a clip's end moves it, rather than replaying.
         */
        private const val LAST_RESUME = 0.999f

        /** Keeps the clip's place through a recreated activity, a rotation, so it is not played again. */
        val Saver: Saver<VideoPlayback, Float> = Saver(
            save = { it.progress },
            restore = { saved ->
                VideoPlayback().apply {
                    resumeAt = saved.coerceAtMost(LAST_RESUME)
                    progress = saved
                }
            },
        )
    }
}

/**
 * The clip [videoRes] on the platform's own `MediaPlayer`: played while [playing], not [held] under a
 * finger and the activity is resumed, paused otherwise, and from the start again when it plays after
 * finishing or after [VideoPlayback.restart]. [onEnded] runs
 * once each time it finishes. A clip that cannot be played is [VideoPlayback.failed], and [onEnded]
 * then runs each time it is asked to play, so the tour is never held on a clip that will not start.
 * A recreated activity, a rotation, picks the clip up where it was.
 * Silent: the clip carries no sound and the player asks for no focus.
 */
@Composable
internal fun rememberVideoPlayback(
    videoRes: Int,
    playing: Boolean,
    held: Boolean,
    onEnded: () -> Unit,
): VideoPlayback {
    val resources = LocalResources.current
    val playback = rememberSaveable(saver = VideoPlayback.Saver) { VideoPlayback() }
    val ended by rememberUpdatedState(onEnded)
    val resumed by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var restartsAnswered by remember { mutableIntStateOf(0) }
    // A seek under way, while the player still reports the position it left.
    var seeking by remember { mutableStateOf(false) }

    DisposableEffect(videoRes) {
        val media = MediaPlayer()
        media.setVolume(0f, 0f)
        media.setOnVideoSizeChangedListener { _, width, height ->
            if (width > 0 && height > 0) playback.videoSize = width to height
        }
        media.setOnPreparedListener {
            if (it.videoWidth > 0 && it.videoHeight > 0) playback.videoSize = it.videoWidth to it.videoHeight
            if (playback.resumeAt > 0f) {
                seeking = true
                it.seekTo((playback.resumeAt * it.duration).toLong(), MediaPlayer.SEEK_CLOSEST)
                playback.resumeAt = 0f
            }
            playback.attached = it
            player = it
        }
        media.setOnSeekCompleteListener { seeking = false }
        media.setOnCompletionListener {
            playback.progress = 1f
            playback.ended = true
            ended()
        }
        media.setOnErrorListener { _, _, _ ->
            playback.attached = null
            player = null
            playback.failed = true
            true
        }
        if (!media.load(resources, videoRes)) playback.failed = true
        onDispose {
            playback.attached = null
            player = null
            media.release()
        }
    }

    LaunchedEffect(playback.failed, playing) { if (playback.failed && playing) ended() }

    val ready = player
    val surface = playback.surface
    LaunchedEffect(ready, surface) { ready?.setSurface(surface) }

    val active = playing && !held && resumed.isAtLeast(Lifecycle.State.RESUMED)
    val restarts = playback.restarts
    LaunchedEffect(ready, active, restarts) {
        if (ready == null) return@LaunchedEffect
        if (restarts != restartsAnswered) {
            restartsAnswered = restarts
            seeking = true
            ready.seekTo(0)
            playback.ended = false
            playback.progress = 0f
        }
        if (!active) {
            if (ready.isPlaying) ready.pause()
            return@LaunchedEffect
        }
        if (playback.ended) {
            playback.ended = false
            playback.progress = 0f
        }
        // From the start again after finishing, by MediaPlayer's own rule for start() once complete.
        ready.start()
        val duration = ready.duration.coerceAtLeast(1)
        while (!playback.ended) {
            withFrameMillis {
                // Not while a seek lands, nor past the end, which the completion has already set.
                if (!seeking && !playback.ended) {
                    playback.progress = (ready.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
                }
            }
        }
    }
    return playback
}

/**
 * The clip filling the whole of its bounds, cropped rather than letterboxed, as a reel is: scaled
 * until both sides cover, centred. Night paper shows until the first frame, so the paper-coloured bar
 * and Skip above it read from the start. Silent to TalkBack, which never sees this page.
 */
@Composable
internal fun IntroVideo(playback: VideoPlayback, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .background(SparkDark.background)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val size = playback.videoSize ?: return@BoxWithConstraints
        val scale = max(maxWidth.value / size.first, maxHeight.value / size.second)
        Box(modifier = Modifier.requiredSize(width = (size.first * scale).dp, height = (size.second * scale).dp)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    TextureView(context).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                                playback.surface = Surface(texture)
                            }

                            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) =
                                Unit

                            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                playback.dropSurface()
                                return true
                            }

                            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                        }
                    }
                },
            )
        }
    }
}

/**
 * Sets [videoRes] as the player's source and starts preparing it; false when it cannot be read, so
 * the clip fails and the tour moves on rather than the app stopping.
 */
private fun MediaPlayer.load(resources: Resources, videoRes: Int): Boolean = try {
    resources.openRawResourceFd(videoRes).use { fd -> setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
    prepareAsync()
    true
} catch (e: IOException) {
    unloaded(e)
} catch (e: Resources.NotFoundException) {
    unloaded(e)
} catch (e: IllegalArgumentException) {
    unloaded(e)
} catch (e: IllegalStateException) {
    unloaded(e)
}

private fun unloaded(failure: Exception): Boolean {
    Diagnostics.record("VideoPlayback.load", failure)
    return false
}
