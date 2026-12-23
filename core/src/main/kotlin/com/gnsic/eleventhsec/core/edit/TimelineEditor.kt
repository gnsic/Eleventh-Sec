package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.model.Animated
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.AudioContent
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Content
import com.gnsic.eleventhsec.core.model.Easing
import com.gnsic.eleventhsec.core.model.Fade
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.Keyframe
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.MAX_SPEED_PCT
import com.gnsic.eleventhsec.core.model.MIN_SPEED_PCT
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.Transition
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.model.UNITS_PER_FRAME
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.core.model.frames
import com.gnsic.eleventhsec.core.model.maxDuration

/*
 * Zaman çizelgesinin tüm düzenleme işlemleri. Her işlem saf bir fonksiyondur: yeni bir Project
 * döndürür, uygulanamıyorsa aynı nesneyi (ya da null) verir. Bütün konumlar tam sayı karedir ve
 * her işlem normalized() ile biter; sıralama, çakışmazlık ve geçiş kuralları tek yerde korunur.
 */

/** Yeni öğe oluşturan işlemlerin sonucu. */
data class Created(val project: Project, val id: Long)

/** Görsel ve metin kliplerinin başlangıç süresi, saniye. */
const val DEFAULT_STILL_SECONDS = 3

// --- katmanlar --------------------------------------------------------------

fun Project.addLayer(kind: LayerKind): Created {
    val layer = Layer(id = nextId, kind = kind)
    return Created(copy(layers = listOf(layer) + layers, nextId = nextId + 1).normalized(), layer.id)
}

fun Project.removeLayer(layerId: Long): Project {
    val layer = layer(layerId) ?: return this
    return if (layer.locked) this else copy(layers = layers - layer).normalized()
}

/** Katmanı [toIndex] sırasına taşır; görüntü ve ses katmanları kendi grubunda kalır. */
fun Project.moveLayer(layerId: Long, toIndex: Int): Project {
    val layer = layer(layerId) ?: return this
    val rest = layers - layer
    return copy(layers = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), layer) }).normalized()
}

/** Gizleme, susturma, kilitleme. */
fun Project.updateLayer(layerId: Long, change: (Layer) -> Layer): Project =
    copy(layers = layers.map { if (it.id == layerId) change(it) else it })

// --- ekleme -----------------------------------------------------------------

/**
 * Seçilen dosyaları [at] karesinden başlayarak art arda dizer. [layerId] uygunsa ve yer varsa oraya,
 * yoksa yeni katmana eklenir. Görüntüler ve sesler ayrı katmanlara gider. Dönen kimlik ilk klibindir.
 */
fun Project.insertMedia(media: List<Asset>, at: Int, layerId: Long?): Created? {
    if (media.isEmpty()) return null
    var project = this
    var firstId: Long? = null
    for (kind in LayerKind.entries) {
        val clips = mutableListOf<Clip>()
        var start = maxOf(at, 0)
        for (item in media) {
            val content: (Long) -> Content = when (item.kind) {
                AssetKind.VIDEO -> ::VideoContent
                AssetKind.IMAGE -> ::ImageContent
                AssetKind.AUDIO -> ::AudioContent
            }
            if ((item.kind == AssetKind.AUDIO) != (kind == LayerKind.AUDIO)) continue
            val existing = project.assets.values.firstOrNull { it.uri == item.uri && it.kind == item.kind }
            val asset = existing ?: item.copy(id = project.nextId)
            if (existing == null) {
                project = project.copy(assets = project.assets + (asset.id to asset), nextId = project.nextId + 1)
            }
            val duration = if (item.kind == AssetKind.IMAGE) stillFrames else asset.frames(frameRate)
            clips += Clip(id = project.nextId, start = start, duration = duration, content = content(asset.id))
            project = project.copy(nextId = project.nextId + 1)
            start += duration
        }
        if (clips.isNotEmpty()) {
            if (firstId == null) firstId = clips.first().id
            project = project.place(clips, layerId)
        }
    }
    return Created(project.normalized(), firstId!!)
}

