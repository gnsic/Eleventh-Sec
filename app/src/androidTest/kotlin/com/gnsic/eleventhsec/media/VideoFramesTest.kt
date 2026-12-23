package com.gnsic.eleventhsec.media

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.Breakage
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.relink
import com.gnsic.eleventhsec.core.edit.rippleDelete
import com.gnsic.eleventhsec.core.edit.setSpeed
import com.gnsic.eleventhsec.core.edit.setTransition
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TransitionType
import com.gnsic.eleventhsec.core.plan.ClipPlan
import com.gnsic.eleventhsec.core.plan.FramePlanner
import com.gnsic.eleventhsec.core.plan.clips
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.gl.Compositor
import com.gnsic.eleventhsec.gl.Offscreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoFramesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var screen: Offscreen
    private lateinit var compositor: Compositor
    private lateinit var frames: VideoFrames

    @Before
    fun setUp() {
        screen = Offscreen(320, 180)
        compositor = Compositor(context)
        frames = VideoFrames(context, compositor, realtime = false, cacheBytes = 16L shl 20)
    }

    @After
    fun tearDown() {
        frames.close()
        compositor.close()
        screen.close()
    }

    private fun project(vararg names: String, rate: FrameRate = FrameRate.FPS_30): Project =
        Project("p", "Test", 320, 180, rate).insertMedia(names.map { MediaProbe.probe(context, TestMedia.uri(it))!! }, 0, null)!!.project

    private val Project.all: List<Clip> get() = layers.flatMap { it.clips }

    /** [frame] karesindeki her video klibinin gösterdiği kaynak kare numarası. */
    private fun numbers(project: Project, frame: Int, browsing: Boolean = false): Map<Long, Int> {
        val plan = FramePlanner.plan(project, frame)
        val shot = frames.request(project, plan, 1f, browsing)
        assertTrue("kare $frame gelmedi", frames.await(shot, 20_000))
        val out = HashMap<Long, Int>()
        for (layer in plan) for (clip in layer.clips) {
            val whole: ClipPlan = clip.copy(x = 0f, y = 0f, scale = 1f, rotation = 0f, opacity = 1f)
            compositor.draw(listOf(whole), 320, 180, screen.target.framebuffer, 320, 180) { frames.image(shot, it) }
            out[clip.clipId] = screen.read().frameNumber()
        }
        return out
    }

    /** Oynatma gibi: sırayla, yaklaşan klipleri önceden hazırlayarak. */
    private fun play(project: Project, range: IntRange): List<Collection<Int>> = range.map { frame ->
        frames.anticipate(project, frame, 30)
        numbers(project, frame).toSortedMap().values
    }

    /** Galeride kırpılan videoda, başlangıçtan önceki anahtar kare ve devamı dosyada gizli durur. */
    @Test
    fun trimmedVideoStartsWhereItWasTrimmed() {
        val p = project("trimmed.mp4")
        for (frame in listOf(0, 1, 2, 14, 15, 80, 3, 0)) assertEquals("kare $frame", listOf(45 + frame), numbers(p, frame).values.toList())
    }

    /** Telefon kayıtlarında görüntü sesten sonra başlayabilir; aradaki boşluk kare kaymasına dönüşmemeli. */
    @Test
    fun videoStartingLateStaysInPlace() {
        val p = project("late.mp4")
        for (frame in listOf(0, 3, 4, 10, 40, 62)) assertEquals("kare $frame", listOf(maxOf(frame - 3, 0)), numbers(p, frame).values.toList())
    }

    @Test
    fun continuousSplitKeepsOneDecoder() {
        val base = project("n30.mp4")
        val cut = base.split(base.all.single().id, 10)!!.project
        assertEquals((5..15).map { listOf(it) }, play(cut, 5..15).map { it.toList() })
        assertEquals(1, frames.stats.decoders)
        assertEquals(1, frames.stats.coldStarts)
    }

    @Test
    fun jumpCutIsReadyBeforeTheCut() {
        val base = project("n30.mp4")
        val a = base.split(base.all.single().id, 10)!!.project
        val b = a.split(a.all[1].id, 130)!!.project
        val jump = b.rippleDelete(b.all[1].id)
        val expected = (5..9).toList() + (130..135)
        assertEquals(expected.map { listOf(it) }, play(jump, 5..15).map { it.toList() })
        assertEquals("yalnızca ilk kare soğuk başladı", 1, frames.stats.coldStarts)
        assertEquals(2, frames.stats.decoders)
    }

    @Test
    fun transitionShowsBothClipsAtTheirOwnFrames() {
        val base = project("n30.mp4", "n60.mp4").let { it.trimStart(it.all[1].id, 260) }
        val p = base.copy(layers = base.layers.map { l -> l.copy(clips = listOf(l.clips[0].copy(duration = 60), l.clips[1].copy(start = 60))) })
            .setTransition(base.all[1].id, TransitionType.CROSSFADE, 6)
        val shown = play(p, 55..65).map { it.toList() }
        // 60 fps kaynakta her proje karesi iki kaynak karesi ilerler; ikinci klip 20. kareden başlıyor.
        val expected = (55..56).map { listOf(it) } + (57..62).map { listOf(it, 40 + (it - 60) * 2) } + (63..65).map { listOf(40 + (it - 60) * 2) }
        assertEquals(expected, shown)
        assertEquals(1, frames.stats.coldStarts)
    }

    @Test
    fun sameFileOnTwoLayersUsesSeparatePositions() {
        val base = project("n30.mp4")
        val asset = base.assets.values.single()
        val p = base.insertMedia(listOf(asset), 30, null)!!.project
        for (frame in 40..44) assertEquals(listOf(frame - 30, frame), numbers(p, frame).values.sorted())
        assertEquals(2, frames.stats.decoders)
    }

    @Test
    fun identicalSourcePositionsShareOneDecoder() {
        val base = project("n30.mp4")
        val p = base.insertMedia(listOf(base.assets.values.single()), 0, null)!!.project
        for (frame in 40..42) assertEquals(listOf(frame, frame), numbers(p, frame).values.toList())
        assertEquals(1, frames.stats.decoders)
    }

    @Test
    fun steppingBackwardComesFromTheCache() {
        val p = project("n30.mp4")
        for (frame in 100 downTo 80) assertEquals(listOf(frame), numbers(p, frame, browsing = true).values.toList())
        assertTrue("çözücüye giden istek: ${frames.stats.decodes}", frames.stats.decodes <= 4)
        assertTrue("önbellekten: ${frames.stats.cacheHits}", frames.stats.cacheHits >= 17)
    }

    /** Önbellek doluyken yer açmak için, o anda gösterilen kare atılmamalı. */
    @Test
    fun steppingWithManyLayersShowsTheRightFrames() {
        val base = project("n30.mp4")
        val asset = base.assets.values.single()
        val p = base.insertMedia(listOf(asset), 30, null)!!.project.insertMedia(listOf(asset), 60, null)!!.project
        frames.cacheBytes = 20L * 320 * 180 * 4
        var frame = 200
        for (step in listOf(-1, -1, -5, 2, -7, 3, -8, -2, 1, -6, -3, 2, -8, -1, -4, 3, -7, -7, 1, -2, -8, 2, -5, -1)) {
            frame += step
            assertEquals("kare $frame", listOf(frame - 60, frame - 30, frame), numbers(p, frame, browsing = true).values.sorted())
        }
    }

    @Test
    fun cacheIsNotUsedWhenItWouldLookBlurry() {
        val p = project("n30.mp4")
        val plan = FramePlanner.plan(p, 50)
        val small = frames.request(p, plan, 0.25f, browsing = true)
        assertTrue(frames.await(small, 20_000))
        frames.await(frames.request(p, FramePlanner.plan(p, 51), 0.25f, browsing = true), 20_000)
        val again = frames.request(p, plan, 0.25f, browsing = true)
        assertTrue(frames.await(again, 20_000))
        assertEquals("küçük önizlemede önbellek yeter", 80f, frames.image(again, plan.single().clips.single())!!.texels, 0f)
        val big = frames.request(p, plan, 1f, browsing = true)
        assertTrue(frames.await(big, 20_000))
        assertEquals("büyük önizlemede özgün çözünürlük gerekir", 320f, frames.image(big, plan.single().clips.single())!!.texels, 0f)
    }

    @Test
    fun speedSelectsTheRightFrames() {
        val base = project("n30.mp4")
        val id = base.all.single().id
        val fast = base.setSpeed(id, 400)
        assertEquals((0..5).map { it * 4 }, (0..5).map { numbers(fast, it).values.single() })
        val slow = base.setSpeed(id, 25)
        assertEquals((8..16).map { it / 4 }, (8..16).map { numbers(slow, it).values.single() })
    }

    @Test
    fun lowRateSourceRepeatsWithoutNewRequests() {
        val p = project("n24.mp4", rate = FrameRate.FPS_60)
        val shown = (0..10).map { numbers(p, it).values.single() }
        assertEquals((0..10).map { it * 24 / 60 }, shown)
        assertTrue("istek: ${frames.stats.decodes}", frames.stats.decodes <= 5)
    }

    /** Dışa aktarma, gösterilmeden geçilen karelerden işin sürdüğünü anlar. Bu dosyada tek anahtar kare var. */
    @Test
    fun framesDecodedOnTheWayCountAsProgress() {
        numbers(project("n2997.mp4"), 100)
        assertTrue("çözülen: ${frames.progress}", frames.progress >= 100)
    }

    @Test
    fun idleDecodersAreClosed() {
        val p = project("n30.mp4", "n60.mp4", "n24.mp4", "n2997.mp4", "vfr.mp4")
        for (clip in p.all) assertEquals(1, numbers(p, clip.start).size)
        assertTrue("açık çözücü: ${frames.stats.decoders}", frames.stats.decoders <= 3)
    }

    /** Havuz doluyken bir katman için kapatılan çözücü, aynı karede diğer katmana verilmemeli. */
    @Test
    fun farJumpWithAFullPoolShowsEveryLayer() {
        val (a0, a1, a2, b0, b1) = listOf("n30.mp4", "n60.mp4", "n24.mp4", "n2997.mp4", "vfr.mp4")
            .map { MediaProbe.probe(context, TestMedia.uri(it))!!.copy(durationUs = 2_000_000) }
        val lower = Project("p", "Test", 320, 180, FrameRate.FPS_30).insertMedia(listOf(a0, a1, a2), 0, null)!!.project
        val p = lower.insertMedia(listOf(b0, b1.copy(durationUs = 4_000_000)), 0, null)!!.project
        for (frame in listOf(0, 60, 120, 90)) assertEquals("kare $frame", 2, numbers(p, frame).size)
        for (frame in listOf(20, 21)) assertEquals(listOf(frame, frame), numbers(p, frame).values.toList())
    }

    @Test
    fun missingFileIsSkippedWithoutHanging() {
        val base = project("n30.mp4")
        val p = base.copy(assets = base.assets.mapValues { it.value.copy(uri = "file:///yok.mp4") })
        val plan = FramePlanner.plan(p, 0)
        repeat(2) {
            val shot = frames.request(p, plan, 1f)
            assertTrue(frames.await(shot, 10_000))
            assertNull(frames.image(shot, plan.single().clips.single()))
        }
        assertEquals(setOf(p.assets.keys.single()), frames.broken)
    }

    /** Yeniden bağlanan dosya kimliğini korur; eskisinin çözücüsü ve saklı kareleri kullanılmamalı. */
    @Test
    fun relinkedFileReplacesTheOldOne() {
        val old = project("n30.mp4").let { it.trimEnd(it.all.single().id, 60) }
        val new = old.relink(old.assets.keys.single(), MediaProbe.probe(context, TestMedia.uri("n60.mp4"))!!)!!
        assertEquals(listOf(10), numbers(old, 10, browsing = true).values.toList())
        assertEquals("60 fps dosyanın 10. proje karesi", listOf(20), numbers(new, 10, browsing = true).values.toList())
        assertEquals("geri alınınca eski dosya", listOf(10), numbers(old, 10, browsing = true).values.toList())
    }

    @Test
    fun relinkingRecoversFromABrokenFile() {
        val good = project("n30.mp4")
        val lost = good.copy(assets = good.assets.mapValues { it.value.copy(uri = "file:///yok.mp4") })
        frames.await(frames.request(lost, FramePlanner.plan(lost, 5), 1f), 10_000)
        assertEquals(1, frames.broken.size)
        assertEquals(listOf(5), numbers(good, 5).values.toList())
    }

    private fun decoders() = Breakage.videoDecoders(frames)

    /** Bozar, sıradaki isteğin hatayı ortaya çıkarmasını ve çözücünün kapanmasını bekler. */
    private fun killIdle(project: Project, next: Int) {
        val victims = decoders()
        victims.forEach(Breakage::kill)
        frames.request(project, FramePlanner.plan(project, next), 1f)
        val end = SystemClock.uptimeMillis() + 20_000
        while (victims.any { it.failure == null }) {
            assertTrue("çözücüler bozulmadı", SystemClock.uptimeMillis() < end)
            Thread.sleep(5)
        }
        Thread.sleep(300)
    }

    /** Android'in kodek servisi çökebilir; hata çok sonra fark edilse de klip görünmeye devam etmeli. */
    @Test
    fun aDecoderThatDiedIsReplaced() {
        val p = project("n30.mp4")
        assertEquals(listOf(10), numbers(p, 10).values.toList())
        killIdle(p, 11)
        assertEquals(listOf(12), numbers(p, 12).values.toList())
        assertEquals(emptySet<Long>(), frames.broken)
    }

    /** Servis çökünce bütün çözücüler birden ölür; bu, dosyanın bozuk sayılması için yeterli değildir. */
    @Test
    fun allDecodersDyingTogetherCountsAsOneFailure() {
        val base = project("n30.mp4")
        val p = base.insertMedia(listOf(base.assets.values.single()), 30, null)!!.project
        for (frame in listOf(40, 50)) {
            assertEquals(listOf(frame - 30, frame), numbers(p, frame).values.sorted())
            assertEquals(2, decoders().size)
            killIdle(p, frame + 1)
        }
        assertEquals(listOf(30, 60), numbers(p, 60).values.sorted())
        assertEquals(emptySet<Long>(), frames.broken)
    }

    /** Aynı dosya iki yerde görünürken birinin yedeği aranır; diğerinin çözücüsü elinden alınmamalı. */
    @Test
    fun aReplacementIsNotTakenFromTheOtherClip() {
        val base = project("n30.mp4")
        val p = base.insertMedia(listOf(base.assets.values.single()), 30, null)!!.project
        for (victim in 0..1) {
            assertEquals(listOf(10, 40), numbers(p, 40).values.sorted())
            Breakage.kill(decoders()[victim])
            for (frame in 41..43) assertEquals("$victim. çözücü öldü", listOf(frame - 30, frame), numbers(p, frame).values.sorted())
            frames.releaseAll()
            frames.forgetFailures()
        }
    }
}
