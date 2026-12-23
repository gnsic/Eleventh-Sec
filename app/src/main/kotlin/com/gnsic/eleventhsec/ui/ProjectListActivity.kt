package com.gnsic.eleventhsec.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.io.ProjectStore
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.data.Projects
import com.gnsic.eleventhsec.export.Exports
import com.gnsic.eleventhsec.export.Gallery
import com.gnsic.eleventhsec.ui.editor.EditorActivity
import com.gnsic.eleventhsec.ui.editor.spec
import java.io.IOException

/** Açılış ekranı: projeler, son düzenlenenden başlayarak. */
class ProjectListActivity : Activity() {
    private lateinit var projects: Projects
    private var entries: List<ProjectStore.Entry> = emptyList()
    private lateinit var empty: View

    /** Düzenleyici açılıyor. Art arda iki dokunuş, birbirinin kaydını ezen iki düzenleyici açmamalı. */
    private var opening = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // Dosya yöneticisinden "Aç" ile başlatılan uygulamada simgeye dokunmak bu ekranı düzenleyicinin üstüne açar.
        if (!isTaskRoot && intent.hasCategory(Intent.CATEGORY_LAUNCHER) && intent.action == Intent.ACTION_MAIN) {
            finish()
            return
        }
        projects = Projects.of(this)
        cleanUp()
        val list = ListView(this).apply {
            adapter = rows
            divider = null
            setOnItemClickListener { _, _, position, _ -> open(entries[position]) }
        }
        empty = label(getString(R.string.no_projects), color = getColor(R.color.dim)).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        setPaddedContent(column {
            add(row {
                setPadding(dp(16), 0, dp(8), 0)
                add(label(getString(R.string.app_name), size = 18f), 0, WRAP_CONTENT, 1f)
                add(primaryButton(getString(R.string.new_project)) { create() })
            }, MATCH_PARENT, dp(56))
            add(divider(), MATCH_PARENT, 1)
            add(FrameLayout(context).apply {
                addView(list, MATCH_PARENT, MATCH_PARENT)
                addView(empty, MATCH_PARENT, MATCH_PARENT)
            }, MATCH_PARENT, 0, 1f)
        })
    }

    override fun onStart() {
        super.onStart()
        if (!isFinishing) change {}
    }

    override fun onResume() {
        super.onResume()
        opening = false
    }

    /** Önceki süreç dışa aktarırken kapatıldıysa kalan yarım dosyayı ve artık kullanılmayan dosya izinlerini siler. */
    private fun cleanUp() {
        // Süren işin dosyası yarım kalmış değil, yazılıyordur; projesi silinmişse bile medyasına erişmesi gerekir.
        if (Exports.running != null) return
        val gallery = Gallery(applicationContext)
        val leftover = gallery.unfinished
        projects.io.execute {
            leftover?.let(gallery::discard)
            projects.releaseUnused()
        }
    }

    /** [work] arka planda biter, sonra liste yenilenir. */
    private fun change(work: () -> Unit) = projects.io.execute {
        val failed = try {
            work()
            false
        } catch (_: IOException) {
            true
        }
        val list = projects.store.list()
        runOnUiThread {
            entries = list
            empty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            rows.notifyDataSetChanged()
            if (failed) toast(R.string.save_failed)
        }
    }

    private fun create() {
        val taken = entries.mapNotNull { it.project?.name }.toSet()
        val name = generateSequence(1) { it + 1 }.map { getString(R.string.project_name, it) }.first { it !in taken }
        NewProjectDialog(this, name) { project -> change { projects.store.save(project); runOnUiThread { edit(project.id) } } }.show()
    }

    private fun open(entry: ProjectStore.Entry) {
        if (entry.project == null) toast(R.string.project_unreadable) else edit(entry.id)
    }

    private fun edit(id: String) {
        if (opening) return
        opening = true
        startActivity(EditorActivity.intent(this, id))
    }

    private fun menu(anchor: View, entry: ProjectStore.Entry) {
        PopupMenu(this, anchor).apply {
            val project = entry.project
            if (project != null) {
                menu.add(R.string.rename).setOnMenuItemClickListener { rename(project) }
                menu.add(R.string.duplicate).setOnMenuItemClickListener {
                    change { projects.store.duplicate(entry.id, getString(R.string.copy_name, project.name)) }
                    true
                }
            }
            menu.add(R.string.delete).setOnMenuItemClickListener { delete(entry) }
        }.show()
    }

    private fun rename(project: Project): Boolean {
        askValue(getString(R.string.rename), project.name, getString(R.string.name_error), InputType.TYPE_CLASS_TEXT, { it.ifEmpty { null } }) { name ->
            change { projects.store.rename(project.id, name) }
        }
        return true
    }

    private fun delete(entry: ProjectStore.Entry): Boolean {
        confirm(getString(R.string.delete_project, entry.project?.name ?: entry.id), R.string.delete) {
            // Silinen proje o sırada dışa aktarılıyor olabilir; dosyalarına erişim iş bitmeden bırakılmaz.
            val exporting = Exports.running != null
            change {
                projects.store.delete(entry.id)
                if (!exporting) projects.releaseUnused()
            }
        }
        return true
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private val rows = object : BaseAdapter() {
        override fun getCount() = entries.size
        override fun getItem(position: Int) = entries[position]
        override fun getItemId(position: Int) = entries[position].id.hashCode().toLong()
        override fun hasStableIds() = true

        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val view = old ?: Row()
            (view as Row).show(entries[position])
            return view
        }
    }

    private inner class Row : LinearLayout(this) {
        private val name: TextView = context.label(size = 16f).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        private val details = context.label(size = 13f, color = context.getColor(R.color.dim)).apply { setPadding(0, dp(6), 0, 0) }
        private val more = context.iconButton(R.drawable.ic_more, R.string.more) {}

        init {
            gravity = Gravity.CENTER_VERTICAL
            // Satırın kendisi tıklanabilsin diye düğme odağı almaz.
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            setPadding(dp(16), dp(8), dp(4), dp(8))
            add(context.column {
                add(name)
                add(details)
            }, 0, WRAP_CONTENT, 1f)
            add(more)
        }

        fun show(entry: ProjectStore.Entry) {
            val project = entry.project
            val date = DateUtils.formatDateTime(
                context, entry.modified, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
            )
            name.text = project?.name ?: getString(R.string.project_unreadable)
            details.text = if (project == null) date else "${spec(project)}  ·  ${project.frameRate.timecode(project.duration)}  ·  $date"
            more.setOnClickListener { menu(it, entry) }
        }
    }
}
