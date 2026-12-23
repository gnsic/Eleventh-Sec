package com.gnsic.eleventhsec.media

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.gl.StillTextures
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Dosyaları başka uygulamalar verir ve silinmiş ya da taşınmış dosyada türlü türlü hata fırlatırlar. Hepsi
 * "okunamıyor" demektir; uygulama kapanmamalı.
 */
@RunWith(AndroidJUnit4::class)
class BrokenProviderTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    /** Android'in başka süreçteki sağlayıcıdan aynen ilettiği hatalar. */
    private val errors = listOf(
        SecurityException(), IllegalArgumentException(), IllegalStateException(), NullPointerException(), UnsupportedOperationException(),
    )

    /** [openFile] her zaman [error] fırlatır; [asset] verilmişse öteki yoldan açılabilir. */
    private class Provider(private val error: Exception, private val asset: File?) : ContentProvider() {
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = throw error
        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
            val file = asset ?: return super.openAssetFile(uri, mode)
            return AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        }

        override fun getType(uri: Uri) = "image/png"
        override fun onCreate() = true
        override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?) = null
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
        override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    }

    /** Bütün dosyaları bozuk sağlayıcıdan okuyan uygulama; çağrılar araya erişim denetimi girmeden ona gider. */
    private fun context(error: Exception, asset: File? = null): Context = object : ContextWrapper(app) {
        private val resolver = ContentResolver.wrap(Provider(error, asset))
        override fun getContentResolver() = resolver
    }

    @Test
    fun aFileThatCannotBeOpenedIsRejected() {
        for (error in errors) assertNull("$error", MediaProbe.probe(context(error), Uri.parse("content://bozuk/1")))
    }

    @Test
    fun aSoundThatCannotBeOpenedIsSilent() {
        for (error in errors) assertNull("$error", AudioFeed.open(context(error), Uri.parse("content://bozuk/1")))
    }

    @Test
    fun aPictureThatCannotBeOpenedIsMissing() {
        val picture = Asset(1, "content://bozuk/1", "1.png", AssetKind.IMAGE, width = 160, height = 90)
        for (error in errors) StillTextures(context(error), 320, 180).use { stills ->
            assertNull("$error", stills.image(picture, 1f))
            assertEquals("$error", setOf(picture), stills.broken)
        }
    }

    /** Videonun başlangıcını okumak için dosya ikinci kez açılır; o açılamıyorsa başlangıç bilinmez, dosya yine çalışır. */
    @Test
    fun aFileThatOpensOnlyOnceIsStillUsed() {
        for (error in errors) {
            val asset = MediaProbe.probe(context(error, TestMedia.file("beeps.m4a")), Uri.parse("content://bozuk/beeps.m4a"))
            assertEquals("$error", AssetKind.AUDIO, asset?.kind)
        }
    }
}
