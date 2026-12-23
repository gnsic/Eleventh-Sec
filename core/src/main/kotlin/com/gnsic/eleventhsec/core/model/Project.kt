package com.gnsic.eleventhsec.core.model

import com.gnsic.eleventhsec.core.time.FrameRate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Klibin kaynaktaki konumu bu inceliktedir: 1 proje karesi = 100 birim. Hız yüzdesiyle çarpım hep tam sayı kalır. */
const val UNITS_PER_FRAME = 100

const val MIN_SPEED_PCT = 25
const val MAX_SPEED_PCT = 400

enum class AssetKind { VIDEO, IMAGE, AUDIO }

/** Projede kullanılan bir dosya. Dosya kopyalanmaz, [uri] üzerinden okunur. */
@Serializable
data class Asset(
    val id: Long,
    val uri: String,
    val name: String,
    val kind: AssetKind,
    val durationUs: Long = 0,
    /** Döndürme uygulandıktan sonraki görünen boyut. */
    val width: Int = 0,
    val height: Int = 0,
    val rotation: Int = 0,
    val hasAudio: Boolean = false,
    /** Kaynağın yaklaşık kare süresi; kare seçimindeki tolerans için. */
    val frameDurationUs: Long = 0,
)

enum class LayerKind { VISUAL, AUDIO }

@Serializable
sealed interface Content {
    val layerKind: LayerKind get() = LayerKind.VISUAL

    /** Kaynağı zamanla ilerleyen içerik (video, ses). Görsel ve metin istenildiği kadar uzar. */
    val timed: Boolean get() = false
}

@Serializable
@SerialName("video")
data class VideoContent(val assetId: Long) : Content {
    override val timed get() = true
}

@Serializable
@SerialName("image")
data class ImageContent(val assetId: Long) : Content

@Serializable
@SerialName("audio")
data class AudioContent(val assetId: Long) : Content {
    override val layerKind get() = LayerKind.AUDIO
    override val timed get() = true
}

@Serializable
@SerialName("text")
data class TextContent(val text: String, val style: TextStyle = TextStyle()) : Content

enum class TextFont { SANS, SERIF, MONO, CONDENSED }

enum class TextAlign { LEFT, CENTER, RIGHT }

@Serializable
data class TextStyle(
    val font: TextFont = TextFont.SANS,
    /** Yazı boyutu, proje yüksekliğinin binde biri cinsinden. */
    val size: Int = 80,
    val color: Int = 0xFFFFFFFF.toInt(),
    val bold: Boolean = false,
    val italic: Boolean = false,
    val align: TextAlign = TextAlign.CENTER,
    /** Dış çizgi kalınlığı, yazı boyutunun yüzdesi; 0 = yok. */
    val outline: Int = 0,
    val outlineColor: Int = 0xFF000000.toInt(),
    /** 0 = arka plan yok. */
    val background: Int = 0,
)

/**
 * Açılma ya da kararma. [hidden], bölme sonrası klibin dışında kalan kare sayısıdır:
 * solmanın ortasından bölünen klipte görüntü değişmeden kalır. [equalPower] yalnızca sestedir:
 * geçişte biri kısılıp öteki açılan iki sesin toplam gücü sabit kalsın diye kazanç eğri ilerler.
 */
@Serializable
data class Fade(val length: Int = 0, val hidden: Int = 0, val equalPower: Boolean = false) {
    /** Bölmeden sonra klibin içinde kalan kare sayısı. */
    val visible: Int get() = maxOf(length - hidden, 0)

    /** Klip ucuna [distance] kare uzaktaki karenin çarpanı. */
    fun factor(distance: Int): Float {
        val i = distance + hidden
        return if (i >= length) 1f else (i + 1f) / (length + 1f)
    }
}

@Serializable
data class Clip(
    val id: Long,
    /** Zaman çizelgesindeki ilk kare. */
    val start: Int,
    /** Kare sayısı; [end] dahil değildir. */
    val duration: Int,
    val content: Content,
    /** Kaynaktaki başlangıç, 1/[UNITS_PER_FRAME] proje karesi. */
    val sourceIn: Long = 0,
    val speedPct: Int = 100,
    /** Hız değişmeden önceki kaynak aralığı; hız geri alınırsa kare kaybolmasın diye. 0 = yok. */
    val speedSpan: Long = 0,
    val props: Map<Property, Animated> = emptyMap(),
    val fadeIn: Fade = Fade(),
    val fadeOut: Fade = Fade(),
    /** Soldaki bitişik klipten bu klibe geçiş. */
    val transitionIn: Transition? = null,
) {
    val end: Int get() = start + duration

    operator fun get(property: Property): Animated = props[property] ?: Animated(property.default)

    operator fun contains(frame: Int): Boolean = frame in start until end

    /** Ses düzeyi baştan sona sıfır. */
    val isSilent: Boolean get() = this[Property.VOLUME].let { it.keys.isEmpty() && it.value <= 0f }

    /** Klibin başından [local] kare sonraki kaynak konumu, 1/[UNITS_PER_FRAME] kare. */
    fun sourceAt(local: Int): Long = if (content.timed) sourceIn + local.toLong() * speedPct else 0
}

@Serializable
data class Layer(
    val id: Long,
    val kind: LayerKind,
    val hidden: Boolean = false,
    val muted: Boolean = false,
    val locked: Boolean = false,
    /** Başlangıca göre sıralı, çakışmasız. */
    val clips: List<Clip> = emptyList(),
)

@Serializable
data class Project(
    val id: String,
    val name: String,
    val width: Int,
    val height: Int,
    val frameRate: FrameRate,
    /** İlk katman en üsttedir; ses katmanları her zaman sondadır. */
    val layers: List<Layer> = emptyList(),
    val assets: Map<Long, Asset> = emptyMap(),
    val nextId: Long = 1,
) {
    /** Son klibin bittiği kare. */
    val duration: Int get() = layers.maxOfOrNull { it.clips.lastOrNull()?.end ?: 0 } ?: 0

    fun layer(id: Long): Layer? = layers.firstOrNull { it.id == id }

    fun layerOf(clipId: Long): Layer? = layers.firstOrNull { layer -> layer.clips.any { it.id == clipId } }

    fun findClip(id: Long): Clip? {
        for (layer in layers) for (clip in layer.clips) if (clip.id == id) return clip
        return null
    }
}

val Content.assetId: Long?
    get() = when (this) {
        is VideoContent -> assetId
        is ImageContent -> assetId
        is AudioContent -> assetId
        is TextContent -> null
    }

val Clip.assetId: Long? get() = content.assetId

/** Dosyanın proje karesi cinsinden uzunluğu: video en yakına, ses (kuyruğu kesilmesin diye) yukarı yuvarlanır. */
fun Asset.frames(rate: FrameRate): Int {
    val exact = durationUs * rate.fps
    val frames = if (kind == AssetKind.AUDIO) (exact + 999_999) / 1_000_000 else (exact + 500_000) / 1_000_000
    return frames.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}

/** Klibin, kaynağı bitmeden alabileceği en uzun süre. */
fun Project.maxDuration(clip: Clip): Int = maxDuration(clip, clip.speedPct)

fun Project.maxDuration(clip: Clip, speedPct: Int): Int {
    if (!clip.content.timed) return Int.MAX_VALUE
    val asset = assets[clip.assetId] ?: return Int.MAX_VALUE
    val left = asset.frames(frameRate).toLong() * UNITS_PER_FRAME - clip.sourceIn
    return ((left + speedPct - 1) / speedPct).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
}
