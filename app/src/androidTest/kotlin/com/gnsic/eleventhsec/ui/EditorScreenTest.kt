package com.gnsic.eleventhsec.ui

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.insertText
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.ui.editor.EditorActivity
import com.gnsic.eleventhsec.ui.editor.PreviewView
import com.gnsic.eleventhsec.ui.editor.TimelineView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Düzenleyiciyi gerçek dokunuşlarla kullanır. */
@RunWith(AndroidJUnit4::class)
class EditorScreenTest {
    private val ui = Ui()
    private val store = Projects.of(ui.context).store
    private var editor: EditorActivity? = null

    private val project: Project get() = ui.main { editor!!.project }
    private val clips: List<Clip> get() = project.layers.flatMap { it.clips }
    private val selection: Selection get() = ui.main { editor!!.session.selection }

    @Before
    fun clean() {
        for (entry in store.list()) store.delete(entry.id)
    }

    @After
    fun close() = ui.close(editor)

    private fun probe(name: String) = MediaProbe.probe(ui.context, TestMedia.uri(name))!!

    private fun open(change: (Project) -> Project = { it }) {
        editor = ui.open(change(Project("ui", "Deneme", 1920, 1080, FrameRate.FPS_30)))
        ui.waitFor(ui.string(R.string.export))
    }

    private fun open(vararg pictures: String) = open { p -> p.insertMedia(pictures.map(::probe), 0, null)!!.project }

    /** [frame] karesinin [row] satırındaki yeri, çizelgenin içinde. */
    private fun spot(frame: Int, row: Int = 0, dx: Float = 0f): PointF {
        val timeline = ui.view<TimelineView>(editor!!)
        return ui.main { PointF(timeline.geometry.x(frame) + dx, timeline.geometry.top(row) + timeline.geometry.metrics.row / 2) }
    }

    /** Çizelgede [frame] karesinin [row] satırındaki ekran noktası. */
    private fun at(frame: Int, row: Int, dx: Float = 0f): PointF =
        spot(frame, row, dx).let { ui.onScreen(ui.view<TimelineView>(editor!!), it.x, it.y) }

    private fun seek(frame: Int) = ui.main { editor!!.seek(frame) }