/** [at] karesine ekler. İstenen katmanda orada yer yoksa katmanın sonuna; katman kilitliyse yeni katmana. */
fun Project.insertMediaInto(media: List<Asset>, at: Int, layerId: Long?): Created? {
    val created = insertMedia(media, at, layerId)
    val end = layerId?.let(::layer)?.takeUnless { it.locked }?.clips?.lastOrNull()?.end
    return if (end == null || created == null || created.project.layerOf(created.id)?.id == layerId) created
    else insertMedia(media, end, layerId)
}

fun Project.insertText(content: TextContent, at: Int, layerId: Long?): Created {
    val clip = Clip(id = nextId, start = maxOf(at, 0), duration = stillFrames, content = content)
    return Created(copy(nextId = nextId + 1).place(listOf(clip), layerId).normalized(), clip.id)
}

private val Project.stillFrames: Int get() = DEFAULT_STILL_SECONDS * frameRate.fps

/** Klipleri tercih edilen katmana, orada yer yoksa kendi türünün en üstünde açılan yeni katmana koyar. */
private fun Project.place(clips: List<Clip>, layerId: Long?, muted: Boolean = false): Project {
    val kind = clips.first().content.layerKind
    val span = clips.first().start until clips.last().end
    val target = layerId?.let(::layer)?.takeIf { layer ->
        layer.kind == kind && !layer.locked && layer.clips.none { it.start <= span.last && it.end > span.first }
    }
    if (target != null) return updateLayer(target.id) { it.copy(clips = it.clips + clips) }
    val fresh = Layer(id = nextId, kind = kind, muted = muted, clips = clips)
    return copy(layers = listOf(fresh) + layers, nextId = nextId + 1)
}

// --- bölme ve kırpma --------------------------------------------------------

/**
 * Klip [at] karesinde bölünebilir mi? Geçişin içinden bölünmez: parçaya sığmayan geçiş kısalır, görüntü
 * değişirdi.
 */
fun Project.canSplit(clipId: Long, at: Int): Boolean {
    val clip = editable(clipId) ?: return false
    val from = clip.start + maxOf(clip.transitionIn?.framesAfter ?: 0, 1)
    val to = clip.end - maxOf(transitionOut(clip)?.framesBefore ?: 0, 1)
    return at in from..to
}

/** Klibi [at] karesinde ikiye böler; görüntü ve ses hiçbir karede değişmez. Dönen kimlik sağ parçanındır. */
fun Project.split(clipId: Long, at: Int): Created? {
    val clip = editable(clipId) ?: return null
    if (!canSplit(clipId, at)) return null
    val k = at - clip.start
    val right = clip.copy(
        id = nextId,
        start = at,
        duration = clip.duration - k,
        sourceIn = clip.sourceAt(k),
        speedSpan = 0,
        props = clip.props.shifted(-k),
        // Geçiş olan uçta solma zaten uygulanmıyordu; sağ parçada ortaya çıkmamalı.
        fadeIn = if (clip.transitionIn != null) Fade() else clip.fadeIn.copy(hidden = clip.fadeIn.hidden + k),
        transitionIn = null,
    )
    val left = clip.copy(
        duration = k,
        speedSpan = 0,
        fadeOut = if (transitionOut(clip) != null) Fade() else clip.fadeOut.copy(hidden = clip.fadeOut.hidden + right.duration),
    )
    return Created(copy(nextId = nextId + 1).replace(clipId, listOf(left, right)).normalized(), right.id)
}

/** Klibin başını [to] karesine çeker; kaynak, önceki klip ve en az bir kare ile sınırlıdır. */
fun Project.trimStart(clipId: Long, to: Int): Project {
    val clip = editable(clipId) ?: return this
    val hidden = if (clip.content.timed) clip.sourceIn / clip.speedPct else Int.MAX_VALUE.toLong()
    val earliest = maxOf(previousEnd(clip).toLong(), clip.start - hidden).toInt()
    val start = to.coerceIn(earliest, clip.end - 1)
    if (start == clip.start) return this
    val delta = start - clip.start
    return replace(
        clipId,
        clip.copy(
            start = start,
            duration = clip.end - start,
            sourceIn = clip.sourceAt(delta),
            speedSpan = 0,
            props = clip.props.shifted(-delta),
        ),
    ).normalized()
}

