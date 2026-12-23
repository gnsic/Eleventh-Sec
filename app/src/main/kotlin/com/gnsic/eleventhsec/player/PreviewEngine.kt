package com.gnsic.eleventhsec.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.opengl.EGLSurface
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.play.FramePacer
import com.gnsic.eleventhsec.core.play.PlaybackClock
import com.gnsic.eleventhsec.gl.EglCore
import com.gnsic.eleventhsec.gl.GlException
import com.gnsic.eleventhsec.render.FrameRenderer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Projeyi ekrana çizer ve oynatır.
 *
 * Duraklatılmışken istenen karenin tam kendisi gösterilir; yeni bir şey yokken GPU çalışmaz.
 * Oynatırken saat sestir: görüntü yetişmezse kare atlar, ses beklemez. Bütün işlevler ana iş
 * parçacığından çağrılır, [Listener] da orada bilgilendirilir; çizim kendi iş parçacığındadır.
 */
class PreviewEngine(private val context: Context, project: Project, private val listener: Listener) : AutoCloseable {

    interface Listener {
        /** Oynatırken kafanın yeni yeri. */
        fun onPosition(frame: Int)

        fun onPlayingChanged(playing: Boolean)

        /** Açılamayan ya da bu cihazda çözülemeyen videolar. */
        fun onUnplayable(assets: Set<Long>)
    }

    class Stats(val drawMs: Float, val dropped: Int, val decoders: Int)

    // Ana iş parçacığı
    var position = 0
        private set
    private var session: Playback? = null
    val isPlaying: Boolean get() = session != null

    private val main = Handler(Looper.getMainLooper()) { message ->
        if (message.obj === session) onClock(message.arg1)
        true
    }
    private val focus = AudioFocus(context) { pause() }

