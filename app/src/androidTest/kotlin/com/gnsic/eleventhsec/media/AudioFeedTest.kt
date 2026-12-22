package com.gnsic.eleventhsec.media

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.audio.SourceReader
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Test seslerinde her tam saniyede 50 ms'lik 1 kHz sinüs başlar. */
@RunWith(AndroidJUnit4::class)
class AudioFeedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun open(name: String) = SourceReader(AudioFeed.open(context, TestMedia.uri(name))!!)

    /** [from] örneğinden sonraki ilk sesli örnek. */
    private fun SourceReader.onset(from: Long, count: Int = 48_000): Long {
        val out = FloatArray(count * 2)
        read(from, out, count)
        val i = (0 until count).firstOrNull { abs(out[it * 2]) > 0.1f } ?: return -1
        return from + i
    }

    private fun assertBeepAt(second: Int, onset: Long, tolerance: Int, what: String) {
        // 0,1 eşiği 1 kHz sinüsün başından yaklaşık 1,5 örnek sonra aşılır.
        val error = onset - second * 48_000L
        assertTrue("$what: $second. saniyedeki ses $error örnek kaydı", abs(error) <= tolerance)
    }

    @Test
    fun beepsStartOnTheSecond() {
        for (name in listOf("n30.mp4", "n60.mp4", "beeps.m4a")) open(name).use { reader ->
            for (second in 1..3) assertBeepAt(second, reader.onset(second * 48_000L - 24_000), 48, name)
        }
    }

    @Test
    fun seekingDoesNotShiftTheSound() {
        for (name in listOf("n30.mp4", "beeps.m4a")) {
            for (second in listOf(4, 2, 3, 1)) open(name).use { reader ->
                assertBeepAt(second, reader.onset(second * 48_000L - 12_000, 24_000), 48, "$name doğrudan")
            }
            open(name).use { reader ->
                for (second in listOf(4, 1, 3, 2)) assertBeepAt(second, reader.onset(second * 48_000L - 12_000, 24_000), 48, "$name atlayarak")
            }
        }
    }

    @Test
    fun mp3Decodes() = open("beeps.mp3").use { reader ->
        // MP3 kodlayıcı gecikmesi dosyada her zaman yazmaz; yarım kareden az sapma yeterli.
        assertBeepAt(2, reader.onset(72_000), 1_600, "mp3")
    }

    @Test
    fun monoFillsBothChannels() = open("beeps.m4a").use { reader ->
        val out = FloatArray(2_000)
        reader.read(48_500, out, 1_000)
        assertTrue(out.any { abs(it) > 0.3f })
        for (i in 0 until 1_000) assertEquals(out[i * 2], out[i * 2 + 1], 0f)
    }

    @Test
    fun videoWithoutSoundHasNoFeed() {
        assertEquals(null, AudioFeed.open(context, TestMedia.uri("n24.mp4")))
    }
}