/** Klibin sonunu [to] karesine çeker; kaynak, sonraki klip ve en az bir kare ile sınırlıdır. */
fun Project.trimEnd(clipId: Long, to: Int): Project {
    val clip = editable(clipId) ?: return this
    val latest = minOf(nextStart(clip).toLong(), clip.start.toLong() + maxDuration(clip)).toInt()
    val end = to.coerceIn(clip.start + 1, latest)
    if (end == clip.end) return this
    return replace(clipId, clip.copy(duration = end - clip.start, speedSpan = 0)).normalized()
}

private fun Project.previousEnd(clip: Clip): Int =
    layerOf(clip.id)!!.clips.lastOrNull { it.start < clip.start }?.end ?: 0

private fun Project.nextStart(clip: Clip): Int =
    layerOf(clip.id)!!.clips.firstOrNull { it.start > clip.start }?.start ?: Int.MAX_VALUE

/** Klipten sağındaki bitişik klibe geçiş. */
private fun Project.transitionOut(clip: Clip): Transition? =
    layerOf(clip.id)!!.clips.firstOrNull { it.start == clip.end }?.transitionIn

// --- taşıma, silme, çoğaltma ------------------------------------------------

/** Klibi [layerId] katmanında [start] karesine, dolu ise en yakın boşluğa taşır. */
fun Project.move(clipId: Long, layerId: Long, start: Int): Project {
    val clip = editable(clipId) ?: return this
    val target = layer(layerId) ?: return this
    if (target.locked || target.kind != clip.content.layerKind) return this
    val slot = target.clips.filter { it.id != clipId }.nearestSlot(clip.duration, start)
    if (slot == clip.start && layerOf(clipId)?.id == layerId) return this
    val moved = clip.copy(start = slot)
    return replace(clipId, emptyList()).updateLayer(layerId) { it.copy(clips = it.clips + moved) }
        .withoutEmptied(layerOf(clipId)!!).normalized()
}

/** Klibi [index] sırasında açılan yeni bir katmana taşır; gizli ya da sessizse öyle kalır. */
fun Project.moveToNewLayer(clipId: Long, index: Int, start: Int): Project {
    val clip = editable(clipId) ?: return this
    val source = layerOf(clipId)!!
    val fresh = source.copy(id = nextId, clips = listOf(clip.copy(start = maxOf(start, 0))))
    val rest = replace(clipId, emptyList())
    val layers = rest.layers.toMutableList().apply { add(index.coerceIn(0, size), fresh) }
    return rest.copy(layers = layers, nextId = nextId + 1).withoutEmptied(source).normalized()
}

/** Çakışma olmadan [duration] karelik yer bulunan, [desired] karesine en yakın başlangıç. */
private fun List<Clip>.nearestSlot(duration: Int, desired: Int): Int {
    var best = -1
    var gapStart = 0
    for (i in 0..size) {
        val gapEnd = if (i < size) this[i].start else Int.MAX_VALUE
        if (gapEnd - gapStart >= duration) {
            val candidate = desired.coerceIn(gapStart, gapEnd - duration)
            if (best < 0 || distance(candidate, desired) < distance(best, desired)) best = candidate
        }
        if (i < size) gapStart = this[i].end
    }
    return best
}

private fun distance(a: Int, b: Int): Long = kotlin.math.abs(a.toLong() - b)

fun Project.delete(clipId: Long): Project {
    editable(clipId) ?: return this
    return replace(clipId, emptyList()).withoutEmptied(layerOf(clipId)!!).normalized()
}

/** Klibi siler ve aynı katmandaki sonraki klipleri onun süresi kadar öne çeker. */
fun Project.rippleDelete(clipId: Long): Project {
    val clip = editable(clipId) ?: return this
    val layer = layerOf(clipId)!!
    return updateLayer(layer.id) { l ->
        l.copy(
            clips = l.clips.filter { it.id != clipId }
                .map { if (it.start > clip.start) it.copy(start = it.start - clip.duration) else it },
        )
    }.withoutEmptied(layer).normalized()
}

