package com.gnsic.eleventhsec.core.io

import com.gnsic.eleventhsec.core.model.Project
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/** Projeleri [folder] içinde birer JSON dosyası olarak saklar. Yarıda kalan yazma eski dosyayı bozmaz. */
class ProjectStore(private val folder: File) {

    /** [project] null ise dosya okunamıyor demektir. */
    class Entry(val id: String, val project: Project?, val modified: Long)

    /** Son değişenden başlayarak bütün projeler. */
    fun list(): List<Entry> = files().map { file ->
        val project = try {
            ProjectJson.decode(file.readText())
        } catch (_: IOException) {
            null
        }
        Entry(file.name.removeSuffix(SUFFIX), project, file.lastModified())
    }.sortedByDescending { it.modified }

    /** Sürmekte olan bir kayıt varsa bitmesini bekler. */
    @Synchronized
    fun load(id: String): Project = ProjectJson.decode(file(id).readText())

    @Synchronized
    fun save(project: Project) {
        folder.mkdirs()
        val temp = File(folder, project.id + SUFFIX + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(ProjectJson.encode(project).toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(file(project.id))) throw IOException("proje kaydedilemedi: ${project.id}")
    }

    fun delete(id: String) {
        file(id).delete()
    }

    /** Adı, dosyanın o anki haline yazar; ekrandaki eski bir kopya son düzenlemeleri ezemez. */
    fun rename(id: String, name: String) = save(load(id).copy(name = name))

    fun duplicate(id: String, name: String): Project = load(id).copy(id = newId(), name = name).also(::save)

    /** Projelerin başvurduğu bütün dosya adresleri; okunamayan bir proje varsa bilinemez (null). */
    fun usedUris(): Set<String>? {
        val used = HashSet<String>()
        for (entry in list()) (entry.project ?: return null).assets.values.mapTo(used) { it.uri }
        return used
    }

    private fun files(): List<File> = folder.listFiles { file -> file.name.endsWith(SUFFIX) }.orEmpty().toList()

    private fun file(id: String) = File(folder, id + SUFFIX)

    companion object {
        private const val SUFFIX = ".json"

        fun newId(): String = UUID.randomUUID().toString()
    }
}
