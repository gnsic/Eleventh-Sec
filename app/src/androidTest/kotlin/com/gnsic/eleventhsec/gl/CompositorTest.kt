package com.gnsic.eleventhsec.gl

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.Content
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TextStyle
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.LayerPlan
import com.gnsic.eleventhsec.core.plan.TransitionPlan
import java.io.File
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 160×90'lık projede dört renkli görsel: sol üst kırmızı, sağ üst yeşil, sol alt mavi, sağ alt beyaz. */
@RunWith(AndroidJUnit4::class)
class CompositorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var screen: Offscreen
    private lateinit var compositor: Compositor
    private lateinit var stills: StillTextures

    private val quad = asset(1, "quad.png")
    private val rotatedQuad = asset(2, "quad_exif6.jpg")

    private fun asset(id: Long, name: String) =
        Asset(id, TestMedia.uri(name).toString(), name, AssetKind.IMAGE, width = 160, height = 90)

    private fun clip(
        content: Content = ImageContent(1),
        x: Float = 0f, y: Float = 0f, scale: Float = 1f, rotation: Float = 0f, opacity: Float = 1f,
    ) = ClipPlan(1, content, 0, x, y, scale, rotation, opacity)

    @Before
    fun setUp() {
        screen = Offscreen(160, 90)
        compositor = Compositor(context)
        stills = StillTextures(context, W, H)
    }

    @After
    fun tearDown() {
        stills.close()
        compositor.close()
        screen.close()
    }

    private fun draw(vararg plan: LayerPlan, on: Offscreen = screen): Offscreen {
        compositor.draw(plan.asList(), W, H, on.target.framebuffer, on.width, on.height) { clip ->
            val scale = clip.scale * on.width / W
            when (val content = clip.content) {
                is ImageContent -> stills.image(if (content.assetId == 1L) quad else rotatedQuad, scale)
                is TextContent -> stills.text(content, scale)
                else -> null
            }
        }
        return on.read()
    }

    @Test
    fun emptyPlanIsOpaqueBlack() {
        draw()
        assertEquals(Color.BLACK, screen.pixel(0, 0))
        assertEquals(Color.BLACK, screen.pixel(80, 45))
    }

    @Test
    fun fullFrameImageIsPixelExact() {
        draw(clip())
        for (y in 0 until 90) for (x in 0 until 160) {
            val expected = if (y < 45) (if (x < 80) Color.RED else Color.GREEN) else (if (x < 80) Color.BLUE else Color.WHITE)
            // Renk sınırındaki tek piksel dışında hiçbir piksel karışmamalı.
            screen.assertPixel(x, y, expected, 0)
        }
    }

    /** Yeniden bağlanan görsel kimliğini korur; eski dosyanın dokusu kalmamalı. */
    @Test
    fun relinkedImageReplacesTheOldOne() {
        val file = File(context.cacheDir, "mor.png")
        val purple = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        file.outputStream().use { purple.compress(Bitmap.CompressFormat.PNG, 100, it) }
        fun corner(asset: Asset): Int {
            compositor.draw(listOf(clip()), W, H, screen.target.framebuffer, 160, 90) { stills.image(asset, 1f) }
            return screen.read().pixel(10, 10)
        }
        assertEquals(Color.RED, corner(quad))
        assertEquals(Color.MAGENTA, corner(quad.copy(uri = Uri.fromFile(file).toString())))
        assertEquals("kayıp dosya", Color.BLACK, corner(quad.copy(uri = "file:///yok.png")))
        assertEquals("geri alınınca eski dosya", Color.RED, corner(quad))
    }

    @Test
    fun positionIsRightAndDown() {
        draw(clip(x = 40f, y = 20f, scale = 0.5f))
        // Görsel 80×45; merkezi (120, 65).
        screen.assertPixel(100, 50, Color.RED)
        screen.assertPixel(140, 50, Color.GREEN)
        screen.assertPixel(100, 80, Color.BLUE)
        screen.assertPixel(140, 80, Color.WHITE)
        screen.assertPixel(70, 65, Color.BLACK)
        screen.assertPixel(120, 38, Color.BLACK)
    }

    @Test
    fun positiveRotationIsClockwise() {
        draw(clip(rotation = 90f, scale = 0.5f))
        // Saat yönünde çeyrek dönüş: sol üst kırmızı sağ üste, sol alt mavi sol üste gelir.
        screen.assertPixel(90, 25, Color.RED)
        screen.assertPixel(70, 25, Color.BLUE)
        screen.assertPixel(90, 65, Color.GREEN)
        screen.assertPixel(70, 65, Color.WHITE)
    }

    @Test
    fun opacityBlendsWithLayerBelow() {
        draw(clip(), clip(opacity = 0.5f, rotation = 180f))
        // Altta kırmızı, üstte yarı saydam beyaz.
        screen.assertPixel(20, 20, Color.rgb(255, 128, 128))
        // Altta beyaz, üstte yarı saydam kırmızı.
        screen.assertPixel(140, 70, Color.rgb(255, 128, 128))
    }

    @Test
    fun lastPlanIsOnTop() {
        draw(clip(), clip(scale = 0.5f, rotation = 180f))
        screen.assertPixel(20, 20, Color.RED)
        screen.assertPixel(60, 35, Color.WHITE)
    }

    @Test
    fun exifOrientationIsApplied() {
        draw(clip(content = ImageContent(2)))
        screen.assertPixel(20, 20, Color.RED, 12)
        screen.assertPixel(140, 20, Color.GREEN, 12)
        screen.assertPixel(20, 70, Color.BLUE, 12)
        screen.assertPixel(140, 70, Color.WHITE, 12)
    }

    @Test
    fun halfPixelEdgesAreSmoothed() {
        draw(clip(x = 0.5f, scale = 0.5f))
        // Sol kenar 40,5'te: 40. pikselin yarısı kaplı.
        screen.assertPixel(40, 30, Color.rgb(128, 0, 0), 4)
        screen.assertPixel(41, 30, Color.RED)
        screen.assertPixel(39, 30, Color.BLACK)
    }

    @Test
    fun everyTransitionStartsAndEndsPure() {
        val a = clip()
        val b = clip(rotation = 180f)
        val from = draw(a).pixels()
        val to = draw(b).pixels()
        for (type in TransitionType.entries) {
            val first = draw(TransitionPlan(a, b, type, 0f)).pixels()
            val last = draw(TransitionPlan(a, b, type, 1f)).pixels()
            assertTrue("$type başta ilk klip", from.indices.all { Offscreen.distance(from[it], first[it]) <= 1 })
            assertTrue("$type sonda ikinci klip", to.indices.all { Offscreen.distance(to[it], last[it]) <= 1 })
            val middle = draw(TransitionPlan(a, b, type, 0.4f)).pixels()
            assertTrue("$type ortada değişiyor", middle.indices.any { Offscreen.distance(from[it], middle[it]) > 20 })
        }
    }

    @Test
    fun transitionLeavesOtherLayersAlone() {
        // Altta tam kare görsel, üstte küçük kliplerin geçişi: çevredeki alt katman görünmeli.
        val small = clip(scale = 0.25f)
        draw(clip(), TransitionPlan(small, small, TransitionType.PUSH_LEFT, 0.5f))
        screen.assertPixel(5, 5, Color.RED)
        screen.assertPixel(155, 85, Color.WHITE)
    }

    @Test
    fun textIsCenteredAndColored() {
        val text = TextContent("HHHH", TextStyle(size = 300, color = Color.GREEN, bold = true))
        draw(clip(content = text))
        val lit = screen.pixels().withIndex().filter { Color.green(it.value) > 128 }
        assertTrue("yazı çizildi", lit.size > 100)
        assertTrue("yalnızca yeşil", lit.all { Color.red(it.value) < 8 && Color.blue(it.value) < 8 })
        val xs = lit.map { it.index % 160 }
        val ys = lit.map { it.index / 160 }
        assertEquals("yatay orta", 79.5, (xs.min() + xs.max()) / 2.0, 2.0)
        assertEquals("dikey orta", 44.5, (ys.min() + ys.max()) / 2.0, 6.0)
    }

    @Test
    fun textLayoutIsTheSameAtEveryOutputSize() {
        // Uzun metin satırlara bölünür; dört kat büyük çıktı aynı satırları aynı yerde göstermeli.
        val text = TextContent("Kare kare kesen uzun bir başlık metni", TextStyle(size = 160))
        val small = draw(clip(content = text)).pixels()
        Offscreen(640, 360, newContext = false).use { big ->
            draw(clip(content = text), on = big)
            val reduced = IntArray(160 * 90) { i ->
                var sum = 0
                for (dy in 0 until 4) for (dx in 0 until 4) sum += Color.green(big.pixel(i % 160 * 4 + dx, i / 160 * 4 + dy))
                sum / 16
            }
            // [sol, üst, sağ, alt, ağırlık merkezi x, y]; satır düzeni değişseydi bunlar çok farklı olurdu.
            fun shape(green: (Int) -> Int): DoubleArray {
                val lit = (0 until 160 * 90).filter { green(it) > 60 }
                val weight = (0 until 160 * 90).sumOf(green).toDouble()
                return doubleArrayOf(
                    lit.minOf { it % 160 }.toDouble(), lit.minOf { it / 160 }.toDouble(),
                    lit.maxOf { it % 160 }.toDouble(), lit.maxOf { it / 160 }.toDouble(),
                    (0 until 160 * 90).sumOf { green(it) * (it % 160) } / weight,
                    (0 until 160 * 90).sumOf { green(it) * (it / 160) } / weight,
                )
            }
            assertArrayEquals(shape { reduced[it] }, shape { Color.green(small[it]) }, 1.0)
        }
    }

    private companion object {
        const val W = 160
        const val H = 90
    }
}
