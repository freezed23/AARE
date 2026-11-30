package net.prototux.aare.car

import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES20
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import net.prototux.aare.aap.channels.VideoChannel
import net.prototux.aare.video.VideoEncoder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Parked bench only: a synthetic 720p30 stream on one explicitly configured AUX sink.
 *
 * Does NOT capture the phone or car UI, bind another car app, change MAIN/CLUSTER, open
 * a socket, or create another AAP session. All GL/encoder ownership is on a separate worker.
 * AA1's existing injected-display emulator and media tap carry this independent stream.
 * After a real V3 panel accepts the pattern, replace its producer with a shared-render
 * fan-out; do not claim that this class implements mirroring.
 */
internal class Aux720Bench(private val service: Service) : VideoChannel.Listener {
    val channel = VideoChannel(service, this, requireExplicitConfig = true)
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    @Volatile private var worker: PatternWorker? = null

    override fun chooseConfiguration(configs: List<VideoConfiguration>, preferred: List<Int>): Int =
        if (configs.size == 1 && matches(configs[0]) && 0 in preferred) 0 else -1

    override fun onVideoStart(index: Int, config: VideoConfiguration) {
        if (closed.get() || index != 0 || !matches(config)) return
        if (!started.compareAndSet(false, true)) {
            // No automatic encoder restart. A fresh session is required after this bench ends.
            Log.w(TAG, "AUX_BENCH_RECONFIGURE_STOPPED")
            stop()
            return
        }
        val p = PatternWorker(channel)
        worker = p
        p.start()
        if (closed.get()) p.stop()
    }

    override fun onVideoFocus(projected: Boolean) {
        if (projected) worker?.requestKeyFrame()
    }

    override fun onKeyFrameNeeded() { worker?.requestKeyFrame() }

    fun stop() {
        closed.set(true)
        worker?.stop()
        worker = null
    }

    private class PatternWorker(private val channel: VideoChannel) {
        private val running = AtomicBoolean(true)
        @Volatile private var encoder: VideoEncoder? = null
        private val thread = Thread({ run() }, "khud-aux720-bench").apply { isDaemon = true }

        fun start() { thread.start() }
        fun stop() { running.set(false); thread.interrupt() }
        fun requestKeyFrame() { encoder?.requestKeyFrame() }

        private fun run() {
            lateinit var enc: VideoEncoder
            enc = VideoEncoder(W, H, FPS, bitrate = 2_000_000, sink = object : VideoEncoder.Sink {
                override fun onCodecConfig(data: ByteArray, offset: Int, length: Int) {
                    if (!running.get()) return
                    Log.i(TAG, "AUX_BENCH_CODEC_CONFIG bytes=$length")
                    channel.sendCodecConfig(data, offset, length)
                }

                override fun onFrame(data: ByteArray, offset: Int, length: Int, ptsUs: Long, keyFrame: Boolean) {
                    if (!running.get()) { enc.recycle(data); return }
                    channel.sendFrame(data, offset, length, ptsUs, keyFrame, enc::recycle)
                }

                override fun onError(e: Exception) {
                    Log.w(TAG, "AUX_BENCH_ENCODER_ERROR", e)
                    stop()
                }
            })
            try {
                if (!running.get()) return
                enc.start()
                encoder = enc
                Log.i(TAG, "AUX_BENCH_STARTED 1280x720@30 margins=256x360")
                render(enc.inputSurface) { enc.requestKeyFrame() }
            } catch (_: InterruptedException) {
                // Normal stop, or encoder callback requested stop.
            } catch (e: Exception) {
                Log.w(TAG, "AUX_BENCH_FAILED", e)
            } finally {
                running.set(false)
                encoder = null
                runCatching { enc.stop() }
                Log.i(TAG, "AUX_BENCH_STOPPED")
            }
        }

        /**
         * Render only into the encoder's surface. Presentation timestamps follow a rational
         * 30fps monotonic grid. If a deadline is missed we skip forward, never fake a faster
         * stream or burst old frames. The receiver's cadence probe is still authoritative.
         */
        private fun render(surface: Surface, keyFrame: () -> Unit) {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "EGL display" }
            var initialized = false
            var context = EGL14.EGL_NO_CONTEXT
            var window = EGL14.EGL_NO_SURFACE
            try {
                val versions = IntArray(2)
                check(EGL14.eglInitialize(display, versions, 0, versions, 1)) { "EGL init" }
                initialized = true
                val attrs = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    0x3142, 1, // EGL_RECORDABLE_ANDROID
                    EGL14.EGL_NONE
                )
                val candidates = arrayOfNulls<android.opengl.EGLConfig>(1)
                val count = IntArray(1)
                check(EGL14.eglChooseConfig(display, attrs, 0, candidates, 0, 1, count, 0) && count[0] == 1) { "recordable EGL config" }
                val config = checkNotNull(candidates[0])
                context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
                check(context != EGL14.EGL_NO_CONTEXT) { "EGL context" }
                window = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
                check(window != EGL14.EGL_NO_SURFACE) { "encoder EGL surface" }
                check(EGL14.eglMakeCurrent(display, window, window, context)) { "EGL current" }

