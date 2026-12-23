package com.gnsic.eleventhsec.media

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.Size
import com.gnsic.eleventhsec.core.plan.clips
import com.gnsic.eleventhsec.core.plan.fitted
import com.gnsic.eleventhsec.core.plan.targetUs
import com.gnsic.eleventhsec.gl.Compositor
import com.gnsic.eleventhsec.gl.Gl
import com.gnsic.eleventhsec.gl.GlImage
import com.gnsic.eleventhsec.gl.RenderTarget
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil

/**
 * Bir karede görünen bütün videoların dokularını sağlar.
 *
 * Çözücüler kaynağa göre paylaştırılır: hedefe en yakın konumdaki çözücü sürdürülür, bu yüzden
 * bölünmüş ama kaynağı süren klipler tek çözücüyle akar. Yaklaşan klipler [anticipate] ile kesmeden
 * önce hazırlanır. Duraklatılmış gezinmede gösterilen kareler GPU'da saklanır; geriye adımlar
 * yeniden çözme gerektirmez. Yalnızca GL iş parçacığında kullanılır.
 */
class VideoFrames(
    private val context: Context,
    private val compositor: Compositor,
    private val realtime: Boolean,
    var cacheBytes: Long,
) : AutoCloseable {

    /** Tek kare için yapılmış isteklerin tümü. */
    class Shot internal constructor(internal val needs: List<Need>, internal val browsing: Boolean)

    internal class Need(val clipId: Long, val asset: Asset, val target: Long, val size: Size, val width: Int, val height: Int) {
        var slot: Slot? = null
        var request: VideoDecoder.Request? = null
        var cached: Cached? = null
    }

    /** [failures]: açıldığı sırada dosyasının hata sayısı. */
    internal class Slot(val decoder: VideoDecoder, val failures: Int) {
        var request: VideoDecoder.Request? = null
        var usedAt = 0L
        val asset get() = decoder.asset
    }

    internal class Cached(val asset: Asset, val frame: VideoDecoder.Frame, val target: RenderTarget) {
        var usedAt = 0L
        val bytes get() = target.width.toLong() * target.height * 4
    }

    class Stats(
        val decoders: Int,
        /** Gösterileceği anda hazırlanmamış, arama ya da yeni çözücü gerektiren istekler. */
        val coldStarts: Int,
        val decodes: Int,
        val cacheHits: Int,
    )

    private val arrivals = HandlerThread("video-arrivals").apply { start() }
    private val arrivalHandler = Handler(arrivals.looper)
    private val slots = ArrayList<Slot>()
    private val reserved = HashMap<Long, Slot>()
    private val cache = ArrayList<Cached>()

    // Yeniden bağlanan medya kimliğini korur; bu yüzden bütün eşleştirmeler kimliğe değil dosyaya göredir.
    private val failures = HashMap<Asset, Int>()
    private var clock = 0L
    private var coldStarts = 0
    private var decodes = 0
    private var cacheHits = 0

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var changes = 0

    val stats get() = Stats(slots.size, coldStarts, decodes, cacheHits)

    /** Çözücülerin çözdüğü toplam kare; değiştikçe iş ilerliyordur. */
    val progress: Long get() = slots.sumOf { it.decoder.progress }

    /** Açılamayan ya da çözülemeyen dosyaların kimlikleri. */
    val broken: Set<Long> get() = failures.keys.filter(::isBroken).mapTo(HashSet()) { it.id }

    private fun isBroken(asset: Asset): Boolean = (failures[asset] ?: 0) >= MAX_FAILURES

    /**
     * [plan] karesindeki videoları ister, beklemez. [pixelScale] bir proje pikselinin çıktıda kapladığı
     * pikseldir. [browsing]: duraklatılmış gezinme; kareler önbelleğe alınır ve oradan okunur.
     */
    fun request(project: Project, plan: List<LayerPlan>, pixelScale: Float, browsing: Boolean = false): Shot {
        clock++
        closeFailed()
        val needs = ArrayList<Need>()
        for (layer in plan) for (clip in layer.clips) need(project, clip, pixelScale)?.let(needs::add)
        val open = needs.filter { need ->
            if (browsing) need.cached = cached(need)
            need.cached == null && !isBroken(need.asset)
        }
        assign(open, browsing)
        closeIdle()
        return Shot(needs, browsing)
    }

    private fun need(project: Project, clip: ClipPlan, pixelScale: Float): Need? {
        val asset = project.assets[(clip.content as? VideoContent ?: return null).assetId] ?: return null
        val size = asset.fitted(project.width, project.height)
        val shown = minOf(ceil(size.width * clip.scale * pixelScale).toInt(), asset.width).coerceAtLeast(16)
        return Need(clip.clipId, asset, project.targetUs(clip), size, shown, (shown * size.height / size.width).toInt().coerceAtLeast(1))
    }

    /** [busy]: aynı karedeki başka kliplerin kullandığı çözücüler; onlardan alınmaz. */
    private fun assign(needs: List<Need>, browsing: Boolean, busy: Set<Slot> = emptySet()) {
        val free = slots.filterTo(HashSet()) { it !in busy }
        val waiting = ArrayList<Need>()
        // Aynı dosyanın aynı karesini gösteren klipler tek çözücüyü paylaşır.
        val twins = needs.groupBy { it.asset to it.target }.values
        for (need in twins.map { it.first() }) {
            val near = free.filter { it.asset == need.asset }.minByOrNull { distance(it, need.target) }
            if (near != null && distance(near, need.target) < NEAR_US) take(need, near, free, 0) else waiting += need
        }
        for (need in waiting) {
            coldStarts++
            val idle = free.filter { it.asset == need.asset }
            val slot = idle.firstOrNull { it !in reserved.values } ?: idle.firstOrNull() ?: open(need.asset, free)
            take(need, slot, free, if (browsing) history(slot, need) else 0)
        }
        for (group in twins) for (need in group) {
            need.slot = group.first().slot
            need.request = group.first().request
        }
    }

    private fun take(need: Need, slot: Slot, free: MutableSet<Slot>, history: Int) {
        free -= slot
        reserved.values.remove(slot)
        ask(slot, need.target, history)
        need.slot = slot
        need.request = slot.request
    }

    private fun ask(slot: Slot, target: Long, history: Int) {
        slot.usedAt = clock
        val current = slot.request
        if (current != null && (current.targetUs == target || current.frame?.contains(target) == true)) return
        decodes++
        slot.request = slot.decoder.request(target, history)
    }

    /** Çözücünün son istenen konumundan ileri doğru uzaklık; geri ya da uzaksa [NEAR_US] ve üstü. */
    private fun distance(slot: Slot, target: Long): Long {
        val current = slot.request ?: return NEAR_US
        return when {
            current.targetUs == target || current.frame?.contains(target) == true -> 0
            target > current.targetUs -> target - current.targetUs
            else -> NEAR_US + current.targetUs - target
        }
    }

    /** Küçük bir geri adımda önceki kareler de çözülüp saklanır; sonraki geri adımlar hazır bulunur. */
    private fun history(slot: Slot, need: Need): Int {
        val back = (slot.request?.targetUs ?: return 0) - need.target
        return if (back in 1..BACK_STEP_US && fits(need)) HISTORY else 0
    }

    /** Yer açmak için kapatılan çözücü [free] içinden de çıkar; yoksa aynı karenin başka bir klibine verilirdi. */
    private fun open(asset: Asset, free: MutableSet<Slot>): Slot {
        if (slots.size >= MAX_OPEN) {
            free.filter { it !in reserved.values }.minByOrNull { it.usedAt }?.let {
                free -= it
                close(it)
            }
        }
        val failed = failures[asset] ?: 0
        val decoder = VideoDecoder(context, asset, realtime, arrivalHandler, preferSoftware = failed > 0) {
            lock.withLock {
                changes++
                changed.signalAll()
            }
        }
        return Slot(decoder, failed).also(slots::add)
    }

    private fun close(slot: Slot) {
        slots -= slot
        reserved.values.remove(slot)
        slot.decoder.close()
    }

    /**
     * Hata veren çözücüleri kapatır. Kodek servisi çökünce hepsi birden ölür; aynı dosyanın birlikte açık olan
     * çözücüleri bu yüzden tek hata sayılır.
     */
    private fun closeFailed() {
        for (slot in slots.toList()) {
            val failure = slot.decoder.failure ?: continue
            val count = if (failure is UnreadableVideo) MAX_FAILURES else slot.failures + 1
            failures[slot.asset] = maxOf(failures[slot.asset] ?: 0, count)
            close(slot)
        }
    }

    private fun closeIdle() {
        val idle = slots.filter { it.usedAt < clock && it !in reserved.values }.sortedBy { it.usedAt }
        idle.dropLast(MAX_IDLE).forEach(::close)
    }

    /** [frame] karesinden sonraki [horizon] karede başlayacak videoların ilk karelerini şimdiden hazırlar. */
    fun anticipate(project: Project, frame: Int, horizon: Int) {
        closeFailed()
        val upcoming = FramePlanner.upcomingVideos(project, frame, horizon)
        reserved.keys.retainAll(upcoming.mapTo(HashSet()) { it.clipId })
        for (clip in upcoming) {
            if (clip.clipId in reserved) continue
            val need = need(project, clip, 1f) ?: continue
            if (isBroken(need.asset)) continue
            val free = slots.filterTo(HashSet()) { it.usedAt < clock && it !in reserved.values }
            val slot = free.firstOrNull { it.asset == need.asset } ?: open(need.asset, free)
            ask(slot, need.target, 0)
            reserved[clip.clipId] = slot
        }
    }

    /** Gelen kareleri dokulara alır; [shot] karesindeki tüm videolar hazırsa true. Beklemez. */
    fun isReady(shot: Shot): Boolean {
        var ready = true
        for (need in shot.needs) if (!isReady(need, shot)) ready = false
        return ready
    }

    private fun isReady(need: Need, shot: Shot): Boolean {
        if (need.cached != null) return true
        val slot = need.slot ?: return true
        if (slot.decoder.failure != null) {
            retry(need, shot)
            return need.slot == null
        }
        return slot.decoder.latch(need.request!!) { frame -> if (shot.browsing) store(need, slot, frame, shot) }
    }

    /** Hatadan sonra önce yazılım çözücüsü denenir; dosya hiç açılamıyorsa klip boş geçilir. */
    private fun retry(need: Need, shot: Shot) {
        closeFailed()
        need.slot = null
        if (isBroken(need.asset)) return
        val others = shot.needs.filter { it.asset != need.asset || it.target != need.target }
        assign(listOf(need), browsing = false, busy = others.mapNotNullTo(HashSet()) { it.slot })
    }

    /** [shot] hazır olana kadar en çok [timeoutMs] bekler. */
    fun await(shot: Shot, timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val seen = lock.withLock { changes }
            if (isReady(shot)) return true
            lock.withLock {
                while (changes == seen) {
                    val left = deadline - System.nanoTime()
                    if (left <= 0) return false
                    changed.await(left, TimeUnit.NANOSECONDS)
                }
            }
        }
    }

    /** [clip] videosunun dokusu; dosya açılamıyorsa null. */
    fun image(shot: Shot, clip: ClipPlan): GlImage? {
        val need = shot.needs.firstOrNull { it.clipId == clip.clipId } ?: return null
        val size = need.size
        need.cached?.let { return GlImage(it.target.texture, false, size.width, size.height, it.target.width.toFloat(), Gl.IDENTITY) }
        return need.slot?.decoder?.image(size.width, size.height)
    }

    // --- önbellek -----------------------------------------------------------

    private fun fits(need: Need) = need.width.toLong() * need.height * 4 * (HISTORY + 4) <= cacheBytes

    private fun cached(need: Need): Cached? = cache.firstOrNull {
        it.asset == need.asset && need.target in it.frame && it.target.width >= need.width * 9 / 10
    }?.also {
        it.usedAt = clock
        cacheHits++
    }

    /** Yer açılırken [shot] karesinin gösterdikleri atılmaz; onlardan başka atılacak kalmadıysa kare saklanmaz. */
    private fun store(need: Need, slot: Slot, frame: VideoDecoder.Frame, shot: Shot) {
        if (!fits(need)) return
        val old = cache.filter { it.asset == need.asset && it.frame.pts == frame.pts }.maxByOrNull { it.target.width }
        if (old != null && old.target.width >= need.width) return
        val bytes = need.width.toLong() * need.height * 4
        val shown = shot.needs.mapNotNullTo(HashSet()) { it.cached }
        if (shown.sumOf { it.bytes } + bytes > cacheBytes) return
        var spare: RenderTarget? = null
        fun drop(entry: Cached) {
            cache -= entry
            if (spare == null && entry.target.width == need.width && entry.target.height == need.height) spare = entry.target
            else entry.target.close()
        }
        if (old != null && old !in shown) drop(old)
        while (cache.sumOf { it.bytes } + bytes > cacheBytes) drop(cache.filter { it !in shown }.minBy { it.usedAt })
        val target = spare ?: RenderTarget(need.width, need.height)
        compositor.copy(slot.decoder.image(1f, 1f)!!, target)
        cache += Cached(need.asset, frame, target).also { it.usedAt = clock }
    }

    /** [assetId] dosyasında [us] anında ya da sonrasında bilinen ilk anahtar kare, µs. */
    fun syncAfter(assetId: Long, us: Long): Long? =
        slots.filter { it.asset.id == assetId }.mapNotNull { it.decoder.syncAfter(us) }.minOrNull()

    /** Uygulama arka plana geçerken donanımı ve belleği bırakır; sonraki istekte yeniden açılır. */
    fun releaseAll() {
        slots.toList().forEach(::close)
        cache.forEach { it.target.close() }
        cache.clear()
    }

    /** Yeniden bağlanan dosyaların tekrar denenmesini sağlar. */
    fun forgetFailures() = failures.clear()

    override fun close() {
        releaseAll()
        arrivals.quitSafely()
    }

    private companion object {
        const val NEAR_US = 400_000L
        const val BACK_STEP_US = 400_000L
        const val HISTORY = 12
        const val MAX_OPEN = 4
        const val MAX_IDLE = 2
        const val MAX_FAILURES = 3
    }
}
