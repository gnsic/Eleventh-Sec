package com.gnsic.eleventhsec.ui.editor

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.Surface
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.edit.EditSession
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.insertMediaInto
import com.gnsic.eleventhsec.core.edit.insertText
import com.gnsic.eleventhsec.core.edit.move
import com.gnsic.eleventhsec.core.edit.moveToNewLayer
import com.gnsic.eleventhsec.core.edit.nextCut
import com.gnsic.eleventhsec.core.edit.previousCut
import com.gnsic.eleventhsec.core.edit.relink
import com.gnsic.eleventhsec.core.model.Asset
import com.gnsic.eleventhsec.core.model.AssetKind
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.core.model.TextContent
import com.gnsic.eleventhsec.core.ui.Drop
import com.gnsic.eleventhsec.data.AutoSave
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.media.MediaProbe
import com.gnsic.eleventhsec.player.PreviewEngine
import com.gnsic.eleventhsec.ui.BackHandler
import com.gnsic.eleventhsec.ui.add
import com.gnsic.eleventhsec.ui.column
import com.gnsic.eleventhsec.ui.dp
import com.gnsic.eleventhsec.ui.iconButton
import com.gnsic.eleventhsec.ui.label
import com.gnsic.eleventhsec.ui.primaryButton
import com.gnsic.eleventhsec.ui.row
import com.gnsic.eleventhsec.ui.setPaddedContent
import java.io.IOException
import java.util.Locale

/** Tek bir projeyi düzenler. Ekranın parçalarını birbirine ve [PreviewEngine] motoruna bağlar. */
class EditorActivity : Activity(), Editor, PreviewEngine.Listener, TimelineView.Listener, PreviewView.Listener, TransportBar.Listener {
    private lateinit var projects: Projects
    private lateinit var saver: AutoSave
    private lateinit var engine: PreviewEngine

    private lateinit var preview: PreviewView
    private lateinit var timeline: TimelineView
    private lateinit var transport: TransportBar
    private lateinit var tools: ToolsView
    private lateinit var undo: ImageButton
    private lateinit var redo: ImageButton
    private lateinit var export: TextView

    private val main = Handler(Looper.getMainLooper())
    private val back = BackHandler(this) { if (tools.isPanelOpen) tools.close() else session.select(Selection.None) }
    private lateinit var exportDialog: ExportDialog

    override lateinit var session: EditSession
    override var frame = 0
        private set
    override var missing: Set<Long> = emptySet()
        private set

    /** Bir kez oynatılan aralık (geçiş önizlemesi). */
    private class Once(val to: Int, val back: Int)

    private var once: Once? = null

    /** Dosya seçici açıkken ne için açıldığı; etkinlik yeniden yaratılırsa saklanır. */
    private class Pick(val kind: LayerKind, val layerId: Long, val relink: Long)

    private var pick: Pick? = null
    private var reported: Set<Long> = emptySet()

    /** Yerinde olup olmadığına en son bakılan dosyalar. */
    private var checked: Map<Long, Asset> = emptyMap()

    /** Diskteki ya da en son kaydedilmesi istenen hal. */
    private lateinit var saved: Project