    // Ortak
    private val thread = HandlerThread("preview", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private val loader = Executors.newFixedThreadPool(2)
    private val audio = AudioOutput(context, project.frameRate) { main.post { pause() } }

    /** Sırada bekleyen ve süren çizimin kısa kesilmesini gerektiren komut sayısı. */
    private val urgent = AtomicInteger()

    @Volatile
    private var project = project

    @Volatile
    private var target = 0

    @Volatile
    var stats = Stats(0f, 0, 0)
        private set

    // Çizim iş parçacığı
    private lateinit var egl: EglCore
    private lateinit var renderer: FrameRenderer
    private var window: EGLSurface? = null
    private var surface: Surface? = null
    private var width = 0
    private var height = 0
    private var playback: Playback? = null
    private var drawMs = 0f
    private var dropped = 0
    private var unplayable: Set<Long> = emptySet()
    private val refresh = Runnable { refresh() }

    init {
        audio.setProject(project)
        handler.post {
            egl = EglCore()
            egl.makeCurrent()
            renderer = FrameRenderer(
                context, project.width, project.height, realtime = true, loader = loader, onStillLoaded = ::refreshSoon,
            )
        }
    }

    // --- komutlar (ana iş parçacığı) ----------------------------------------

    /** [surface] null ise çizim bırakılana kadar bekler; bundan sonra yüzey yok edilebilir. */
    fun setSurface(surface: Surface?, width: Int = 0, height: Int = 0) {
        val released = CountDownLatch(1)
        val sent = urgently {
            this.surface = surface
            attach(surface, width, height)
            released.countDown()
            refresh()
        }
        // Kapanmış motor yüzeyi çoktan bırakmıştır.
        if (surface == null && sent) released.await(2, TimeUnit.SECONDS)
    }

    /** Düzenlenmiş projeyi alır; oynatma kesilmeden sürer. */
    fun update(project: Project) {
        this.project = project
        audio.setProject(project)
        refreshSoon()
    }

    fun seek(frame: Int) {
        pause()
        position = frame
        target = frame
        refreshSoon()
    }

    fun play() {
        if (isPlaying || project.duration == 0) return
        if (position >= project.duration) position = 0
        focus.acquire()
        val playback = Playback(position)
        session = playback
        urgently { start(playback) }
        listener.onPlayingChanged(true)
    }

    fun pause() {
        if (!isPlaying) return
        session = null
        target = position
        focus.release()
        urgently {
            stop()
            refresh()
        }
        listener.onPlayingChanged(false)
    }

    /**
     * Çözücüleri ve önbelleği bırakır (arka plan, dışa aktarma); gerekince kendiliğinden geri gelir. Geçici
     * bir aksaklıkla açılamamış dosyalar da o zaman yeniden denenir.
     */
    fun suspend() {
        pause()
        audio.releaseDecoders()
        urgently {
            renderer.videos.releaseAll()
            forgetFailures()
        }
    }

    /** Eksik dosyalar yeniden bağlanınca tekrar denenir. */
    fun retryMedia() {
        handler.post(::forgetFailures)
        refreshSoon()
    }

    override fun close() {
        pause()
        urgently {
            attach(null, 0, 0)
            renderer.close()
            egl.close()
            // İkisini de çizim iş parçacığı kullanır; başka yerden kapatmak onunla yarışır.
            loader.shutdown()
            audio.close()
            thread.quitSafely()
        }
    }

    private fun onClock(frame: Int) {
        position = minOf(frame, project.duration)
        listener.onPosition(position)
        if (position == project.duration) pause()
    }

    /** Motor kapandıysa false döner ve [command] çalışmaz. */
    private fun urgently(command: () -> Unit): Boolean {
        urgent.incrementAndGet()
        return handler.post {
            urgent.decrementAndGet()
            command()
        }
    }

    private fun refreshSoon() {
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    // --- çizim iş parçacığı -------------------------------------------------

    private fun attach(surface: Surface?, width: Int, height: Int) {
        window?.let(egl::destroy)
        window = null
        if (surface == null || !surface.isValid) return
        try {
            window = egl.window(surface).also(egl::makeCurrent)
        } catch (_: GlException) {
            return // Yüzey bu arada yok edildi; yenisi gelecek.
        }
        this.width = width
        this.height = height
        renderer.videos.cacheBytes = (width.toLong() * height * 4 * CACHED_FRAMES).coerceAtMost(MAX_CACHE_BYTES)
    }

    private fun forgetFailures() {
        renderer.videos.forgetFailures()
        renderer.stills.forgetMissing()
    }

    private fun prepare(project: Project, frame: Int, browsing: Boolean) =
        renderer.prepare(project, frame, pixelScale(project), browsing)

    private fun pixelScale(project: Project) = width.toFloat() / project.width

    /** Sürücünün bildirdiği hata önizlemede en çok bir kareye mal olur; aynı hata dışa aktarmayı durdurur. */
    private inline fun drawing(draw: () -> Unit) = try {
        draw()
    } catch (e: GlException) {
        Log.e("PreviewEngine", "kare çizilemedi", e)
    }

    private fun refresh() {
        if (window == null || playback != null) return
        drawing {
            val project = project
            val wanted = target
            val prepared = prepare(project, wanted.coerceIn(0, maxOf(project.duration - 1, 0)), browsing = true)
            val started = System.nanoTime()
            while (!renderer.await(prepared, 50)) {
                val outdated = target != wanted || this.project !== project
                if (urgent.get() > 0 || (outdated && System.nanoTime() - started > STALE_NS)) return
            }
            present(prepared)
            warmUp(project)
        }
    }

    private fun present(prepared: FrameRenderer.Prepared) {
        val started = System.nanoTime()
        renderer.draw(prepared, 0, width, height)
        if (!egl.swap(window!!)) attach(null, 0, 0)
        val took = (System.nanoTime() - started) / 1e6f
        drawMs += (took - drawMs) * 0.1f
        stats = Stats(drawMs, dropped, renderer.videos.stats.decoders)
        val broken = renderer.videos.broken
        if (broken != unplayable) {
            unplayable = broken
            main.post { listener.onUnplayable(broken) }
        }
    }

    /** Kullanılan geçişleri oynatmadan önce derler; oynatırken derlemek takılma yapar. */
    private fun warmUp(project: Project) {
        val types = LinkedHashSet<TransitionType>()
        for (layer in project.layers) for (clip in layer.clips) clip.transitionIn?.let { types += it.type }
        types.forEach(renderer.compositor::prepare)
    }

    private fun start(playback: Playback) {
        this.playback = playback
        dropped = 0
        setFrameRate(project.frameRate.fps.toFloat())
        audio.play(playback.start)
        Choreographer.getInstance().postFrameCallback(playback)
    }

    private fun stop() {
        playback = null
        audio.stop()
        setFrameRate(0f)
    }

    /** Ekran, 24/30/60 fps görüntüye uyan bir tazeleme hızına geçebilsin. */
    private fun setFrameRate(fps: Float) {
        val surface = surface ?: return
        if (Build.VERSION.SDK_INT < 31 || !surface.isValid) return
        surface.setFrameRate(fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
    }

    /** Tek bir oynatma; ekran tazelemesi başına bir kez ilerler. */
    private inner class Playback(val start: Int) : Choreographer.FrameCallback {
        private val clock = PlaybackClock()
        private val pacer = FramePacer(project.frameRate, start) { from ->
            FramePlanner.nextSyncFrame(project, from, renderer.videos::syncAfter)
        }
        private var measureAt = 0L
        private var reported = start
        private var shown = start
        private var pending: FrameRenderer.Prepared? = null
        private var lastVsync = 0L
        private var vsync = 16_666_667L

        override fun doFrame(vsyncNs: Long) {
            if (playback !== this) return
            val project = project
            val frame = start + project.frameRate.sampleToFrame(heard(vsyncNs))
            if (frame != reported) {
                reported = frame
                main.obtainMessage(0, frame, 0, this).sendToTarget()
            }
            if (frame >= project.duration) return
            Choreographer.getInstance().postFrameCallback(this)
            if (window != null) drawing { advance(project, frame) }
        }

        /** Şimdi çizilen kare ekranda göründüğünde duyulacak olan konum. */
        private fun heard(vsyncNs: Long): Long {
            val step = vsyncNs - lastVsync
            if (step in 4_000_000L..vsync) vsync = step
            lastVsync = vsyncNs
            val now = System.nanoTime()
            if (now >= measureAt) {
                clock.update(now, audio.heard(now))
                if (clock.isRunning) measureAt = now + MEASURE_NS
            }
            return clock.at(vsyncNs + 2 * vsync)
        }

        private fun advance(project: Project, frame: Int) {
            var next = pending ?: prepare(project, pacer.next(frame), browsing = false)
            if (next.project !== project) next = prepare(project, next.frame, browsing = false)
            if (renderer.isReady(next) && next.frame <= frame) {
                present(next)
                dropped += next.frame - shown - 1
                shown = next.frame
                pacer.shown(shown)
                next = prepare(project, pacer.next(frame), browsing = false)
                // Az önce istenen kareden sonrası: onun klipleri çözücülerini artık almıştır.
                renderer.anticipate(project, next.frame, pixelScale(project), project.frameRate.fps)
            }
            pending = next
        }
    }

    private companion object {
        const val CACHED_FRAMES = 20
        const val MAX_CACHE_BYTES = 192L shl 20
        const val STALE_NS = 400_000_000L
        const val MEASURE_NS = 100_000_000L
    }
}

/** Başka bir uygulama sesi alınca ya da kulaklık çıkınca [onLost] çağırır. */
private class AudioFocus(private val context: Context, private val onLost: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioOutput.ATTRIBUTES)
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost()
        }, Handler(Looper.getMainLooper()))
        .build()
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onLost()
    }

    fun acquire() {
        manager.requestAudioFocus(request)
        context.registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    }

    fun release() {
        manager.abandonAudioFocusRequest(request)
        context.unregisterReceiver(unplugged)
    }
}
