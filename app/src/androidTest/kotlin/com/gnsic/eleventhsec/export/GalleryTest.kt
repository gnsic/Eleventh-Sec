package com.gnsic.eleventhsec.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gnsic.eleventhsec.ui.ProjectListActivity
import com.gnsic.eleventhsec.ui.Ui
import java.io.FileNotFoundException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Kullanıcının galerisine yalnızca bitmiş dosya düşmeli; yarım kalan hiçbir şey yer kaplamamalı. */
@RunWith(AndroidJUnit4::class)
class GalleryTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val gallery = Gallery(context)
    private val made = ArrayList<Uri>()

    @After
    fun clean() = made.forEach(gallery::delete)

    private fun create(name: String) = gallery.create(name).also(made::add)

    private fun write(uri: Uri, bytes: Int) =
        context.contentResolver.openOutputStream(uri)!!.use { it.write(ByteArray(bytes)) }

    @Test
    fun publishedVideoIsVisibleInItsOwnFolder() {
        val name = "Deneme ${System.nanoTime()}"
        val uri = create(name)
        write(uri, 100)
        gallery.publish(uri)
        val columns = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING,
        )
        context.contentResolver.query(uri, columns, null, null)!!.use { row ->
            assertTrue(row.moveToFirst())
            assertEquals("$name.mp4", row.getString(0))
            assertEquals("Movies/Eleventh Sec/", row.getString(1))
            assertEquals(0, row.getInt(2))
        }
        assertNull(gallery.unfinished)
    }

    @Test
    fun sameNameDoesNotOverwrite() {
        val name = "Deneme ${System.nanoTime()}"
        val first = create(name)
        write(first, 100)
        gallery.publish(first)
        val second = create(name)
        write(second, 50)
        gallery.publish(second)
        assertEquals(100L, context.contentResolver.openFileDescriptor(first, "r")!!.use { it.statSize })
        assertEquals(50L, context.contentResolver.openFileDescriptor(second, "r")!!.use { it.statSize })
    }

    /** Süreç dışa aktarırken ölürse dosya gizli kalırdı; sonraki açılışta silinir. */
    @Test
    fun leftoverOfAKilledExportIsDeleted() {
        val uri = create("Yarım")
        write(uri, 100)
        val nextStart = Gallery(context)
        nextStart.delete(nextStart.unfinished!!)
        assertNull(nextStart.unfinished)
        try {
            context.contentResolver.openFileDescriptor(uri, "r")!!.close()
            throw AssertionError("yarım dosya duruyor")
        } catch (_: FileNotFoundException) {
        }
    }

    /** Süreç, dosya galeride göründükten hemen sonra ve kayıt silinmeden önce ölmüş gibi. */
    private fun publishedJustBeforeDying(): Uri {
        val uri = create("Bitmiş ${System.nanoTime()}")
        write(uri, 100)
        context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        assertEquals(uri, Gallery(context).unfinished)
        return uri
    }

    private fun assertKept(uri: Uri) =
        assertEquals(100L, context.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize })

    @Test
    fun openingTheAppKeepsAVideoThatWasAlreadyPublished() {
        val uri = publishedJustBeforeDying()
        val ui = Ui()
        val list = ui.instrumentation.startActivitySync(
            Intent(context, ProjectListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        ui.waitUntil("kayıt duruyor") { gallery.unfinished == null }
        ui.close(list)
        assertKept(uri)
    }

    @Test
    fun theNextExportKeepsAVideoThatWasAlreadyPublished() {
        val uri = publishedJustBeforeDying()
        val next = create("Sonraki")
        assertKept(uri)
        assertEquals(next, gallery.unfinished)
    }

    /** Android bekleyen dosyaları bir süre sonra kendi de siler; kayıt o zaman bizde kalır ama galeride yoktur. */
    @Test
    fun leftoverThatIsAlreadyGoneIsForgotten() {
        val uri = create("Kayıp")
        context.contentResolver.delete(uri, null, null)
        gallery.delete(gallery.unfinished!!)
        assertNull(gallery.unfinished)
        create("Sonraki")
    }

    @Test
    fun openingTheAppDeletesTheLeftover() {
        val ui = Ui()
        create("Yarım")
        val list = ui.instrumentation.startActivitySync(
            Intent(context, ProjectListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        ui.waitUntil("yarım dosya duruyor") { gallery.unfinished == null }
        ui.close(list)
    }

    /** Eski dosyanın silinmesi gecikebilir; o arada başlayan işin dosyası unutulmamalı. */
    @Test
    fun deletingAnOldLeftoverKeepsTrackOfTheNewFile() {
        val old = create("Eski")
        val new = create("Yeni")
        gallery.delete(old)
        assertEquals(new, gallery.unfinished)
    }
}