    // --- yaşam döngüsü ------------------------------------------------------

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        projects = Projects.of(this)
        val project = try {
            projects.store.load(intent.getStringExtra(EXTRA_PROJECT).orEmpty())
        } catch (_: IOException) {
            null
        }
        if (project == null) {
            toast(R.string.project_unreadable)
            finish()
            return
        }
        saver = AutoSave(projects) { toast(R.string.save_failed) }
        saved = project
        session = EditSession(project, ::onEdited)
        engine = PreviewEngine(this, project, this)
        exportDialog = ExportDialog(this) {
            engine.suspend()
            askForNotifications()
        }
        build(project)
        state?.let {
            timeline.pxPerFrame = it.getFloat(STATE_ZOOM, timeline.pxPerFrame)
            if (it.containsKey(STATE_PICK_KIND)) {
                pick = Pick(LayerKind.entries[it.getInt(STATE_PICK_KIND)], it.getLong(STATE_PICK_LAYER), it.getLong(STATE_PICK_RELINK))
            }
        }
        seek(state?.getInt(STATE_FRAME) ?: 0)
        refresh()
    }

    private fun build(project: Project) {
        val title = row {
            add(iconButton(R.drawable.ic_back, R.string.back) { finish() })
            add(column {
                add(label(project.name, size = 14f).apply { oneLine() })
                add(label(spec(project), size = 11f, color = getColor(R.color.dim)).apply {
                    oneLine()
                    setPadding(0, dp(3), 0, 0)
                })
            }, 0, WRAP_CONTENT, 1f)
        }
        undo = iconButton(R.drawable.ic_undo, R.string.undo) { step { undo() } }
        redo = iconButton(R.drawable.ic_redo, R.string.redo) { step { redo() } }
        export = primaryButton(getString(R.string.export)) { export() }
        val actions = row {
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, 0, dp(8), 0)
            add(undo)
            add(redo)
            add(export)
        }
        preview = PreviewView(this, project, this)
        timeline = TimelineView(this, project, this)
        transport = TransportBar(this, project.frameRate, this)
        tools = ToolsView(this, this)
        val layout = EditorLayout(
            this, project.width.toFloat() / project.height, title, actions, transport, preview, timeline, tools,
        )
        setPaddedContent(layout) { layout.isTyping = it }
    }

    override fun onStart() {
        super.onStart()
        if (!::session.isInitialized) return
        checkMedia()
        exportDialog.resume()
    }

    override fun onPause() {
        super.onPause()
        // Proje listesi bu ekran durmadan önce açılır; son düzenlemeyi görmeli.
        if (::session.isInitialized) saver.save()
    }

    override fun onStop() {
        super.onStop()
        if (!::session.isInitialized) return
        session.finishDrag()
        exportDialog.pause()
        engine.suspend()
        saver.flush()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::session.isInitialized) return
        main.removeCallbacksAndMessages(null)
        exportDialog.close()
        engine.close()
        timeline.media.close()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (!::session.isInitialized) return
        out.putInt(STATE_FRAME, frame)
        out.putFloat(STATE_ZOOM, timeline.pxPerFrame)
        pick?.let {
            out.putInt(STATE_PICK_KIND, it.kind.ordinal)
            out.putLong(STATE_PICK_LAYER, it.layerId)
            out.putLong(STATE_PICK_RELINK, it.relink)
        }
    }

    @SuppressLint("GestureBackNavigation") // Android 13 ve sonrasında BackHandler sistemin yeni yolunu kullanır.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!back.handle()) super.onBackPressed()
    }

    // --- durum → ekran ------------------------------------------------------

    /** Proje ya da seçim değişti. */
    private fun onEdited() {
        engine.update(project)
        if (frame > project.duration && !timeline.isTrimming) seek(project.duration)
        refresh()
        // Yalnızca seçim değiştiyse dosya yeniden yazılmaz; yazılsaydı bakılan proje listede öne geçerdi.
        if (project !== saved) {
            saved = project
            saver.changed(project)
        }
        // Geri alma, silinmiş ya da yeniden bağlanmış bir dosyayı eski haline döndürebilir.
        if (project.assets != checked) checkMedia()
    }

    private fun refresh() {
        timeline.show(project, session.selection)
        undo.isEnabled = session.canUndo
        redo.isEnabled = session.canRedo
        export.isEnabled = project.duration > 0
        back.enabled = session.selection != Selection.None
        refreshFrame()
    }

    /** Kafa ya da oynatma durumu değişti. */
    private fun refreshFrame() {
        val playing = engine.isPlaying
        transport.show(frame, project.duration, playing)
        preview.show(project, session.selection, frame, playing, missing)
        // Oynarken her karede panel yenilemek boşa iştir; durunca güncellenir.
        if (!playing) tools.refresh()
    }

    // --- Editor -------------------------------------------------------------

    override fun pause() {
        once = null
        engine.pause()
    }

    override fun seek(frame: Int) {
        once = null
        this.frame = frame.coerceIn(0, project.duration)
        engine.seek(this.frame)
        timeline.moveTo(this.frame)
        refreshFrame()
    }

    override fun playOnce(from: Int, to: Int, back: Int) {
        seek(from)
        once = Once(minOf(to, project.duration), back)
        engine.play()
    }

    private fun step(change: EditSession.() -> Unit) {
        pause()
        session.change()
    }

    // --- PreviewEngine.Listener ---------------------------------------------

    override fun onPosition(frame: Int) {
        val once = once
        if (once != null && frame >= once.to) return seek(once.back)
        this.frame = frame
        timeline.moveTo(frame)
        transport.show(frame, project.duration, true)
        tools.follow()
    }

    override fun onPlayingChanged(playing: Boolean) {
        timeline.media.paused = playing
        // Savrulan çizelge kaymayı sürdürüp oynatmayı hemen durdururdu.
        if (playing) timeline.moveTo(frame)
        if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        refreshFrame()
    }

    override fun onUnplayable(assets: Set<Long>) {
        val names = (assets - missing - reported).mapNotNull { project.assets[it]?.name }
        reported = reported + assets
        if (names.isNotEmpty()) toast(getString(R.string.unplayable, names.joinToString()))
    }

    // --- PreviewView.Listener ve TimelineView.Listener ----------------------

    override fun onSurface(surface: Surface?, width: Int, height: Int) = engine.setSurface(surface, width, height)

    override fun onTouch() = pause()

    override fun onScrub(frame: Int) {
        this.frame = frame
        engine.seek(frame)
        refreshFrame()
    }

    override fun onSelect(selection: Selection) = session.select(selection)

    override fun onDrag(change: (Project) -> Project) = session.drag(this, change)

    override fun onPeek(frame: Int) = engine.seek(frame)

    /** Önizlemedeki hareket bitti. */
    override fun onDragEnd() = session.finishDrag()

    /** Kırparken önizlemede klibin ucu görünüyordu; kafanın yerine dön. */
    override fun onDragEnd(frame: Int) {
        session.finishDrag()
        seek(frame)
    }

    override fun onDragCancel() = session.cancelDrag(this)

    override fun onDragCancel(frame: Int) {
        session.cancelDrag(this)
        seek(frame)
    }

    override fun onMove(clipId: Long, drop: Drop, start: Int) {
        session.edit {
            when (drop) {
                is Drop.Into -> it.move(clipId, drop.layerId, start)
                is Drop.NewLayer -> it.moveToNewLayer(clipId, drop.index, start)
            }
        }
    }

    // --- TransportBar.Listener ----------------------------------------------

    override fun onPlayPause() {
        once = null
        if (engine.isPlaying) return engine.pause()
        session.finishDrag()
        engine.play()
    }

    override fun onStep(frames: Int) = seek(frame + frames)

    override fun onJump(direction: Int) = seek(if (direction > 0) project.nextCut(frame) else project.previousCut(frame))

    override fun onDiagnostics() {
        main.removeCallbacks(measure)
        if (preview.diagnostics == null) measure.run() else preview.diagnostics = null
    }

    private val measure = object : Runnable {
        override fun run() {
            val stats = engine.stats
            preview.diagnostics = String.format(Locale.ROOT, getString(R.string.diagnostics), stats.drawMs, stats.dropped, stats.decoders)
            main.postDelayed(this, 500)
        }
    }

    // --- medya --------------------------------------------------------------

    override fun addText(layerId: Long?) {
        val at = frame
        session.create { it.insertText(TextContent(getString(R.string.text_sample)), at, layerId) }
        tools.openText()
    }

    override fun addMedia(kind: LayerKind, layerId: Long?) = choose(Pick(kind, layerId ?: NONE, NONE), kind == LayerKind.AUDIO, many = true)

    override fun relink(assetId: Long) {
        val asset = project.assets[assetId] ?: return
        choose(Pick(LayerKind.VISUAL, NONE, assetId), asset.kind == AssetKind.AUDIO, many = false)
    }

    private fun choose(pick: Pick, audio: Boolean, many: Boolean) {
        pause()
        val request = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, if (audio) arrayOf("audio/*") else arrayOf("video/*", "image/*"))
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many)
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        try {
            this.pick = pick
            startActivityForResult(request, REQUEST_MEDIA)
        } catch (_: ActivityNotFoundException) {
            this.pick = null
            toast(R.string.no_file_picker)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val pick = pick ?: return
        if (requestCode != REQUEST_MEDIA) return
        this.pick = null
        val clips = data?.clipData
        val uris = if (clips != null) (0 until clips.itemCount).mapNotNull { clips.getItemAt(it).uri } else listOfNotNull(data?.data)
        if (resultCode != RESULT_OK || uris.isEmpty()) return
        for (uri in uris) keepAccess(uri)
        preview.note = getString(R.string.reading_media)
        projects.io.execute {
            val found = uris.map { MediaProbe.probe(applicationContext, it) }
            show { onMedia(pick, found.filterNotNull(), failed = found.count { it == null }) }
        }
    }

    private fun keepAccess(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Sağlayıcı kalıcı izin vermiyor: dosya bu oturumda çalışır, sonra "bulunamadı" olur ve yeniden bağlanabilir.
        }
    }

    private fun onMedia(pick: Pick, media: List<Asset>, failed: Int) {
        preview.note = null
        if (failed > 0) toast(resources.getQuantityString(R.plurals.media_failed, failed, failed))
        if (media.isEmpty()) return
        if (pick.relink != NONE) replace(pick.relink, media.first()) else insert(media, pick.layerId.takeIf { it != NONE })
    }

    private fun replace(assetId: Long, file: Asset) {
        val linked = project.relink(assetId, file) ?: return toast(R.string.relink_mismatch)
        // Aynı dosya yeniden seçilince proje değişmez, yalnızca erişim izni geri gelir.
        if (!session.edit { linked }) checkMedia()
    }

    private fun insert(media: List<Asset>, layerId: Long?) {
        val at = frame
        session.create { it.insertMediaInto(media, at, layerId) }
        clip?.let { seek(it.start) }
    }

    /** Dosyalar yerinde mi? Uygulama arka plandayken silinmiş ya da geri gelmiş olabilirler. */
    private fun checkMedia() {
        val assets = project.assets
        checked = assets
        projects.io.execute {
            val lost = assets.values.filterNot { projects.canRead(it.uri) }.map { it.id }.toSet()
            show { if (checked === assets) onMediaChecked(lost) }
        }
    }

    /** Arka plandaki işin sonucunu gösterir; ekran bu arada kapandıysa bir şey yapmaz. */
    private fun show(result: () -> Unit) = main.post { if (!isDestroyed) result() }

    private fun onMediaChecked(lost: Set<Long>) {
        if (lost == missing) return
        missing = lost
        engine.retryMedia()
        timeline.media.retry()
        timeline.showMissing(lost)
        refreshFrame()
    }

    // --- dışa aktarma -------------------------------------------------------

    private fun export() {
        pause()
        session.finishDrag()
        exportDialog.show(project, missing.mapNotNull { project.assets[it]?.name })
    }

    /** İlerleme bildirimi için; verilmezse dışa aktarma yine çalışır. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    private fun toast(message: Int) = toast(getString(message))
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun TextView.oneLine() {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    companion object {
        private const val EXTRA_PROJECT = "project"
        private const val REQUEST_MEDIA = 1
        private const val REQUEST_NOTIFICATIONS = 2
        private const val NONE = -1L
        private const val STATE_FRAME = "frame"
        private const val STATE_ZOOM = "zoom"
        private const val STATE_PICK_KIND = "pickKind"
        private const val STATE_PICK_LAYER = "pickLayer"
        private const val STATE_PICK_RELINK = "pickRelink"

        fun intent(context: Context, projectId: String): Intent =
            Intent(context, EditorActivity::class.java).putExtra(EXTRA_PROJECT, projectId)
    }
}

/** `1920×1080 · 30 fps` */
fun Context.spec(project: Project): String = getString(R.string.project_spec, project.width, project.height, project.frameRate.fps)
