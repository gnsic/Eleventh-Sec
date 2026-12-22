package com.gnsic.eleventhsec.core.edit

import com.gnsic.eleventhsec.core.model.Project

/** Geri al / yinele. Proje değişmez olduğundan her adım yalnızca bir başvurudur; ortak parçalar paylaşılır. */
class History(initial: Project, private val limit: Int = 200) {
    private val past = ArrayDeque<Project>()
    private val future = ArrayDeque<Project>()

    var current: Project = initial
        private set

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    fun commit(project: Project) {
        if (project == current) return
        past.addLast(current)
        if (past.size > limit) past.removeFirst()
        future.clear()
        current = project
    }

    fun undo(): Project {
        past.removeLastOrNull()?.let {
            future.addLast(current)
            current = it
        }
        return current
    }

    fun redo(): Project {
        future.removeLastOrNull()?.let {
            past.addLast(current)
            current = it
        }
        return current
    }
}
