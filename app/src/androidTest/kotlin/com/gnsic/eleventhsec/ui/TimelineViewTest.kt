package com.gnsic.eleventhsec.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View.MeasureSpec
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.ImageContent
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.core.ui.Drop
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.ui.editor.TimelineView
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Çizelgenin çizdiği; görünüm ekrana bağlanmadan, istenen boyutta çizdirilir. */
@RunWith(AndroidJUnit4::class)
class TimelineViewTest {
    private val ui = Ui()
    private val context = ui.context
    private val stored = File(context.cacheDir, "timeline")
    private val copies = File(context.cacheDir, "kopyalar")
    private val picture: Asset = MediaProbe.probe(context, TestMedia.uri("quad.png"))!!
    private var view: TimelineView? = null

    @Before
    @After
    fun clean() {
        view?.let { ui.main { it.media.close() } }
        stored.deleteRecursively()
        copies.deleteRecursively()
    }

    private object Ignore : TimelineView.Listener {
        override fun onTouch() = Unit
        override fun onScrub(frame: Int) = Unit
        override fun onSelect(selection: Selection) = Unit
        override fun onDrag(change: (Project) -> Project) = Unit
        override fun onPeek(frame: Int) = Unit
        override fun onDragEnd(frame: Int) = Unit
        override fun onDragCancel(frame: Int) = Unit
        override fun onMove(clipId: Long, drop: Drop, start: Int) = Unit
    }

    /** Her satırda [columns] bitişik görsel; her klibin dosyası ayrıdır. Klipler birer saniyedir. */
    private fun pictures(rows: Int, columns: Int, asset: (Int) -> Asset): Project {
        val assets = List(rows * columns) { asset(it).copy(id = it + 1L) }
        val layers = List(rows) { row ->
            val clips = List(columns) { Clip(10_000L + row * columns + it, it * 30, 30, ImageContent(row * columns + it + 1L)) }
            Layer(20_000L + row, LayerKind.VISUAL, clips = clips)
        }
        return Project("cizelge", "Çizelge", 320, 180, FrameRate.FPS_30, layers, assets.associateBy { it.id }, 30_000)
    }

    private fun create(project: Project, width: Int, height: Int): TimelineView = ui.main {
        TimelineView(context, project, Ignore).also {
            it.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            it.layout(0, 0, width, height)
            view = it
        }
    }

    private fun draw(view: TimelineView): Bitmap = ui.main {
        Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(Canvas(it)) }
    }

    @Test
    fun clipsTooNarrowToRecognizeNeedNoThumbnails() {
        copies.mkdirs()
        val project = pictures(1, 60) { n ->
            val file = File(copies, "$n.png")
            TestMedia.file("quad.png").copyTo(file, overwrite = true)
            picture.copy(uri = "file://${file.path}")
        }
        val view = create(project, 1080, 600)
        ui.main { view.pxPerFrame = 0f }
        repeat(8) {
            draw(view)
            SystemClock.sleep(250)
        }
        assertEquals("dar klipler için üretilen küçük resim", 0, stored.walk().count { it.extension == "jpg" })
        ui.main { view.pxPerFrame = 10f }
        ui.waitUntil("geniş kliplerin küçük resmi üretilmedi") {
            view.draw(Canvas(Bitmap.createBitmap(1080, 600, Bitmap.Config.ARGB_8888)))
            stored.walk().count { it.extension == "jpg" } >= 2
        }
    }

    /** Ekrana sığanlar önbelleğe sığmazsa biri üretilirken öteki atılır; uygulama boştayken de durmadan çalışır. */
    @Test
    fun everyClipOnABigScreenShowsItsPicture() {
        val rows = 16
        val width = 2400
        val view = create(pictures(rows, 64) { picture }, width, 2000)
        ui.main {
            view.pxPerFrame = view.geometry.metrics.touch * 0.6f / 30
            view.moveTo(32 * 30)
        }
        val geometry = view.geometry
        val columns = (0 until 64).filter { geometry.x(it * 30) > geometry.metrics.header && geometry.x(it * 30 + 30) < width }
        val end = SystemClock.uptimeMillis() + 90_000
        var empty = -1
        while (empty != 0 && SystemClock.uptimeMillis() < end) {
            val shown = draw(view)
            empty = 0
            for (row in 0 until rows) for (column in columns) {
                val x = geometry.x(column * 30 + 15).toInt()
                val y = (geometry.top(row) + geometry.metrics.row * 0.75f).toInt()
                if (y < shown.height && shown.getPixel(x, y) == PLAIN) empty++
            }
            SystemClock.sleep(300)
        }
        assertEquals("${rows * columns.size} klipten resmi görünmeyen", 0, empty)
    }

    @Test
    fun thumbnailsAreShownEvenIfTheyCannotBeStored() {
        // Klasörün yerinde bir dosya varken içine yazılamaz; dolu disk de böyle davranır.
        stored.writeBytes(ByteArray(1))
        val view = create(pictures(1, 3) { picture }, 1080, 600)
        val x = view.geometry.x(15).toInt()
        val y = (view.geometry.top(0) + view.geometry.metrics.row * 0.75f).toInt()
        ui.waitUntil("küçük resim görünmüyor", 10_000) {
            val shown = Bitmap.createBitmap(1080, 600, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(shown))
            shown.getPixel(x, y) != PLAIN
        }
    }

    private companion object {
        /** Küçük resmi olmayan görsel klibin düz rengi. */
        const val PLAIN = 0xFF2F5A4A.toInt()
    }
}
