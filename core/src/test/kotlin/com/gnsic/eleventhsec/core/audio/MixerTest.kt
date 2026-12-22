package com.gnsic.eleventhsec.core.audio

import com.gnsic.eleventhsec.core.RandomEdits
import com.gnsic.eleventhsec.core.clips
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.edit.setFade
import com.gnsic.eleventhsec.core.edit.setProperty
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.emptyProject
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.Property
import com.gnsic.eleventhsec.core.plan.AudioPlanner
import com.gnsic.eleventhsec.core.sound
import com.gnsic.eleventhsec.core.time.FrameRate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class MixerTest {
    private val opened = mutableListOf<Long>()
    private var closed = 0

    private fun mixer(p: Project, signal: (Double, Int) -> Double = { _, _ -> 0.25 }): Mixer {
        val mixer = Mixer(p.frameRate) { assetId ->
            opened += assetId
            val reader = SourceReader(FakeFeed(48_000, 2, 48_000L * 60, signal = signal))
            object : PcmSource by reader {
                override fun close() { closed++ }
            }
        }
        mixer.setRuns(AudioPlanner.plan(p))
        return mixer
    }

    private fun Mixer.render(from: Long, count: Int) = FloatArray(count * 2).also { mix(from, it, count) }.left()

    @Test
    fun `ses tam kare sinirindaki ornekte baslar ve biter`() {
        for (rate in FrameRate.entries) {
            val p = emptyProject(rate).insertMedia(listOf(sound(seconds = 5.0)), 7, null)!!.project
                .let { it.trimEnd(it.clips.single().id, 19) }
            val out = mixer(p).render(0, 20 * rate.samplesPerFrame)
            val audible = out.indices.filter { out[it] != 0f }
            assertEquals(7 * rate.samplesPerFrame, audible.first())
            assertEquals(19 * rate.samplesPerFrame - 1, audible.last())
            assertEquals("aralıkta boşluk yok", 12 * rate.samplesPerFrame, audible.size)
        }
    }

    @Test
    fun `kirpilan klip kaynagin dogru orneginden baslar`() {
        // Sinyal zamanın kendisi: değerden kaynak konumu okunabilir.
        val p = emptyProject().insertMedia(listOf(sound(seconds = 30.0)), 0, null)!!.project
            .let { it.trimStart(it.clips.single().id, 100) }
        val out = mixer(p) { t, _ -> t / 60 }.render(100L * 1600, 1600)
        for (i in out.indices step 100) assertEquals((160_000 + i) / 48_000.0 / 60, out[i].toDouble(), 1e-4)
    }

    @Test
    fun `kazanc kare icinde dogrusal ilerler`() {
        val p = emptyProject().insertMedia(listOf(sound(seconds = 1.0)), 0, null)!!.project
            .let { it.setFade(it.clips.single().id, 2, 0) }
        val out = mixer(p).render(0, 4_800)
        for (i in 0 until 3_200 step 50) assertEquals(0.25f * i / 3_200, out[i], 1e-4f)
        assertEquals(0.25f, out[4_000], 1e-4f)
    }

    @Test
    fun `katmanlar toplanir ve sinir asilmaz`() {
        var p = emptyProject()
        repeat(3) { p = p.insertMedia(listOf(sound("s$it")), 0, null)!!.project }
        assertEquals(0.75f, mixer(p).render(0, 100)[50], 1e-3f)
        p = p.clips.fold(p) { q, c -> q.setProperty(c.id, Property.VOLUME, 2f, 0) }
        assertEquals(1f, mixer(p).render(0, 100)[50], 0f)
    }

    @Test
    fun `parca boyutu sonucu degistirmez`() {
        val edits = RandomEdits(11).apply { repeat(80) { step() } }
        val p = edits.project
        val total = minOf(p.duration * p.frameRate.samplesPerFrame, 400_000)
        val whole = mixer(p, sine(330.0)).render(0, total)
        val pieces = mixer(p, sine(330.0))
        val random = Random(2)
        var at = 0
        while (at < total) {
            val n = minOf(random.nextInt(1, 9_000), total - at)
            assertArrayEquals("@$at", whole.copyOfRange(at, at + n), pieces.render(at.toLong(), n), 0f)
            at += n
        }
    }

    @Test
    fun `bolmek sesi bit duzeyinde degistirmez`() {
        val p = emptyProject().insertMedia(listOf(sound(seconds = 4.0)), 0, null)!!.project
            .let { it.setFade(it.clips.single().id, 40, 40) }
        val id = p.clips.single().id
        val total = p.duration * 1600
        val before = mixer(p, sine(523.0)).render(0, total)
        for (at in listOf(1, 17, 60, 119)) {
            assertArrayEquals(before, mixer(p.split(id, at)!!.project, sine(523.0)).render(0, total), 0f)
        }
    }

    @Test
    fun `yaklasan ses onceden acilir biten kapanir`() {
        val p = emptyProject().insertMedia(listOf(sound("a", 2.0), sound("b", 2.0), sound("c", 2.0)), 0, null)!!.project
        val m = mixer(p)
        m.render(0, 960)
        assertEquals("yalnızca ilki", 1, opened.size)
        m.render(48_000 * 3 / 2, 960)
        assertEquals("ikincisi yarım saniye önce hazır", 2, opened.size)
        m.render(48_000L * 5, 960)
        assertEquals(3, opened.size)
        assertTrue("ilki kapandı", closed >= 1)
        m.close()
        assertEquals("hepsi kapandı", opened.size, closed)
    }

    @Test
    fun `acilamayan ses digerlerini durdurmaz`() {
        val p = emptyProject().insertMedia(listOf(sound("a")), 0, null)!!.project.insertMedia(listOf(sound("b")), 0, null)!!.project
        val broken = p.assets.values.first { it.name == "a" }.id
        val m = Mixer(p.frameRate) { id ->
            if (id == broken) null else SourceReader(FakeFeed(48_000, 2, 480_000, signal = { _, _ -> 0.25 }))
        }
        m.setRuns(AudioPlanner.plan(p))
        assertEquals(0.25f, m.render(0, 100)[50], 1e-3f)
    }

    @Test
    fun `dalga formu tepeleri ses duzeyini gosterir`() {
        val peaks = PeakBuilder()
        val feed = FakeFeed(44_100, 2, 44_100L * 2) { t, _ -> if (t < 1) 0.1 else 0.8 }
        while (true) peaks.add(feed.next() ?: break)
        val out = peaks.toByteArray()
        assertEquals(2 * PeakBuilder.PER_SECOND, out.size)
        assertEquals(0.1 * 255, (out[60].toInt() and 255).toDouble(), 1.5)
        assertEquals(0.8 * 255, (out[180].toInt() and 255).toDouble(), 1.5)
        assertTrue(abs(PeakBuilder.PER_SECOND % 24) == 0 && PeakBuilder.PER_SECOND % 60 == 0)
    }
}
