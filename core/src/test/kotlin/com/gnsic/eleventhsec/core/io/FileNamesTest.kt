package com.gnsic.eleventhsec.core.io

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamesTest {
    @Test
    fun ordinaryNamesAreKept() {
        assertEquals("Proje 1", fileName("Proje 1"))
        assertEquals("Çeşme – öğle (son).v2", fileName("Çeşme – öğle (son).v2"))
    }

    @Test
    fun charactersThatFileSystemsRejectAreReplaced() {
        assertEquals("a_b_c_d_e_f_g_h_i_j", fileName("a/b\\c:d*e?f\"g<h>i|j"))
        assertEquals("satır_sonu", fileName("satır\nsonu"))
    }

    @Test
    fun hiddenAndEmptyNamesAreAvoided() {
        assertEquals("gizli", fileName("  ..gizli . "))
        assertEquals("video", fileName(""))
        assertEquals("video", fileName(" ... "))
    }

    /** Dosya sistemi sınırı 255 bayttır; uzantı ve sıra numarası için yer kalmalı. */
    @Test
    fun longNamesAreCutBetweenCharacters() {
        for (text in listOf("ş".repeat(300), "🎬".repeat(300), "a".repeat(300))) {
            val name = fileName(text)
            assertTrue("${name.toByteArray().size} bayt", name.toByteArray().size in 190..200)
            assertTrue(text.startsWith(name))
            assertTrue("yarım karakter", !name.last().isHighSurrogate())
        }
    }
}
