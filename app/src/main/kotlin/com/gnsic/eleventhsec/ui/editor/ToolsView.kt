package com.gnsic.eleventhsec.ui.editor

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.edit.addLayer
import com.gnsic.eleventhsec.core.edit.delete
import com.gnsic.eleventhsec.core.edit.canSplit
import com.gnsic.eleventhsec.core.edit.detachAudio
import com.gnsic.eleventhsec.core.edit.duplicate
import com.gnsic.eleventhsec.core.edit.moveLayer
import com.gnsic.eleventhsec.core.edit.removeLayer
import com.gnsic.eleventhsec.core.edit.rippleDelete
import com.gnsic.eleventhsec.core.edit.split
import com.gnsic.eleventhsec.core.edit.trimEnd
import com.gnsic.eleventhsec.core.edit.trimStart
import com.gnsic.eleventhsec.core.edit.updateLayer
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.Layer
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.VideoContent
import com.gnsic.eleventhsec.core.model.assetId
import com.gnsic.eleventhsec.ui.Chips
import com.gnsic.eleventhsec.ui.FlowLayout
import com.gnsic.eleventhsec.ui.TOUCH
import com.gnsic.eleventhsec.ui.add
import com.gnsic.eleventhsec.ui.divider
import com.gnsic.eleventhsec.ui.dp
import com.gnsic.eleventhsec.ui.iconButton
import com.gnsic.eleventhsec.ui.textButton
import kotlin.math.abs

/** Seçime göre değişen araçlar; bir özellik grubu açılınca onların yerini panel alır. */
@SuppressLint("ViewConstructor")
class ToolsView(context: Context, private val editor: Editor) : LinearLayout(context) {
    private class Tool(val title: Int, val enabled: Boolean = true, val danger: Boolean = false, val run: (View) -> Unit)

    private var tools: List<Tool> = emptyList()
    private val buttons = FlowLayout(context).apply { setPadding(dp(4), 0, dp(4), 0) }

    private val tabs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    private var shownTabs: List<PanelKind> = emptyList()
    private val header = LinearLayout(context).apply {
        add(tabs, 0, dp(TOUCH), 1f)
        add(context.iconButton(R.drawable.ic_close, R.string.close_panel) { close() }, dp(TOUCH), dp(TOUCH))
    }
    private val body = ScrollView(context)

    private var panel: Panel? = null
    private var kind: PanelKind? = null

    /** Araçlar gösterilirken kafa seçili klibin içinde miydi, orada bölünebilir miydi? */
    private var shownAt = false to false

    /** Panel açık; geri tuşu önce onu kapatır. */
    val isPanelOpen: Boolean get() = kind != null

    init {
        orientation = VERTICAL
        setBackgroundColor(context.getColor(R.color.surface))
        add(context.divider(), MATCH_PARENT, 1)
        add(header, MATCH_PARENT)
        add(body, MATCH_PARENT)
        refresh()
    }

    fun open(kind: PanelKind) {
        if (this.kind == kind) return
        this.kind = kind
        panel = kind.create(context, editor)
        refresh()
        body.scrollTo(0, 0)
    }

    fun openText() {
        open(PanelKind.TEXT)
        (panel as? TextPanel)?.startTyping()
    }

    fun close() {
        kind = null
        panel = null
        if (editor.session.selection is Selection.OfCut) editor.session.select(Selection.None) else refresh()
    }

    /** Proje, seçim ya da kafa değişti. */
    fun refresh() {
        val project = editor.project
        val selection = editor.session.selection
        val open = kind
        val locked = locked()
        if (selection is Selection.OfCut && !locked) {
            if (open != PanelKind.TRANSITION) return open(PanelKind.TRANSITION)
        } else if (open != null && (locked || !open.appliesTo(project, selection))) {
            kind = null
            panel = null
        }
        val panel = panel
        show(panel ?: buttons)
        header.visibility = if (panel == null) View.GONE else View.VISIBLE
        if (panel == null) {
            showTools(tools())
        } else {
            showTabs(PanelKind.entries.filter { it.appliesTo(project, selection) })
            panel.refresh()
        }
    }

