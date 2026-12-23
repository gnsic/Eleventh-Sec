package com.gnsic.eleventhsec.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLUtils
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.plan.fitted
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlin.math.ceil
import kotlin.math.log2
import kotlin.math.pow

/**
 * Görsel ve metin dokuları. Ekranda görünen boyuta yetecek en küçük çözünürlük yüklenir.
 * [loader] verilirse görseller arka planda çözülür, hazır olunca [onLoaded] çağrılır; verilmezse
 * (dışa aktarma) çağrı bitene kadar beklenir. GL iş parçacığı dışında kullanılamaz.
 */
class StillTextures(
    private val context: Context,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    private val loader: Executor? = null,
    private val onLoaded: () -> Unit = {},
) : AutoCloseable {
    /** [detail]: görselde küçültme böleni, metinde çizim ölçeği. */
    private class Still(val image: GlImage, val bytes: Int, val detail: Float, var usedAt: Long)

    private class Loaded(val asset: Asset, val divisor: Int, val bitmap: Bitmap?)

    /** Anahtar görselde [Asset], metinde [TextContent]. Yeniden bağlanan görsel kimliğini korur ama dosyası değişir. */
    private val stills = HashMap<Any, Still>()
    private val loading = HashSet<Asset>()
    private val missing = HashSet<Asset>()
    private val loaded = ConcurrentLinkedQueue<Loaded>()
    private var clock = 0L

    /** Açılamayan görseller. */
    val broken: Set<Asset> get() = missing

    @Volatile
    private var closed = false

    /** [scale]: bir proje pikselinin çıktıda kapladığı piksel. Görsel yoksa ya da henüz yüklenmediyse null. */
    fun image(asset: Asset, scale: Float): GlImage? {
        collect()
        if (asset in missing) return null
        val divisor = divisor(asset, asset.fitted(canvasWidth, canvasHeight).width * scale)
        val still = stills[asset]
        if (still == null || still.detail > divisor) {
            if (loader == null) {
                store(Loaded(asset, divisor, decode(asset, divisor)))
            } else if (loading.add(asset)) {
                loader.execute {
                    if (!closed) loaded += Loaded(asset, divisor, decode(asset, divisor))
                    if (!closed) onLoaded()
                }
            }
        }
        return stills[asset]?.touch()
    }

    fun text(content: TextContent, scale: Float): GlImage? {
        if (content.text.isBlank()) return null
        // Ölçek canlandırılırken her karede yeniden çizmemek için √2 katlarına yuvarlanır.
        val detail = 2f.pow(ceil(log2(scale.coerceIn(0.02f, 64f)) * 2) / 2)
        val still = stills[content]
        if (still == null || still.detail < detail || still.detail > detail * 3) {
            val block = TextBlock(content, canvasWidth, canvasHeight)
            put(content, block.bitmap(detail), block.width, block.height, detail)
        }
        return stills[content]?.touch()
    }

    /** Bir kare çizildikten sonra çağrılır; bellek sınırı aşıldıysa en eski dokuları bırakır. */
    fun endFrame() {
        clock++
        var total = stills.values.sumOf { it.bytes.toLong() }
        while (total > BUDGET) {
            val (key, oldest) = stills.entries.filter { it.value.usedAt < clock - 1 }.minByOrNull { it.value.usedAt } ?: return
            Gl.deleteTexture(oldest.image.texture)
            stills.remove(key)
            total -= oldest.bytes
        }
    }

    /** Yerinden kaldırılmış bir dosya yeniden bağlandığında tekrar denenmesini sağlar. */
    fun forgetMissing() = missing.clear()

    private fun Still.touch(): GlImage {
        usedAt = clock
        return image
    }

    private fun collect() {
        while (true) store(loaded.poll() ?: return)
    }

    private fun store(result: Loaded) {
        loading -= result.asset
        val bitmap = result.bitmap
        if (bitmap == null) {
            missing += result.asset
            return
        }
        val size = result.asset.fitted(canvasWidth, canvasHeight)
        put(result.asset, bitmap, size.width, size.height, result.divisor.toFloat())
    }

    private fun put(key: Any, bitmap: Bitmap, width: Float, height: Float, detail: Float) {
        stills.remove(key)?.let { Gl.deleteTexture(it.image.texture) }
        val texture = Gl.texture(minFilter = GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        Gl.check("texImage2D ${bitmap.width}×${bitmap.height}")
        val image = GlImage(texture, false, width, height, bitmap.width.toFloat(), Gl.FLIPPED)
        stills[key] = Still(image, bitmap.width * bitmap.height * 16 / 3, detail, clock)
        bitmap.recycle()
    }

    private fun decode(asset: Asset, divisor: Int): Bitmap? = try {
        val source = ImageDecoder.createSource(context.contentResolver, Uri.parse(asset.uri))
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            if (divisor > 1) decoder.setTargetSampleSize(divisor)
        }
        if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
    } catch (_: Exception) {
        // Dosyayı veren uygulama her türlü hatayı fırlatabilir; hepsi "açılamıyor" demektir.
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    override fun close() {
        closed = true
        stills.values.forEach { Gl.deleteTexture(it.image.texture) }
        stills.clear()
        loaded.clear()
    }

    private companion object {
        const val BUDGET = 160L shl 20
        const val MAX_TEXTURE = 4096

        /** [needed] piksellik genişliğe yeten en büyük ikinin kuvveti bölen. */
        fun divisor(asset: Asset, needed: Float): Int {
            var divisor = 1
            while (maxOf(asset.width, asset.height) / divisor > MAX_TEXTURE) divisor *= 2
            while (asset.width / (divisor * 2) >= needed) divisor *= 2
            return divisor
        }
    }
}