/**
 * Klibi hemen ardına, orada yer yoksa hemen üstte açılan yeni katmanda aynı konuma kopyalar. Gizli ya da
 * susturulmuş klibin kopyası da öyledir.
 */
fun Project.duplicate(clipId: Long): Created? {
    val clip = editable(clipId) ?: return null
    val layer = layerOf(clipId)!!
    val copy = clip.copy(id = nextId, transitionIn = null)
    if (nextStart(clip) - clip.end >= clip.duration) {
        val placed = copy(nextId = nextId + 1)
            .updateLayer(layer.id) { it.copy(clips = it.clips + copy.copy(start = clip.end)) }
        return Created(placed.normalized(), copy.id)
    }
    val fresh = layer.copy(id = nextId + 1, clips = listOf(copy))
    val layers = layers.toMutableList().apply { add(layers.indexOf(layer), fresh) }
    return Created(copy(layers = layers, nextId = nextId + 2).normalized(), copy.id)
}

// --- hız --------------------------------------------------------------------

/**
 * Klibin hızını yüzde olarak ayarlar. Yeni süre tam kareye oturur. Yavaşlayan klip uzayıp
 * sonrakine değerse yalnızca aynı katmandaki klipler gerektiği kadar ileri itilir.
 */
fun Project.setSpeed(clipId: Long, speedPct: Int): Project {
    val clip = editable(clipId) ?: return this
    val speed = speedPct.coerceIn(MIN_SPEED_PCT, MAX_SPEED_PCT)
    if (!clip.content.timed || speed == clip.speedPct) return this
    val span = if (clip.speedSpan > 0) clip.speedSpan else clip.duration.toLong() * clip.speedPct
    val duration = ((span + speed / 2) / speed).coerceIn(1, maxDuration(clip, speed).toLong()).toInt()
    val changed = clip.copy(
        speedPct = speed,
        speedSpan = span,
        duration = duration,
        props = clip.props.mapValues { (_, anim) -> anim.scaled(clip.speedPct, speed) },
    )
    val layer = layerOf(clipId)!!
    var edge = 0
    val clips = layer.clips.map { original ->
        val next = if (original.id == clipId) changed else original
        val placed = if (next.start < edge) next.copy(start = edge) else next
        edge = placed.end
        placed
    }
    return updateLayer(layer.id) { it.copy(clips = clips) }.normalized()
}

/** Anahtar kareleri yeni hıza ölçekler; tam kareye yuvarlanınca üst üste binenlerden sonuncusu kalır. */
private fun Animated.scaled(from: Int, to: Int): Animated = copy(
    keys = keys.map { it.copy(frame = Math.floorDiv(it.frame.toLong() * from * 2 + to, to * 2L).toInt()) }
        .associateBy { it.frame }.values.toList(),
)

// --- özellikler, anahtar kareler, solma, geçiş ------------------------------

/** Özelliğin değerini yazar. Özellikte anahtar kare varsa değer [at] karesine anahtar kare olarak girer. */
fun Project.setProperty(clipId: Long, property: Property, value: Float, at: Int): Project =
    editProperty(clipId, property) { clip, anim ->
        val v = value.coerceIn(property.min, property.max)
        if (anim.keys.isEmpty()) {
            anim.copy(value = v)
        } else {
            val frame = clip.localFrame(at)
            val easing = anim.keyAt(frame)?.easing ?: anim.keys.lastOrNull { it.frame < frame }?.easing ?: Easing.LINEAR
            anim.with(Keyframe(frame, v, easing))
        }
    }

/** [at] karesine o anki değerle anahtar kare koyar; varsa kaldırır. */
fun Project.toggleKeyframe(clipId: Long, property: Property, at: Int): Project =
    editProperty(clipId, property) { clip, anim ->
        val frame = clip.localFrame(at)
        if (anim.keyAt(frame) == null) {
            anim.with(Keyframe(frame, anim.at(frame)))
        } else {
            val left = anim.keys.filter { it.frame != frame }
            Animated(value = if (left.isEmpty()) anim.at(frame) else anim.value, keys = left)
        }
    }