    /** Çizelgeye yazılan bütün yazılar. */
    private fun written(): List<String> {
        val timeline = ui.view<TimelineView>(editor!!)
        val texts = ArrayList<String>()
        ui.main {
            val canvas = object : Canvas(Bitmap.createBitmap(timeline.width, timeline.height, Bitmap.Config.ARGB_8888)) {
                override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
                    texts += text
                }
            }
            timeline.draw(canvas)
        }
        return texts
    }

    @Test
    fun newProjectStartsEmptyAndTakesMedia() {
        val list = ui.instrumentation.startActivitySync(
            Intent(ui.context, ProjectListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        ui.shot("01-liste-bos")
        ui.tap(R.string.new_project)
        ui.waitFor("1080×1920")
        ui.shot("02-yeni-proje")
        ui.tap("1080×1920")
        ui.tap("60")
        editor = ui.opened<EditorActivity> { ui.tap(R.string.create) }
        assertEquals(listOf(1080, 1920, 60), project.run { listOf(width, height, frameRate.fps) })
        assertTrue("proje boş başlar", project.layers.isEmpty())
        ui.shot("03-bos-duzenleyici")

        ui.answerPicker(TestMedia.uri("n30.mp4"), TestMedia.uri("quad.png")) { ui.tap(R.string.add_visual) }
        ui.waitUntil("medya eklenmedi") { editor!!.project.layers.isNotEmpty() }
        assertEquals("seçilenler tek katmanda art arda", listOf(2), project.layers.map { it.clips.size })
        assertEquals(clips[0].end, clips[1].start)
        assertEquals(Selection.OfClip(clips[0].id), selection)
        ui.answerPicker(TestMedia.uri("beeps.m4a")) {
            ui.tap(R.string.add)
            ui.tap(R.string.add_audio)
        }
        ui.waitUntil("ses eklenmedi") { editor!!.project.layers.size == 2 }
        assertEquals(LayerKind.AUDIO, project.layers.last().kind)
        ui.shot("04-medya-eklendi")

        ui.close(editor)
        val saved = store.list().single().project!!
        assertEquals("kapanınca kaydedildi", 2, saved.layers.size)
        ui.waitUntil("liste görünmedi") { list.hasWindowFocus() }
        ui.shot("05-liste")
        ui.close(list)
    }

    @Test
    fun clipsAreCutTrimmedMovedAndRestored() {
        open { it.insertMedia(listOf(probe("n30.mp4")), 0, null)!!.project }
        val original = clips.single()
        ui.tap(at(20, 0).x, at(20, 0).y)
        assertEquals(Selection.OfClip(original.id), selection)
        assertFalse("kafa klibin başındayken bölünmez", ui.isEnabled(ui.string(R.string.split)))

        seek(40)
        ui.tap(R.string.split)
        assertEquals(listOf(0 to 40, 40 to original.end), clips.map { it.start to it.end })
        assertEquals("sağ parça seçilir", Selection.OfClip(clips[1].id), selection)
        ui.shot("10-bolundu")

        // Sağ parçanın sonunu tutamacından kısalt.
        val right = clips[1]
        seek(right.end)
        ui.drag(at(right.end, 0, dx = 12f), at(right.end - 30, 0, dx = 12f)) { ui.shot("11-kirpma") }
        assertEquals("parmağın gittiği kadar kısalır", right.duration - 30, clips[1].duration)
        val trimmed = clips[1].end

        // Basılı tutup üst satıra taşı: yeni katman açılır.
        seek(60)
        val from = at(60, 0)
        ui.drag(from, PointF(from.x + 60, from.y - 160), holdMs = 700) { ui.shot("12-tasima") }
        assertEquals("yeni katman", 2, project.layers.size)
        assertEquals("üst katmanda", right.id, project.layers[0].clips.single().id)

        ui.tap(R.string.undo)
        assertEquals("taşıma tek adım", 1, project.layers.size)
        assertEquals(trimmed, clips[1].end)
        ui.tap(R.string.undo)
        assertEquals("kırpma tek adım", right.end, clips[1].end)
        ui.tap(R.string.undo)
        assertEquals(1, clips.size)
        ui.tap(R.string.redo)
        assertEquals(2, clips.size)
    }

    /** Parmağını koyup bir an bekleyen de kırpabilmeli ve çizelgeyi kaydırabilmeli. */
    @Test
    fun draggingAfterAPauseStillTrimsAndScrubs() {
        open { it.insertMedia(listOf(probe("n30.mp4")), 0, null)!!.project }
        val clip = clips.single()
        ui.tap(at(20, 0).x, at(20, 0).y)
        seek(clip.end)
        ui.drag(at(clip.end, 0, dx = 12f), at(clip.end - 30, 0, dx = 12f), holdMs = 900)
        assertEquals("parmağın gittiği kadar kırpılır", clip.duration - 30, clips.single().duration)
        seek(0)
        val empty = at(0, 1)
        ui.drag(empty, PointF(empty.x - 300, empty.y), holdMs = 900)
        assertTrue("kaymadı: ${editor!!.frame}", ui.main { editor!!.frame } > 10)
    }

    /** Kesilecek yere gidip klibin ucunu oraya çekmek: parmağın ilk hareketi kafayı o kareden uzaklaştırmamalı. */
    @Test
    fun trimmingToThePlayheadDoesNotMoveIt() {
        open { it.insertMedia(listOf(probe("quad.png")), 0, null)!!.project }
        val clip = clips.single()
        ui.tap(at(20, 0).x, at(20, 0).y)
        seek(clip.end - 40)
        ui.drag(at(clip.end, 0, dx = 12f), at(clip.end - 39, 0, dx = 12f))
        assertEquals("kafa yerinde durur", clip.end - 40, ui.main { editor!!.frame })
        assertEquals("klip kafada biter", clip.end - 40, clips.single().end)
    }

    /** Klibe dokunup hemen ucunu çeken parmağın hareketi, çift dokunuşun parçası sanılıp yutulmamalı. */
    @Test
    fun draggingRightAfterATapStillTrims() {
        open { it.insertMedia(listOf(probe("quad.png")), 0, null)!!.project }
        val clip = clips.single()
        seek(clip.end - 40)
        val timeline = ui.view<TimelineView>(editor!!)
        // Hareketler tek seferde verilir; yavaş emülatörde araya uzun süre girip hatayı gizlemesin.
        ui.main {
            val y = timeline.geometry.top(0) + timeline.geometry.metrics.row / 2
            val start = SystemClock.uptimeMillis()
            fun send(action: Int, downAt: Long, at: Long, x: Float) {
                val event = MotionEvent.obtain(start + downAt, start + at, action, x, y, 0)
                timeline.dispatchTouchEvent(event)
                event.recycle()
            }
            val middle = timeline.geometry.x(clip.end - 20)
            send(MotionEvent.ACTION_DOWN, 0, 0, middle)
            send(MotionEvent.ACTION_UP, 0, 50, middle)
            val from = timeline.geometry.x(clip.end) + 12
            val to = timeline.geometry.x(clip.end - 30) + 12
            send(MotionEvent.ACTION_DOWN, 150, 150, from)
            for (i in 1..10) send(MotionEvent.ACTION_MOVE, 150, 150 + i * 16L, from + (to - from) * i / 10)
            send(MotionEvent.ACTION_UP, 150, 400, to)
        }
        assertEquals("parmağın gittiği kadar kırpılır", clip.end - 30, clips.single().end)
    }

    /** Görselin ve metnin süresi ucundan çekilerek uzatılır; kenarda bekleyen parmak projenin sonunda takılmamalı. */
    @Test
    fun holdingAtTheEdgeKeepsExtendingTheLastClip() {
        open { it.insertMedia(listOf(probe("quad.png")), 0, null)!!.project }
        val clip = clips.single()
        ui.tap(at(20, 0).x, at(20, 0).y)
        seek(clip.end)
        val handle = at(clip.end, 0, dx = 12f)
        val edge = ui.view<TimelineView>(editor!!).let { ui.onScreen(it, it.width - 8f, 0f).x }
        ui.drag(handle, PointF(edge, handle.y)) {
            ui.waitUntil("klip uzamayı bıraktı") { editor!!.project.duration > clip.end + 600 }
        }
        assertEquals("kafa projenin içinde", true, ui.main { editor!!.frame } in clip.end..project.duration)
        ui.tap(R.string.undo)
        assertEquals("uzatma tek adım", clip.end, clips.single().end)
    }

    /** Kenardan geri hareketi ya da bildirim paneli parmağı uygulamadan alır; bu, parmağı kaldırmak değildir. */
    @Test
    fun aTrimTheSystemInterruptsIsUndone() {
        open("quad.png")
        val before = project
        val end = clips.single().end
        val timeline = ui.view<TimelineView>(editor!!)
        ui.tap(at(20, 0).x, at(20, 0).y)
        seek(end - 10)
        val fingers = ui.Fingers(timeline)
        val edge = spot(end, dx = 12f)
        fingers.press(0, edge)
        fingers.move(0, spot(end - 40, dx = 12f))
        assertEquals("kırpma sürüyor", end - 40, clips.single().end)
        // Kenarda bekleyen parmak klibi uzatırken çizelgeyi, onunla birlikte kafayı da kaydırır.
        fingers.move(0, PointF(timeline.width - 1f, edge.y))
        ui.waitUntil("çizelge kaymadı") { editor!!.frame > end }
        fingers.cancel()
        assertEquals("klip eski halinde", before, project)
        assertEquals("kafa eski yerinde", end - 10, ui.main { editor!!.frame })
        assertFalse("geri alınacak bir şey yok", ui.main { editor!!.session.canUndo })
        ui.close(editor)
        assertEquals("dosyada yarım kırpma kalmaz", before, store.list().single().project)
    }

    @Test
    fun aPreviewDragTheSystemInterruptsIsUndone() {
        open("quad.png")
        val before = project
        ui.tap(at(20, 0).x, at(20, 0).y)
        val preview = ui.view<PreviewView>(editor!!)
        val center = ui.main { PointF(preview.width / 2f, preview.height / 2f) }
        val fingers = ui.Fingers(preview)
        fingers.press(0, center)
        fingers.move(0, PointF(center.x + 200, center.y))
        assertTrue("taşıma sürüyor", clips.single()[Property.X].value > 100)
        fingers.cancel()
        assertEquals("klip eski yerinde", before, project)
        assertFalse("geri alınacak bir şey yok", ui.main { editor!!.session.canUndo })
    }

    /** Kırpılan uç tutan parmağı izler; ötekinin değmesi de tutanın önce kalkması da onu sıçratmaz. */
    @Test
    fun anotherFingerDoesNotMoveTheTrim() {
        open("quad.png")
        val before = project
        val end = clips.single().end
        val timeline = ui.view<TimelineView>(editor!!)
        ui.tap(at(20, 0).x, at(20, 0).y)
        // Yeni parmak boştaki en küçük numarayı alır; tutan parmak sonradan ikinci sıraya düşebilir.
        for ((holding, other) in listOf(0 to 1, 1 to 0)) {
            seek(end)
            val fingers = ui.Fingers(timeline)
            fingers.press(holding, spot(end, dx = 12f))
            fingers.move(holding, spot(end - 20, dx = 12f))
            fingers.press(other, spot(end - 60))
            fingers.move(holding, spot(end - 30, dx = 12f))
            assertEquals("tutan parmağın yanında", end - 30, clips.single().end)
            fingers.lift(holding)
            assertFalse("tutan parmak kalkınca kırpma biter", ui.main { timeline.isTrimming })
            fingers.move(other, spot(end - 50))
            fingers.lift(other)
            assertEquals("bırakıldığı yerde", end - 30, clips.single().end)
            ui.tap(R.string.undo)
            assertEquals("kırpma tek adım", before, project)
        }
    }

    /** Bir el klibi tutarken öteki Sil'e basabilir; taşınacak bir şey kalmaz. */
    @Test
    fun deletingTheHeldClipEndsTheMove() {
        open { p -> p.insertText(TextContent("kalan"), 0, null).project.insertText(TextContent("tutulan"), 0, null).project }
        val held = clips.single { (it.content as TextContent).text == "tutulan" }
        val from = spot(20, project.layers.indexOfFirst { held in it.clips })
        val timeline = ui.view<TimelineView>(editor!!)
        val fingers = ui.Fingers(timeline)
        fingers.press(0, from)
        ui.waitUntil("klip tutulmadı") { editor!!.clip?.id == held.id }
        // Kenarda bekleyen parmak çizelgeyi kaydırır, klip de onunla birlikte taşınmayı sürdürür.
        fingers.move(0, PointF(timeline.width - 1f, from.y))
        assertTrue("${written()}", "tutulan" in written())
        ui.tap(R.string.delete)
        val left = project
        assertEquals("kalan", (clips.single().content as TextContent).text)
        assertFalse("silinen klip parmağın altında kaldı: ${written()}", "tutulan" in written())
        fingers.move(0, from)
        fingers.lift(0)
        assertEquals("öteki klip yerinde", left, project)
    }

    @Test
    fun scrubbingZoomingAndCutJumpsStayOnFrames() {
        open { it.insertMedia(listOf(probe("n30.mp4")), 0, null)!!.project.let { p -> p.split(p.layers[0].clips[0].id, 45)!!.project } }
        val timeline = ui.view<TimelineView>(editor!!)
        val start = at(0, 1)
        ui.drag(start, PointF(start.x - 300, start.y))
        val frame = ui.main { editor!!.frame }
        val px = ui.main { timeline.pxPerFrame }
        assertEquals("300 piksel, tam kare", (300 - 24) / px, frame.toFloat(), 6f)
        assertEquals("kafa karenin tam başında", ui.main { timeline.geometry.playheadX }, ui.main { timeline.geometry.x(frame) }, 0f)

        ui.tap(R.string.next_cut)
        if (ui.main { editor!!.frame } != 45) ui.tap(R.string.previous_cut)
        assertEquals(45, ui.main { editor!!.frame })
        ui.tap(R.string.next_frame)
        assertEquals(46, ui.main { editor!!.frame })
        ui.tap(R.string.previous_frame)
        ui.tap(R.string.previous_frame)
        assertEquals(44, ui.main { editor!!.frame })

        val center = at(44, 0)
        ui.pinch(
            PointF(center.x - 60, center.y) to PointF(center.x + 60, center.y),
            PointF(center.x - 330, center.y) to PointF(center.x + 330, center.y),
        )
        assertTrue("yakınlaştı", ui.main { timeline.pxPerFrame } > px * 3)
        assertEquals("yakınlaşırken kafa oynamaz", 44, ui.main { editor!!.frame })
        ui.shot("20-yakin")
    }

    @Test
    fun textIsTypedStyledAndAnimated() {
        open()
        ui.tap(R.string.add_text)
        ui.waitFor(ui.string(R.string.text_size))
        ui.shot("30-metin-klavye")
        ui.type("Merhaba")
        ui.waitUntil("metin yazılmadı") { (editor!!.clip!!.content as TextContent).text == "Merhaba" }
        ui.shot("30b-metin-yazildi")
        ui.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        ui.waitUntil("klavye kapanmadı") { ui.child(editor!!.window.decorView, TimelineView::class.java)!!.height > 0 }
        ui.scrollAndTap(R.string.font_serif)
        assertTrue((clips.single().content as TextContent).style.font == com.gnsic.eleventhsec.core.model.TextFont.SERIF)
        assertEquals("yazı kaybolmadı", "Merhaba", (clips.single().content as TextContent).text)
        ui.shot("31-metin-paneli")

        ui.tap(R.string.panel_transform)
        ui.waitFor(ui.string(R.string.scale))
        ui.shot("32-donusum")

        // Önizlemede sürükle ve iki parmakla büyüt.
        val preview = ui.view<PreviewView>(editor!!)
        val center = ui.onScreen(preview, ui.main { preview.width / 2f }, ui.main { preview.height / 2f })
        ui.drag(center, PointF(center.x + 200, center.y - 100))
        val moved = clips.single()
        assertTrue("taşındı: ${moved[Property.X].value}", moved[Property.X].value > 200 && moved[Property.Y].value < -80)
        ui.pinch(
            PointF(center.x - 80, center.y) to PointF(center.x + 80, center.y),
            PointF(center.x - 200, center.y) to PointF(center.x + 200, center.y),
        )
        assertTrue("büyüdü: ${clips.single()[Property.SCALE].value}", clips.single()[Property.SCALE].value > 1.8f)
        assertEquals("istemsiz dönmedi", 0f, clips.single()[Property.ROTATION].value, 0f)
        ui.shot("33-onizlemede-tasindi")
        ui.tap(R.string.undo)
        ui.tap(R.string.undo)
        assertEquals(0f, clips.single()[Property.X].value, 0f)
    }

    @Test
    fun transitionIsPickedAndPlayedOnce() {
        open { p ->
            val first = p.insertMedia(listOf(probe("n30.mp4"), probe("quad.png")), 0, null)!!
            first.project.insertMedia(listOf(probe("beeps.m4a")), 0, null)!!.project
                .insertText(TextContent("Başlık"), 10, null).project
        }
        val image = clips.first { it.content is com.gnsic.eleventhsec.core.model.ImageContent }
        val row = project.layers.indexOfFirst { image in it.clips }
        seek(image.start)
        val marker = at(image.start, row)
        // Parmağını hemen kaldırmayanın dokunuşu da sayılır.
        ui.drag(marker, marker, holdMs = 700, steps = 0)
        assertEquals(Selection.OfCut(image.id), selection)
        ui.waitFor(ui.string(R.string.transition_crossfade))
        ui.shot("40-gecis-paneli")
        ui.tap(R.string.transition_crossfade)
        assertEquals(TransitionType.CROSSFADE, project.findClip(image.id)!!.transitionIn!!.type)
        assertEquals(15, project.findClip(image.id)!!.transitionIn!!.duration)
        ui.waitUntil("geçiş oynayıp kesmeye dönmedi", 30_000) { editor!!.frame == image.start && ui.child(editor!!.window.decorView, PreviewView::class.java) != null }
        ui.shot("41-gecis-secildi")
        ui.instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        assertEquals("geri tuşu önce seçimi kaldırır", Selection.None, selection)
        assertFalse(ui.main { editor!!.isFinishing })
    }

    /** Geçiş kliplerden uzun olamaz. Parmak üstündeyken geri itilmeyen sürgü, bırakılınca gerçek süreyi göstermeli. */
    @Test
    fun theSliderReturnsToTheLimitedValue() {
        open { p ->
            val two = p.insertMedia(listOf(probe("quad.png"), probe("quad.png")), 0, null)!!.project
            two.copy(layers = two.layers.map { l -> l.copy(clips = l.clips.mapIndexed { i, clip -> clip.copy(start = i * 10, duration = 10) }) })
        }
        val second = clips[1].id
        ui.main { editor!!.session.select(Selection.OfCut(second)) }
        ui.tap(R.string.transition_crossfade)
        // Seçilen geçiş bir kez oynar; oynarken panel yenilenmediği için bu durum ancak dururken denenir.
        ui.main { editor!!.pause() }
        ui.waitFor(ui.string(R.string.play))
        val slider = ui.view<SeekBar>(editor!!)
        ui.drag(ui.onScreen(slider, slider.width / 3f, slider.height / 2f), ui.onScreen(slider, slider.width - 1f, slider.height / 2f))
        assertEquals("10'ar karelik iki klip", 20, project.findClip(second)!!.transitionIn!!.duration)
        assertEquals("1 ile 60 kare arasında 20'nin yeri, binde", 322, ui.main { slider.progress })
    }

    /** Oynarken paneller yenilenmez; bırakılan sürgü ve yanındaki sayı yine de yeni değeri göstermeli. */
    @Test
    fun theSliderShowsItsNewValueWhilePlaying() {
        open("beeps.m4a")
        ui.tap(at(20, 0).x, at(20, 0).y)
        ui.tap(R.string.panel_volume)
        ui.tap(R.string.play)
        ui.waitFor(ui.string(R.string.pause))
        val slider = ui.view<SeekBar>(editor!!)
        ui.drag(ui.onScreen(slider, slider.width / 2f, slider.height / 2f), ui.onScreen(slider, 1f, slider.height / 2f))
        assertEquals("ses kapandı", 0f, clips.single()[Property.VOLUME].value, 0f)
        assertEquals("sürgü en solda", 0, ui.main { slider.progress })
        assertTrue("sayı eski değerde kaldı", ui.isShown(ui.string(R.string.percent, "0")))
    }

    /** Kilitli katmanda geçiş değişmez; hiçbir şey yapmayan panel yerine, klipte olduğu gibi kilidi açmak önerilir. */
    @Test
    fun aCutOnALockedLayerOffersToUnlockIt() {
        open { p ->
            val two = p.insertMedia(listOf(probe("quad.png"), probe("quad.png")), 0, null)!!.project
            two.updateLayer(two.layers.single().id) { it.copy(locked = true) }
        }
        val second = clips[1]
        seek(second.start)
        ui.tap(at(second.start, 0).x, at(second.start, 0).y)
        assertEquals(Selection.OfCut(second.id), selection)
        ui.waitFor(ui.string(R.string.unlock_layer))
        assertFalse("geçiş paneli kapalı", ui.isShown(ui.string(R.string.transition_crossfade)))
        ui.tap(R.string.unlock_layer)
        ui.waitFor(ui.string(R.string.transition_crossfade))
        ui.tap(R.string.undo)
        ui.waitFor(ui.string(R.string.unlock_layer))
        assertEquals("kesme seçili kalır", Selection.OfCut(second.id), selection)
    }

    @Test
    fun landscapeKeepsEverythingUsable() {
        open { p ->
            p.insertMedia(listOf(probe("n30.mp4"), probe("quad.png")), 0, null)!!.project
                .insertText(TextContent("Başlık"), 10, null).project
        }
        ui.tap(at(20, 1).x, at(20, 1).y)
        seek(30)
        ui.shot("50-dikey")
        ui.main { editor!!.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        ui.waitUntil("dönmedi") { editor!!.window.decorView.let { it.width > it.height } }
        ui.waitFor(ui.string(R.string.split))
        ui.shot("51-yatay")
        ui.tap(R.string.panel_speed)
        ui.tap(ui.string(R.string.percent, "200"))
        assertEquals(200, project.findClip((selection as Selection.OfClip).id)!!.speedPct)
        ui.shot("52-yatay-hiz")
        assertEquals("kare korunur", 30, ui.main { editor!!.frame })
    }

    @Test
    fun backClosesThePanelThenTheSelectionThenTheEditor() {
        open { it.insertMedia(listOf(probe("n30.mp4")), 0, null)!!.project }
        val clip = Selection.OfClip(clips.single().id)
        ui.tap(at(20, 0).x, at(20, 0).y)
        ui.tap(R.string.panel_speed)
        ui.waitFor(ui.string(R.string.percent, "200"))
        ui.back()
        ui.waitFor(ui.string(R.string.split))
        assertEquals("panel kapanınca klip seçili kalmalı", clip, selection)
        ui.back()
        assertEquals(Selection.None, selection)
        assertFalse(ui.main { editor!!.isFinishing })
        ui.back()
        ui.waitUntil("düzenleyici kapanmadı") { editor!!.isDestroyed }
    }

    /** Oynatıp doğru anda "Böl"e basmak en doğal kesme yoludur; oynatma klibin başından başlasa da çalışmalı. */
    @Test
    fun clipsAreSplitWhilePlaying() {
        open { it.insertMedia(listOf(probe("n30.mp4")), 0, null)!!.project }
        ui.tap(at(20, 0).x, at(20, 0).y)
        assertFalse(ui.isEnabled(ui.string(R.string.split)))
        ui.tap(R.string.play)
        ui.waitUntil("oynamadı") { editor!!.frame > 3 }
        ui.waitUntil("oynarken bölünemiyor") { ui.isEnabled(ui.string(R.string.split)) }
        ui.tap(R.string.split)
        ui.waitUntil("bölünmedi") { editor!!.project.layers.single().clips.size == 2 }
        val cut = clips[1].start
        assertTrue("kesme: $cut", cut in 4 until 240)
        assertEquals("parçalar bitişik ve tam karede", cut, clips[0].end)
        assertTrue("oynatma sürmeli", ui.isShown(ui.string(R.string.pause)))
        ui.tap(R.string.pause)
    }

    /** Sonuna savrularak varılamayacak uzunlukta bir çizelgeyi savurur ve gerçekten kaymaya başlamasını bekler. */
    private fun fling() {
        open { p ->
            val long = p.insertMedia(listOf(probe("quad.png")), 0, null)!!.project
            long.copy(layers = long.layers.map { l -> l.copy(clips = l.clips.map { it.copy(duration = 30_000) }) })
        }
        seek(20)
        val timeline = ui.view<TimelineView>(editor!!)
        val from = ui.main {
            val y = timeline.height * 0.8f
            val down = SystemClock.uptimeMillis() - 60
            fun send(action: Int, x: Float, after: Long) {
                val event = MotionEvent.obtain(down, down + after, action, timeline.width * x, y, 0)
                timeline.dispatchTouchEvent(event)
                event.recycle()
            }
            send(MotionEvent.ACTION_DOWN, 0.9f, 0)
            for (i in 1..5) send(MotionEvent.ACTION_MOVE, 0.9f - 0.06f * i, i * 10L)
            send(MotionEvent.ACTION_UP, 0.6f, 55)
            editor!!.frame
        }
        ui.waitUntil("çizelge savrulmadı") { editor!!.frame > from }
    }

    @Test
    fun playingStopsTheTimelineFromCoasting() {
        fling()
        val from = ui.main {
            editor!!.onPlayPause()
            editor!!.frame
        }
        SystemClock.sleep(1_500)
        assertTrue("oynatma kendiliğinden durdu", ui.isShown(ui.string(R.string.pause)))
        ui.waitUntil("oynamadı") { editor!!.frame > from }
        ui.tap(R.string.pause)
    }

    @Test
    fun jumpingStopsTheTimelineFromCoasting() {
        fling()
        seek(0)
        SystemClock.sleep(1_000)
        assertEquals(0, ui.main { editor!!.frame })
    }

    @Test
    fun unreadableProjectClosesInsteadOfCrashing() {
        val file = File(ui.context.filesDir, "projects/bozuk.json").apply {
            parentFile!!.mkdirs()
            writeText("{ bozuk")
        }
        try {
            val activity = ui.opened<EditorActivity> {
                ui.context.startActivity(EditorActivity.intent(ui.context, "bozuk").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            ui.waitUntil("kapanmadı") { activity.isDestroyed }
        } finally {
            file.delete()
        }
    }

    private fun openWithLostImage() = open { p ->
        val whole = p.insertMedia(listOf(probe("quad.png")), 0, null)!!.project
        whole.copy(assets = whole.assets.mapValues { it.value.copy(uri = "file:///yok.png") })
    }

    @Test
    fun lostMediaIsRelinkedAndUndoLosesItAgain() {
        openWithLostImage()
        ui.waitUntil("kayıp dosya fark edilmedi") { editor!!.missing.isNotEmpty() }
        ui.tap(at(20, 0).x, at(20, 0).y)
        ui.shot("70-kayip")
        val lost = "${ui.string(R.string.media_missing)}: quad.png"
        assertTrue("${written()}", lost in written())
        ui.answerPicker(TestMedia.uri("quad_exif6.jpg")) { ui.tap(R.string.relink) }
        ui.waitUntil("bağlanmadı") { editor!!.missing.isEmpty() }
        ui.shot("71-baglandi")
        assertTrue("yeni dosyanın adı yazmalı: ${written()}", "quad_exif6.jpg" in written())
        ui.tap(R.string.undo)
        ui.waitUntil("geri alınca dosya yine kayıp olmalı") { editor!!.missing.isNotEmpty() }
        assertTrue("${written()}", lost in written())
    }

    /** Erişim izni düşen dosya yeniden seçilince adresi aynıdır: proje değişmez ama klip artık kayıp değildir. */
    @Test
    fun choosingTheSameFileAgainRestoresIt() {
        val file = File(ui.context.cacheDir, "izni-dusen.png")
        try {
            TestMedia.file("quad.png").copyTo(file, overwrite = true)
            val asset = MediaProbe.probe(ui.context, Uri.fromFile(file))!!
            file.delete()
            open { it.insertMedia(listOf(asset), 0, null)!!.project }
            ui.waitUntil("kayıp dosya fark edilmedi") { editor!!.missing.isNotEmpty() }
            ui.tap(at(20, 0).x, at(20, 0).y)
            TestMedia.file("quad.png").copyTo(file)
            ui.answerPicker(Uri.fromFile(file)) { ui.tap(R.string.relink) }
            ui.waitUntil("dosya hâlâ kayıp görünüyor") { editor!!.missing.isEmpty() }
        } finally {
            file.delete()
        }
    }

    /** Listede son değişen üsttedir; açılıp yalnızca bakılan proje öne geçmemeli. */
    @Test
    fun lookingAroundDoesNotRewriteTheProject() {
        open("quad.png")
        val old = 1_600_000_000_000
        assertTrue(File(ui.context.filesDir, "projects/${project.id}.json").setLastModified(old))
        ui.tap(at(20, 0).x, at(20, 0).y)
        assertEquals(Selection.OfClip(clips.single().id), selection)
        ui.close(editor)
        assertEquals("dosyanın tarihi", old, store.list().single().modified)
    }

    /** Dosyalar yoklanırken ekrandan çıkılabilir; geç gelen sonuç kapanmış motora dokunmamalı. */
    @Test
    fun resultsArrivingAfterClosingAreIgnored() {
        val io = Projects.of(ui.context).io
        val gate = CountDownLatch(1)
        io.execute { gate.await(30, TimeUnit.SECONDS) }
        try {
            openWithLostImage()
            ui.close(editor)
        } finally {
            gate.countDown()
        }
        io.submit {}.get(10, TimeUnit.SECONDS)
        assertEquals(emptySet<Long>(), ui.main { editor!!.missing })
    }

    /** Yazının tamamı silinebilir; klip görünmez ama seçilip düzenlenebilir kalır. */
    @Test
    fun emptiedTextCanStillBeEdited() {
        open { it.insertText(TextContent(""), 0, null).project }
        ui.tap(at(20, 0).x, at(20, 0).y)
        assertEquals(Selection.OfClip(clips.single().id), selection)
        assertTrue("adsız kalmamalı: ${written()}", ui.string(R.string.panel_text) in written())
        ui.shot("72-bos-metin")
        ui.tap(R.string.panel_text)
        ui.tap(R.string.text_hint)
        ui.type("A")
        ui.waitUntil("metin yazılmadı") { (editor!!.clip!!.content as TextContent).text == "A" }
    }
}