                var origin = 0L
                var frame = 0L
                var total = 0L
                var missed = 0L
                var wasFocused = false
                while (running.get()) {
                    if (!channel.focused) {
                        wasFocused = false
                        Thread.sleep(30)
                        continue
                    }
                    if (!wasFocused) {
                        origin = SystemClock.elapsedRealtimeNanos()
                        frame = 0L
                        wasFocused = true
                        keyFrame()
                    }
                    val now = SystemClock.elapsedRealtimeNanos()
                    val dueFrame = (now - origin).coerceAtLeast(0L) * FPS / NS
                    if (dueFrame > frame) {
                        missed += dueFrame - frame
                        frame = dueFrame
                    }
                    val timestamp = origin + frame * NS / FPS
                    val wait = timestamp - SystemClock.elapsedRealtimeNanos()
                    if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                    if (!running.get() || !channel.focused) continue
                    draw(frame)
                    check(EGLExt.eglPresentationTimeANDROID(display, window, timestamp)) { "EGL timestamp" }
                    check(EGL14.eglSwapBuffers(display, window)) { "EGL swap" }
                    frame++
                    total++
                    if (total == 1L || total % 300L == 0L) {
                        Log.i(TAG, "AUX_BENCH_PATTERN_FRAME count=$total missed=$missed")
                    }
                }
            } finally {
                if (initialized) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    // Do not eglTerminate the process-wide default EGLDisplay: the primary
                    // Compose renderer may share it. Release only this worker's thread state.
                    EGL14.eglReleaseThread()
                }
            }
        }

        private fun draw(frame: Long) {
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
            GLES20.glViewport(0, 0, W, H)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            // V3 SE's recorded *total* margins: 256 horizontal, 360 vertical.
            // 1024x360 active test region centered in the 1280x720 encoded raster.
            val x = WM / 2
            val y = HM / 2
            val width = W - WM
            val height = H - HM
            rect(x, y, width, height, 1f, 1f, 1f)
            val inset = 4
            val colors = arrayOf(floatArrayOf(0.8f, 0f, 0f), floatArrayOf(0f, 0.8f, 0f), floatArrayOf(0f, 0f, 0.8f))
            for (i in colors.indices) {
                val left = x + inset + (width - 2 * inset) * i / 3
                val right = x + inset + (width - 2 * inset) * (i + 1) / 3
                val c = colors[i]
                rect(left, y + inset, right - left, height - 2 * inset, c[0], c[1], c[2])
            }
            // Deliberately asymmetric marker and moving stripe expose crop, flip, and freeze.
            rect(x + 12, y + height - 36, 24, 24, 1f, 1f, 0f)
            val travel = width - 48
            val offset = ((frame % 90L) * travel / 89L).toInt()
            rect(x + 12 + offset, y + 16, 12, height - 64, 1f, 1f, 1f)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }

        private fun rect(x: Int, y: Int, w: Int, h: Int, r: Float, g: Float, b: Float) {
            GLES20.glScissor(x, y, w, h)
            GLES20.glClearColor(r, g, b, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        }
    }

    companion object {
        private const val TAG = "KhudAuxBench"
        private const val W = 1280
        private const val H = 720
        private const val FPS = 30
        private const val WM = 256
        private const val HM = 360
        private const val NS = 1_000_000_000L

        private fun matches(config: VideoConfiguration): Boolean =
            config.codecResolution == VideoCodecResolutionType.VIDEO_1280x720 &&
            config.frameRate == VideoFrameRateType.VIDEO_FPS_30 &&
            config.hasVideoCodecType() && config.videoCodecType == MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP &&
            config.widthMargin == WM && config.heightMargin == HM

        /** Reject ambiguity: one AUX channel, one exact config, no real CLUSTER changes. */
        fun select(services: List<Service>): Service? {
            val auxiliary = services.filter {
                it.hasMediaSinkService() && it.mediaSinkService.videoConfigsCount > 0 &&
                    it.mediaSinkService.displayType.number == 2
            }.singleOrNull() ?: return null
            return auxiliary.takeIf {
                it.mediaSinkService.videoConfigsCount == 1 && matches(it.mediaSinkService.videoConfigsList[0])
            }
        }
    }
}