fun Project.setEasing(clipId: Long, property: Property, at: Int, easing: Easing): Project =
    editProperty(clipId, property) { clip, anim ->
        val key = anim.keyAt(clip.localFrame(at)) ?: return@editProperty anim
        anim.with(key.copy(easing = easing))
    }

private fun Clip.localFrame(at: Int): Int = (at - start).coerceIn(0, duration - 1)

private fun Project.editProperty(clipId: Long, property: Property, change: (Clip, Animated) -> Animated): Project {
    val clip = editable(clipId) ?: return this
    val before = clip[property]
    val after = change(clip, before)
    return if (after == before) this else replace(clipId, clip.copy(props = clip.props + (property to after)))
}

/** Solmaların klip içindeki uzunluğunu yazar; null olan uca dokunulmaz. */
fun Project.setFade(clipId: Long, fadeIn: Int?, fadeOut: Int?): Project {
    val clip = editable(clipId) ?: return this
    val changed = clip.copy(
        fadeIn = if (fadeIn == null) clip.fadeIn else Fade(fadeIn.coerceIn(0, clip.duration)),
        fadeOut = if (fadeOut == null) clip.fadeOut else Fade(fadeOut.coerceIn(0, clip.duration)),
    )
    return if (changed == clip) this else replace(clipId, changed)
}

/** [clipId] ile solundaki bitişik klip arasına geçiş koyar; [type] null ise kaldırır. */
fun Project.setTransition(clipId: Long, type: TransitionType?, duration: Int): Project {
    val clip = editable(clipId) ?: return this
    if (clip.content.layerKind != LayerKind.VISUAL || previousEnd(clip) != clip.start || clip.start == 0) return this
    val transition = type?.let { Transition(it, maxOf(duration, 1)) }
    return replace(clipId, clip.copy(transitionIn = transition)).normalized()
}

/**
 * Videonun sesini bağımsız bir ses klibine ayırır ve videoyu susturur. Duyulan değişmez: geçişte klibin
 * dışına taşan ses, kaynağın yettiği kadarıyla ve geçişteki solmasıyla birlikte yeni klibe girer. Susturulmuş
 * katmandan ayrılan ses susturulmuş katmana gider. Klibin sesi zaten kapalıysa null.
 */
fun Project.detachAudio(clipId: Long): Created? {
    val clip = editable(clipId) ?: return null
    val asset = (clip.content as? VideoContent)?.let { assets[it.assetId] } ?: return null
    if (!asset.hasAudio || clip.isSilent) return null
    val silenced = layerOf(clipId)!!.muted
    val transitionOut = transitionOut(clip)
    val fadeIn = clip.transitionIn?.soundIn ?: clip.fadeIn
    val fadeOut = transitionOut?.soundOut ?: clip.fadeOut
    val before = if (clip.transitionIn == null) 0 else minOf(fadeIn.hidden.toLong(), clip.sourceIn / clip.speedPct).toInt()
    val after = if (transitionOut == null) 0 else minOf(fadeOut.hidden, maxDuration(clip) - clip.duration)
    val audio = Clip(
        id = nextId,
        start = clip.start - before,
        duration = before + clip.duration + after,
        content = AudioContent(asset.id),
        sourceIn = clip.sourceAt(-before),
        speedPct = clip.speedPct,
        speedSpan = if (before + after == 0) clip.speedSpan else 0,
        props = clip.props.filterKeys { it == Property.VOLUME }.shifted(before),
        fadeIn = fadeIn.copy(hidden = fadeIn.hidden - before),
        fadeOut = fadeOut.copy(hidden = fadeOut.hidden - after),
    )
    val muted = clip.copy(props = clip.props + (Property.VOLUME to Animated(0f)))
    val free = layers.firstOrNull { layer ->
        layer.kind == LayerKind.AUDIO && !layer.locked && layer.muted == silenced &&
            layer.clips.none { it.start < audio.end && it.end > audio.start }
    }
    val placed = copy(nextId = nextId + 1).replace(clipId, muted).place(listOf(audio), free?.id, muted = silenced)
    return Created(placed.normalized(), audio.id)
}

