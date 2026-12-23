package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.model.Project

sealed interface Selection {
    data object None : Selection
    data class OfClip(val id: Long) : Selection
    data class OfLayer(val id: Long) : Selection

    /** [clipId] klibi ile solundaki bitişik klip arasındaki kesme. */
    data class OfCut(val clipId: Long) : Selection
}

/**
 * Düzenleyicinin durumu: görünen proje, geçmiş ve seçim. Parmak hareketleri [drag] ile sürer ve
 * [finishDrag] ile tek geri alma adımı olur; [cancelDrag] onları geri alır. [onChange] proje ya da seçim
 * değişince çağrılır.
 */
class EditSession(project: Project, private val onChange: () -> Unit) {
    private val history = History(project)
    private var dragOwner: Any? = null

    var project = project
        private set

    var selection: Selection = Selection.None
        private set

    /** Kaydedilmemiş bir hareket sürüyor. */
    val isDragging: Boolean get() = project !== history.current

    val canUndo: Boolean get() = history.canUndo || isDragging
    val canRedo: Boolean get() = history.canRedo && !isDragging

    /** Tek adımlık düzenleme; bir şey değişmediyse false. */
    fun edit(change: (Project) -> Project): Boolean {
        finishDrag()
        val next = change(project)
        if (next == project) return false
        history.commit(next)
        show(next, selection)
        return true
    }

    /** Yeni öğe oluşturan düzenleme; oluşan klip ya da katman seçilir. */
    fun create(change: (Project) -> Created?): Boolean {
        finishDrag()
        val created = change(project) ?: return false
        history.commit(created.project)
        val isLayer = created.project.layer(created.id) != null
        show(created.project, if (isLayer) Selection.OfLayer(created.id) else Selection.OfClip(created.id))
        return true
    }

    /**
     * Süren hareketin yeni hali. [change] her seferinde hareketin başındaki projeye uygulanır.
     * [owner] değişirse (metin yazarken sürgüye dokunmak gibi) önceki hareket önce tamamlanır.
     */
    fun drag(owner: Any, change: (Project) -> Project) {
        if (owner !== dragOwner) finishDrag()
        dragOwner = owner
        show(change(history.current), selection)
    }

    fun finishDrag() {
        dragOwner = null
        if (!isDragging) return
        history.commit(project)
        project = history.current
    }

    /** [owner] hareketi yarıda kesildi: hiç olmamış gibi geri alınır. Başkasının süren işine dokunmaz. */
    fun cancelDrag(owner: Any) {
        if (owner === dragOwner && isDragging) show(history.current, selection)
    }

    fun undo() {
        finishDrag()
        show(history.undo(), selection)
    }

    fun redo() {
        finishDrag()
        show(history.redo(), selection)
    }

    fun select(selection: Selection) {
        if (selection != this.selection) finishDrag()
        show(project, selection)
    }

    private fun show(next: Project, wanted: Selection) {
        val valid = if (next.has(wanted)) wanted else Selection.None
        if (next === project && valid == selection) return
        project = next
        selection = valid
        onChange()
    }

    private fun Project.has(selection: Selection): Boolean = when (selection) {
        Selection.None -> true
        is Selection.OfClip -> findClip(selection.id) != null
        is Selection.OfLayer -> layer(selection.id) != null
        is Selection.OfCut -> {
            val clip = findClip(selection.clipId)
            clip != null && layerOf(clip.id)!!.clips.any { it.end == clip.start }
        }
    }
}

/** Bütün klip başları ve sonları ile projenin başı, sıralı. */
fun Project.cutPoints(): List<Int> =
    layers.flatMapTo(sortedSetOf(0)) { layer -> layer.clips.flatMap { listOf(it.start, it.end) } }.toList()

fun Project.nextCut(frame: Int): Int = cutPoints().firstOrNull { it > frame } ?: maxOf(frame, duration)

fun Project.previousCut(frame: Int): Int = cutPoints().lastOrNull { it < frame } ?: 0