    /** Oynarken çağrılır: kafa seçili klibe girince ya da çıkınca bölme ve kırpma araçları güncellenir. */
    fun follow() {
        val clip = editor.clip ?: return
        if (panel == null && clip.cutsAt(editor.frame) != shownAt) refresh()
    }

    /** [frame] klibin içinde mi, orada bölünebilir mi? */
    private fun Clip.cutsAt(frame: Int) = (frame > start && frame < end) to editor.project.canSplit(id, frame)

    private fun show(content: View) {
        if (body.getChildAt(0) === content) return
        body.removeAllViews()
        body.addView(content, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun showTabs(kinds: List<PanelKind>) {
        if (kinds != shownTabs) {
            shownTabs = kinds
            tabs.removeAllViews()
            tabs.addView(Chips(context, kinds.map { it to context.getString(it.title) }, ::open), WRAP_CONTENT, dp(TOUCH))
        }
        @Suppress("UNCHECKED_CAST")
        (tabs.getChildAt(0) as Chips<PanelKind>).selected = setOfNotNull(kind)
    }

    private fun showTools(next: List<Tool>) {
        val rebuild = next.map { it.title } != tools.map { it.title }
        tools = next
        if (rebuild) {
            buttons.removeAllViews()
            for ((i, tool) in next.withIndex()) buttons.addView(
                context.textButton(context.getString(tool.title)) {}.apply {
                    if (tool.danger) setTextColor(context.getColor(R.color.danger))
                    // Araç listesi yenilense de düğme kalır; basıldığında güncel araç çalışır.
                    setOnClickListener { view -> tools.getOrNull(i)?.run?.invoke(view) }
                },
            )
        }
        for ((i, tool) in next.withIndex()) {
            val button = buttons.getChildAt(i) as TextView
            button.isEnabled = tool.enabled
            if (tool.danger) button.alpha = if (tool.enabled) 1f else 0.4f
        }
    }

    /** Seçili klibin ya da kesmenin katmanı kilitli; özellikleri değiştirilemez. */
    private fun locked(): Boolean {
        val clipId = when (val s = editor.session.selection) {
            is Selection.OfClip -> s.id
            is Selection.OfCut -> s.clipId
            Selection.None, is Selection.OfLayer -> return false
        }
        return editor.project.layerOf(clipId)!!.locked
    }

    // --- araçlar ------------------------------------------------------------

    private fun tools(): List<Tool> {
        val project = editor.project
        return when (val s = editor.session.selection) {
            Selection.None -> addTools(null)
            // Katman kilitli; değilse bunların yerinde geçiş paneli açıktır.
            is Selection.OfCut -> lockedTools(project.layerOf(s.clipId)!!)
            is Selection.OfClip -> clipTools(project.findClip(s.id)!!, project.layerOf(s.id)!!)
            is Selection.OfLayer -> layerTools(project.layer(s.id)!!)
        }
    }

    private fun addTools(layer: Layer?): List<Tool> = buildList {
        if (layer?.kind != LayerKind.AUDIO) add(Tool(R.string.add_visual) { editor.addMedia(LayerKind.VISUAL, layer?.id) })
        if (layer?.kind != LayerKind.VISUAL) add(Tool(R.string.add_audio) { editor.addMedia(LayerKind.AUDIO, layer?.id) })
        if (layer?.kind != LayerKind.AUDIO) add(Tool(R.string.add_text) { editor.addText(layer?.id) })
        if (layer == null) {
            add(Tool(R.string.add_visual_layer) { editor.session.create { it.addLayer(LayerKind.VISUAL) } })
            add(Tool(R.string.add_audio_layer) { editor.session.create { it.addLayer(LayerKind.AUDIO) } })
        }
    }

    /** Bir şey seçiliyken ekleme seçenekleri menüde durur. */
    private fun addMenu(layer: Layer?) = Tool(R.string.add) { anchor ->
        val options = addTools(layer)
        PopupMenu(context, anchor).apply {
            for ((i, option) in options.withIndex()) menu.add(0, i, i, option.title)
            setOnMenuItemClickListener { item ->
                options[item.itemId].run(anchor)
                true
            }
        }.show()
    }

    private fun lockedTools(layer: Layer): List<Tool> = listOf(
        addMenu(null),
        Tool(R.string.unlock_layer) { editor.session.edit { p -> p.updateLayer(layer.id) { it.copy(locked = false) } } },
    )

    private fun clipTools(clip: Clip, layer: Layer): List<Tool> {
        val session = editor.session
        val at = editor.frame
        shownAt = clip.cutsAt(at)
        val (inside, splits) = shownAt
        if (layer.locked) return lockedTools(layer)
        return buildList {
            add(addMenu(null))
            val asset = clip.assetId
            if (asset != null && asset in editor.missing) add(Tool(R.string.relink) { editor.relink(asset) })
            add(Tool(R.string.split, splits) { session.create { it.split(clip.id, editor.frame) } })
            add(Tool(R.string.trim_start, inside) { session.edit { it.trimStart(clip.id, editor.frame) } })
            add(Tool(R.string.trim_end, inside) { session.edit { it.trimEnd(clip.id, editor.frame) } })
            add(Tool(R.string.delete, danger = true) { session.edit { it.delete(clip.id) } })
            add(Tool(R.string.ripple_delete, danger = true) { session.edit { it.rippleDelete(clip.id) } })
            for (kind in PanelKind.entries) {
                if (kind.appliesTo(editor.project, session.selection)) add(Tool(kind.title) { open(kind) })
            }
            if (layer.kind == LayerKind.VISUAL) {
                val cut = nearestCut(clip, layer, at)
                add(Tool(R.string.panel_transition, cut != null) { cut?.let { session.select(Selection.OfCut(it)) } })
            }
            add(Tool(R.string.duplicate) { session.create { it.duplicate(clip.id) } })
            if (clip.content is VideoContent && clip.hasSound(editor.project) && !clip.isSilent) {
                add(Tool(R.string.detach_audio) { session.create { it.detachAudio(clip.id) } })
            }
        }
    }

    /** Klibin kafaya yakın olan bitişik kesmesi; geçiş sağdaki klibe aittir. */
    private fun nearestCut(clip: Clip, layer: Layer, at: Int): Long? {
        val left = clip.id.takeIf { layer.clips.any { it.end == clip.start } }
        val right = layer.clips.firstOrNull { it.start == clip.end }?.id
        return if (left != null && right != null) (if (abs(at - clip.start) <= abs(clip.end - at)) left else right) else left ?: right
    }

    private fun layerTools(layer: Layer): List<Tool> {
        val session = editor.session
        val layers = editor.project.layers
        val index = layers.indexOf(layer)
        fun change(edit: (Layer) -> Layer) = session.edit { it.updateLayer(layer.id, edit) }
        return buildList {
            add(addMenu(layer))
            if (layer.kind == LayerKind.VISUAL) {
                add(Tool(if (layer.hidden) R.string.show_layer else R.string.hide_layer) { change { it.copy(hidden = !it.hidden) } })
            }
            add(Tool(if (layer.muted) R.string.unmute_layer else R.string.mute_layer) { change { it.copy(muted = !it.muted) } })
            add(Tool(if (layer.locked) R.string.unlock_layer else R.string.lock_layer) { change { it.copy(locked = !it.locked) } })
            add(Tool(R.string.layer_up, layers.getOrNull(index - 1)?.kind == layer.kind) { session.edit { it.moveLayer(layer.id, index - 1) } })
            add(Tool(R.string.layer_down, layers.getOrNull(index + 1)?.kind == layer.kind) { session.edit { it.moveLayer(layer.id, index + 1) } })
            add(Tool(R.string.delete_layer, !layer.locked, danger = true) { session.edit { it.removeLayer(layer.id) } })
        }
    }
}
