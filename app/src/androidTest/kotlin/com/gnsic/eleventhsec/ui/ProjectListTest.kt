package com.gnsic.eleventhsec.ui

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.ListView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.TestMedia
import com.gnsic.eleventhsec.core.edit.addLayer
import com.gnsic.eleventhsec.core.edit.insertMedia
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.time.FrameRate
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.export.Gallery
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.ui.editor.EditorActivity
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Açılış ekranı: projeler açılır, adlandırılır, çoğaltılır, silinir. */
@RunWith(AndroidJUnit4::class)
class ProjectListTest {
    private val ui = Ui()
    private val projects = Projects.of(ui.context)
    private val store = projects.store
    private var list: Activity? = null

    @Before
    fun clean() {
        for (entry in store.list()) store.delete(entry.id)
    }

    @After
    fun close() = ui.close(list)

    private fun open(): Activity = ui.instrumentation.startActivitySync(
        Intent(ui.context, ProjectListActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ).also { list = it }

    private fun save(id: String, name: String): Project {
        val image = MediaProbe.probe(ui.context, TestMedia.uri("quad.png"))!!
        return Project(id, name, 1920, 1080, FrameRate.FPS_30).insertMedia(listOf(image), 0, null)!!.project.also(store::save)
    }

    /** Liste, düzenleyici kapanmadan önce görünür; kaydı beklemeden okursa eski projeyi gösterir ve üstüne yazar. */
    @Test
    fun renamingRightAfterLeavingKeepsTheLastEdit() {
        val project = save("a", "Eski ad")
        open()
        val monitor = ui.instrumentation.addMonitor(EditorActivity::class.java.name, null, false)
        ui.tap("Eski ad")
        val editor = monitor.waitForActivityWithTimeout(20_000) as EditorActivity?
        assertNotNull("düzenleyici açılmadı", editor)
        ui.waitFor(ui.string(R.string.export))
        ui.main {
            editor!!.session.create { it.addLayer(LayerKind.AUDIO) }
            editor.finish()
        }
        ui.waitUntil("liste görünmedi") { list!!.hasWindowFocus() && editor!!.isDestroyed }
        // Dönüşteki liste yenilemesi ekrana yansısın; açık menüyü satırıyla birlikte kapatırdı.
        projects.io.submit {}.get(20, TimeUnit.SECONDS)
        ui.instrumentation.waitForIdleSync()
        ui.tap(R.string.more)
        ui.tap(R.string.rename)
        ui.waitFor(ui.string(R.string.rename))
        ui.instrumentation.sendStringSync("Yeni ad")
        ui.tap(ui.context.getString(android.R.string.ok))
        ui.waitFor("Yeni ad")
        val saved = store.load("a")
        assertEquals("son düzenleme kayboldu", project.layers.size + 1, saved.layers.size)
        assertEquals("Yeni ad", saved.name)
    }

    @Test
    fun projectsAreDuplicatedAndDeleted() {
        save("a", "Tatil")
        open()
        ui.tap(R.string.more)
        ui.tap(R.string.duplicate)
        val copy = ui.string(R.string.copy_name, "Tatil")
        ui.waitFor(copy)
        val rows = ui.view<ListView>(list!!)
        ui.shot("06-kopya")
        assertEquals(setOf("Tatil", copy), store.list().map { it.project!!.name }.toSet())
        for (left in listOf(1, 0)) {
            ui.tap(R.string.more)
            ui.tap(R.string.delete)
            ui.waitFor(ui.context.getString(android.R.string.cancel))
            ui.tap(R.string.delete)
            // Depo değil ekran beklenir: liste yenilenirken açılan menü satırıyla birlikte kapanır.
            ui.waitUntil("silinen proje listede duruyor") { rows.count == left && list!!.hasWindowFocus() }
        }
        assertTrue(store.list().isEmpty())
        ui.waitFor(ui.string(R.string.no_projects))
    }

    @Test
    fun turningThePhoneKeepsTheNewProjectDialog() {
        open()
        ui.tap(R.string.new_project)
        ui.tap("1080×1920")
        ui.main { list!!.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
        ui.waitUntil("dönmedi") { list!!.isDestroyed || list!!.window.decorView.let { it.width > it.height } }
        ui.waitFor("1080×1920")
        ui.shot("07-yeni-proje-yatay")
    }

    /** Aynı projeyi gösteren iki düzenleyici birbirinin kaydını ezerdi. */
    @Test
    fun tappingAProjectTwiceOpensItOnce() {
        save("a", "Tatil")
        open()
        ui.waitFor("Tatil")
        val editors = ui.instrumentation.addMonitor(EditorActivity::class.java.name, null, false)
        val rows = ui.view<ListView>(list!!)
        ui.main { repeat(2) { rows.performItemClick(rows.getChildAt(0), 0, rows.getItemIdAtPosition(0)) } }
        val editor = editors.waitForActivityWithTimeout(20_000)
        assertNotNull("düzenleyici açılmadı", editor)
        ui.waitFor(ui.string(R.string.export))
        ui.close(editor)
        ui.waitUntil("altta ikinci bir düzenleyici var") { list!!.hasWindowFocus() }
        assertEquals(1, editors.hits)
    }

    /** APK dosyadan kurulup "Aç" ile başlatılınca Android, simgeye dokunuşu farklı bir başlatma sayar. */
    @Test
    fun tappingTheLauncherIconReturnsToTheOpenEditor() {
        save("a", "Tatil")
        open()
        val editors = ui.instrumentation.addMonitor(EditorActivity::class.java.name, null, false)
        ui.tap("Tatil")
        val editor = editors.waitForActivityWithTimeout(20_000)
        assertNotNull("düzenleyici açılmadı", editor)
        ui.waitFor(ui.string(R.string.export))
        val lists = ui.instrumentation.addMonitor(ProjectListActivity::class.java.name, null, false)
        ui.context.startActivity(ui.context.packageManager.getLaunchIntentForPackage(ui.context.packageName))
        val second = lists.waitForActivityWithTimeout(20_000)
        try {
            assertNotNull("Android bu kez yeni ekran açmadı", second)
            ui.waitUntil("düzenleyicinin üstünde ikinci liste duruyor") { second.isDestroyed && editor.hasWindowFocus() }
        } finally {
            ui.close(second)
            ui.close(editor)
        }
    }

    /** Android'in sakladığı dosya izinlerinin sayısı sınırlıdır; dolunca en eskiler, yani kullanılanlar silinir. */
    @Test
    fun unusedFilePermissionsAreReleased() {
        assumeTrue("kabuk root iken Android ona izin dağıttırmaz", shell("id -u").trim() != "0")
        val gallery = Gallery(ui.context)
        val uris = listOf("Kullanılan", "Kullanılmayan").map { name ->
            gallery.create(name).also { uri ->
                ui.context.contentResolver.openOutputStream(uri)!!.use { it.write(1) }
                gallery.publish(uri)
            }
        }
        try {
            val project = save("a", "Tatil")
            store.save(project.copy(assets = project.assets.mapValues { it.value.copy(uri = uris[0].toString()) }))
            for (uri in uris) grant(uri)
            open()
            ui.waitUntil("izin bırakılmadı: ${granted()}") { granted() == setOf(uris[0]) }
            ui.tap(R.string.more)
            ui.tap(R.string.delete)
            ui.waitFor(ui.context.getString(android.R.string.cancel))
            ui.tap(R.string.delete)
            ui.waitUntil("silinen projenin izni bırakılmadı: ${granted()}") { granted().isEmpty() }
        } finally {
            uris.forEach(gallery::delete)
        }
    }

    private fun granted(): Set<Uri> = ui.context.contentResolver.persistedUriPermissions.map { it.uri }.toSet()

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(ui.instrumentation.uiAutomation.executeShellCommand(command))
            .use { it.readBytes().decodeToString() }

    /** Dosya seçicinin yaptığı gibi [uri] için kalıcı okuma izni verir ve alır. */
    private fun grant(uri: Uri) {
        val monitor = ui.instrumentation.addMonitor(ProjectListActivity::class.java.name, null, false)
        val said = shell(
            "am start -n ${ui.context.packageName}/${ProjectListActivity::class.java.name} -d $uri" +
                " --grant-read-uri-permission --grant-persistable-uri-permission",
        )
        val activity = monitor.waitForActivityWithTimeout(20_000)
        assertNotNull(said, activity)
        projects.io.submit {}.get(10, TimeUnit.SECONDS) // Açılıştaki temizlik, alınacak izni bırakmasın.
        activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertTrue("$said ${granted()}", uri in granted())
        ui.close(activity)
    }

    /** Boş projede dışa aktarma gibi, kullanılamayan asıl düğme de öyle görünmeli. */
    @Test
    fun unavailablePrimaryButtonLooksUnavailable() {
        val button = ui.main { ui.context.primaryButton("Dışa aktar") {} }
        fun fillColor(enabled: Boolean): Int = ui.main {
            button.isEnabled = enabled
            button.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            button.layout(0, 0, button.measuredWidth, button.measuredHeight)
            val image = Bitmap.createBitmap(button.width, button.height, Bitmap.Config.ARGB_8888)
            button.draw(Canvas(image))
            image.getPixel(ui.context.dp(6), button.height / 2)
        }
        val available = fillColor(true)
        assertEquals(ui.context.getColor(R.color.accent), available)
        assertNotEquals(available, fillColor(false))
        assertEquals(available, fillColor(true))
    }
}
