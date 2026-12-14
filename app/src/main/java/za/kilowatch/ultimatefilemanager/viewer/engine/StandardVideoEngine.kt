package za.kilowatch.ultimatefilemanager.viewer.engine

import android.content.Context
import android.graphics.Bitmap
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors

/**
 * Standard Video Engine adapter wrapping UFM's existing Media3 [ExoPlayer] + [PlayerView].
 *
 * Adds mpvRx controls that work cleanly on top of ExoPlayer:
 * - Volume Boost >100% via Android [LoudnessEnhancer]
 * - 5-band Audio Equalizer via Android [Equalizer]
 * - Lossless PNG frame screenshots via [PixelCopy]
 * - View-transform pinch-to-zoom & pan, aspect/crop modes, frame stepping, and A-B loop
 */
class StandardVideoEngine(
    context: Context,
    private val playerProvider: () -> ExoPlayer?,
    private val playerViewProvider: () -> PlayerView?
) : VideoPlaybackEngine {

    private val appContext: Context = context.applicationContext
    private val ioExecutor = Executors.newSingleThreadExecutor()

    override val engineType: VideoEngineType = VideoEngineType.STANDARD
    override val supportsDualSubtitles: Boolean = false
    override val supportsHdrToneMapping: Boolean = false
    override val supportsDebanding: Boolean = false
    override val supportsShaders: Boolean = false
    override val supportsPictureAdjustments: Boolean = false
    override val supportsAudioDelay: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var callback: VideoPlaybackEngine.Callback? = null

    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var equalizer: Equalizer? = null
    private var boundAudioSessionId: Int = 0

    private var abLoopRange: Pair<Long, Long>? = null
    private val abLoopPoller = object : Runnable {
        override fun run() {
            val range = abLoopRange ?: return
            val p = playerProvider()
            if (p != null && p.isPlaying && p.currentPosition >= range.second) {
                p.seekTo(range.first)
            }
            mainHandler.postDelayed(this, 150L)
        }
    }

    override fun initialize(callback: VideoPlaybackEngine.Callback): Boolean {
        this.callback = callback
        return true
    }

    override fun attachSurface(surfaceView: SurfaceView) {
        // Standard Engine renders directly onto PlayerView's managed surface.
    }

    override fun detachSurface() {
        // Managed by UFMPlayerActivity / PlayerView.
    }

    override fun loadMedia(request: MediaSourceRequest) {
        // Media loading for Standard Engine is orchestrated by UFMPlaybackService.
        if (request.startPositionMs > 0L) {
            playerProvider()?.seekTo(request.startPositionMs)
        }
    }

    override fun play() { playerProvider()?.play() }
    override fun pause() { playerProvider()?.pause() }
    override fun togglePlayPause() {
        val p = playerProvider() ?: return
        if (p.isPlaying) p.pause() else p.play()
    }
    override fun isPlaying(): Boolean = playerProvider()?.isPlaying == true
    override fun seekTo(positionMs: Long) { playerProvider()?.seekTo(positionMs.coerceAtLeast(0L)) }
    override fun getCurrentPositionMs(): Long = playerProvider()?.currentPosition ?: 0L
    override fun getDurationMs(): Long = (playerProvider()?.duration ?: 0L).coerceAtLeast(0L)

    override fun setPlaybackSpeed(speed: Float) {
        val clamped = PlaybackControlMath.clampSpeed(speed)
        playerProvider()?.playbackParameters = PlaybackParameters(clamped)
    }

    override fun getPlaybackSpeed(): Float = playerProvider()?.playbackParameters?.speed ?: 1.0f

    override fun setDecoderMode(mode: DecoderMode) {
        // Decoder preference is persisted; Media3 selects hardware/software codecs automatically.
    }

    override fun selectAudioTrack(trackId: Int) {}
    override fun selectSubtitleTrack(trackId: Int?) {}
    override fun selectSecondarySubtitleTrack(trackId: Int?) {}
    override fun addExternalSubtitle(pathOrUri: String, isUri: Boolean) {}
    override fun addExternalAudio(pathOrUri: String, isUri: Boolean) {}

    override fun setAudioDelayMs(delayMs: Long) {}
    override fun setSubtitleDelayMs(delayMs: Long) {}
    override fun getAudioDelayMs(): Long = 0L
    override fun getSubtitleDelayMs(): Long = 0L

    override fun getChapters(): List<ChapterInfo> = emptyList()
    override fun jumpToChapter(index: Int) {}

    override fun setAspectMode(mode: AspectMode) {
        val pv = playerViewProvider() ?: return
        pv.resizeMode = when (mode) {
            AspectMode.FIT, AspectMode.ORIGINAL, AspectMode.RATIO_16_9, AspectMode.RATIO_4_3, AspectMode.RATIO_21_9 ->
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            AspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        }
    }

    override fun setZoomAndPan(zoom: Float, panX: Float, panY: Float) {
        val pv = playerViewProvider() ?: return
        val clamped = PlaybackControlMath.clampZoom(zoom)
        pv.scaleX = clamped
        pv.scaleY = clamped
        pv.translationX = panX * pv.width * 0.5f
        pv.translationY = panY * pv.height * 0.5f
    }

    override fun stepFrameForward() {
        val p = playerProvider() ?: return
        p.pause()
        p.seekTo((p.currentPosition + 33L).coerceAtMost(p.duration.coerceAtLeast(0L)))
    }

    override fun stepFrameBackward() {
        val p = playerProvider() ?: return
        p.pause()
        p.seekTo((p.currentPosition - 33L).coerceAtLeast(0L))
    }

    override fun setAbLoop(pointAMs: Long?, pointBMs: Long?) {
        mainHandler.removeCallbacks(abLoopPoller)
        if (pointAMs == null || pointBMs == null) {
            abLoopRange = null
            return
        }
        abLoopRange = PlaybackControlMath.normalizeAbLoop(pointAMs, pointBMs)
        if (abLoopRange != null) {
            mainHandler.post(abLoopPoller)
        }
    }

    override fun captureScreenshot(includeSubtitles: Boolean, onResult: (Uri?) -> Unit) {
        val sv = playerViewProvider()?.videoSurfaceView as? SurfaceView
        if (sv == null || sv.width <= 0 || sv.height <= 0 || !sv.holder.surface.isValid) {
            onResult(null)
            return
        }
        val bitmap = try {
            Bitmap.createBitmap(sv.width, sv.height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            onResult(null)
            return
        }
        try {
            PixelCopy.request(sv, bitmap, { copyResult ->
                if (copyResult == PixelCopy.SUCCESS) {
                    ioExecutor.execute {
                        val uri = try {
                            MpvVideoEngine.savePngStreamToMediaStore(appContext) { os ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, os)
                            }
                        } catch (_: Throwable) {
                            null
                        } finally {
                            bitmap.recycle()
                        }
                        mainHandler.post { onResult(uri) }
                    }
                } else {
                    bitmap.recycle()
                    onResult(null)
                }
            }, mainHandler)
        } catch (_: Exception) {
            bitmap.recycle()
            onResult(null)
        }
    }

    override fun applyPictureSettings(settings: PictureSettings) {}
    override fun setHdrToneMapping(mode: HdrToneMappingMode) {}
    override fun setDebandEnabled(enabled: Boolean) {}
    override fun applyShaders(shaderPaths: List<String>) {}

    private fun ensureAudioEffects() {
        val sessionId = playerProvider()?.audioSessionId ?: return
        if (sessionId <= 0 || sessionId == boundAudioSessionId) return
        releaseAudioEffects()
        boundAudioSessionId = sessionId
        try {
            loudnessEnhancer = LoudnessEnhancer(sessionId)
        } catch (_: Exception) {
            loudnessEnhancer = null
        }
        try {
            equalizer = Equalizer(0, sessionId)
        } catch (_: Exception) {
            equalizer = null
        }
    }

    override fun setVolumeBoostPercent(percent: Int) {
        ensureAudioEffects()
        val clamped = PlaybackControlMath.clampVolumeBoostPercent(percent)
        val enhancer = loudnessEnhancer ?: return
        try {
            if (clamped <= 100) {
                enhancer.enabled = false
            } else {
                // Map 100%..200% to 0..1000 mB (up to +10 dB gain)
                val targetGainMb = (clamped - 100) * 10
                enhancer.setTargetGain(targetGainMb)
                enhancer.enabled = true
            }
        } catch (_: Exception) {
        }
    }

    override fun applyEqualizer(enabled: Boolean, bandsDb: IntArray) {
        ensureAudioEffects()
        val eq = equalizer ?: return
        try {
            eq.enabled = enabled
            if (!enabled || bandsDb.isEmpty()) return
            val numBands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minMb = range[0].toInt()
            val maxMb = range[1].toInt()
            for (i in 0 until numBands) {
                val srcIdx = ((i.toFloat() / numBands.coerceAtLeast(1)) * bandsDb.size).toInt()
                    .coerceIn(0, bandsDb.lastIndex)
                val levelMb = (bandsDb[srcIdx] * 100).coerceIn(minMb, maxMb).toShort()
                eq.setBandLevel(i.toShort(), levelMb)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseAudioEffects() {
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        try { equalizer?.release() } catch (_: Exception) {}
        loudnessEnhancer = null
        equalizer = null
        boundAudioSessionId = 0
    }

    override fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        abLoopRange = null
        releaseAudioEffects()
        ioExecutor.shutdownNow()
        callback = null
    }
}