fun Project.setText(clipId: Long, content: TextContent): Project {
    val clip = editable(clipId) ?: return this
    return if (clip.content !is TextContent || clip.content == content) this else replace(clipId, clip.copy(content = content))
}

/**
 * Yerinden kaldırılmış [assetId] dosyasının yerine [file] dosyasını koyar. Yeni dosya kısaysa klipler
 * onun sonunda biter. Tür farklıysa ya da bir klibin başladığı yer yeni dosyada yoksa null.
 */
fun Project.relink(assetId: Long, file: Asset): Project? {
    val old = assets[assetId]?.takeIf { it.kind == file.kind } ?: return null
    val linked = copy(assets = assets + (assetId to file.copy(id = old.id)))
    val end = file.frames(frameRate).toLong() * UNITS_PER_FRAME
    val users = layers.flatMap { it.clips }.filter { it.assetId == assetId && it.content.timed }
    if (users.any { it.sourceIn >= end }) return null
    return linked.copy(
        layers = layers.map { layer ->
            layer.copy(clips = layer.clips.map { if (it in users) it.copy(duration = minOf(it.duration, linked.maxDuration(it))) else it })
        },
    ).normalized()
}

// --- ortak yardımcılar ------------------------------------------------------

private fun Project.editable(clipId: Long): Clip? =
    layerOf(clipId)?.takeUnless { it.locked }?.clips?.first { it.id == clipId }

/**
 * Son klibi taşınan ya da silinen [source] katmanını kaldırır; ekranda boş satırlar birikmez.
 * Kullanıcının açtığı ve henüz hiçbir şey koymadığı katmanlara dokunulmaz.
 */
private fun Project.withoutEmptied(source: Layer): Project =
    copy(layers = layers.filterNot { it.id == source.id && it.clips.isEmpty() })

private fun Project.replace(clipId: Long, clip: Clip): Project = replace(clipId, listOf(clip))

private fun Project.replace(clipId: Long, with: List<Clip>): Project = copy(
    layers = layers.map { layer ->
        if (layer.clips.none { it.id == clipId }) layer
        else layer.copy(clips = layer.clips.flatMap { if (it.id == clipId) with else listOf(it) })
    },
)

private fun Map<Property, Animated>.shifted(delta: Int): Map<Property, Animated> = mapValues { it.value.shifted(delta) }

/** Klipleri sıralar, geçersiz geçişleri düşürür ya da kısaltır, kullanılmayan medyayı kayıttan çıkarır. */
internal fun Project.normalized(): Project {
    val sorted = layers.sortedBy { it.kind }.map { layer ->
        layer.copy(clips = layer.clips.sortedBy { it.start }.withValidTransitions())
    }
    val used = sorted.flatMapTo(HashSet()) { layer -> layer.clips.mapNotNull { it.assetId } }
    return copy(layers = sorted, assets = assets.filterKeys { it in used })
}

private fun List<Clip>.withValidTransitions(): List<Clip> {
    if (none { it.transitionIn != null }) return this
    val attached = List(size) { i -> i > 0 && this[i].transitionIn != null && this[i - 1].end == this[i].start }
    // İki ucunda da geçiş olan klipte her geçiş en fazla yarısını kullanır.
    val room = List(size) { i ->
        if (attached[i] && attached.getOrElse(i + 1) { false }) this[i].duration / 2 else this[i].duration
    }
    return mapIndexed { i, clip ->
        val transition = clip.transitionIn ?: return@mapIndexed clip
        if (!attached[i]) return@mapIndexed clip.copy(transitionIn = null)
        val longest = minOf(room[i - 1] * 2L + 1, room[i] * 2L).toInt()
        when {
            longest < 1 -> clip.copy(transitionIn = null)
            transition.duration > longest -> clip.copy(transitionIn = transition.copy(duration = longest))
            else -> clip
        }
    }
}
