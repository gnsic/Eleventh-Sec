package com.gnsic.eleventhsec.ui.editor

import com.gnsic.eleventhsec.core.edit.EditSession
import com.gnsic.eleventhsec.core.edit.Selection
import com.gnsic.eleventhsec.core.model.Clip
import com.gnsic.eleventhsec.core.model.LayerKind
import com.gnsic.eleventhsec.core.model.Project

/** Düzenleyici ekranının, araç çubuğu ve panellerin gördüğü yüzü. */
interface Editor {
    val session: EditSession

    /** Kafanın durduğu kare. */
    val frame: Int

    /** Yerinde bulunamayan dosyalar. */
    val missing: Set<Long>

    fun pause()

    fun seek(frame: Int)

    /** [from] ile [to] arasını bir kez oynatır, sonra [back] karesine döner. */
    fun playOnce(from: Int, to: Int, back: Int)

    /** Dosya seçtirip kafanın yerine, [layerId] verilmişse o katmana ekler. */
    fun addMedia(kind: LayerKind, layerId: Long?)

    fun addText(layerId: Long?)

    /** Bulunamayan [assetId] dosyasının yenisini seçtirir. */
    fun relink(assetId: Long)

    val project: Project get() = session.project

    val clip: Clip? get() = (session.selection as? Selection.OfClip)?.let { project.findClip(it.id) }
}
