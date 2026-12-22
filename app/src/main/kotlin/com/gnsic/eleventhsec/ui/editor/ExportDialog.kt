package com.gnsic.eleventhsec.ui.editor

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.model.Project
import com.gnsic.eleventhsec.export.ExportCodec
import com.gnsic.eleventhsec.export.ExportFailure
import com.gnsic.eleventhsec.export.ExportJob
import com.gnsic.eleventhsec.export.ExportQuality
import com.gnsic.eleventhsec.export.ExportService
import com.gnsic.eleventhsec.export.ExportSettings
import com.gnsic.eleventhsec.export.ExportState
import com.gnsic.eleventhsec.export.Exporter
import com.gnsic.eleventhsec.export.Exports
import com.gnsic.eleventhsec.export.Gallery
import com.gnsic.eleventhsec.export.describe
import com.gnsic.eleventhsec.ui.Chips
import com.gnsic.eleventhsec.ui.add
import com.gnsic.eleventhsec.ui.column
import com.gnsic.eleventhsec.ui.dp
import com.gnsic.eleventhsec.ui.label
import kotlin.math.roundToInt

/**
 * Dışa aktarma ayarlarını sorar, sonra ilerlemeyi ve sonucu gösterir. Kapatılması işi durdurmaz.
 * [onStart]: iş başlamak üzere; önizleme çözücüleri bırakabilir.
 */
class ExportDialog(private val activity: Activity, private val onStart: () -> Unit) {
    private var dialog: AlertDialog? = null

    /** Penceresi açık olan iş ve onu çizen işlev. */
    private var watched: ExportJob? = null
    private var render: () -> Unit = {}

    private val saved = activity.getSharedPreferences("export_settings", Context.MODE_PRIVATE)

    /** [lost]: projedeki bulunamayan dosyaların adları. Süren bir iş varsa ayarlar yerine o gösterilir. */
    fun show(project: Project, lost: List<String>) {
        val running = Exports.running
        val codecs = ExportCodec.entries.filter { ExportSettings.isSupported(it, project.width, project.height) }
        when {
            running != null -> watch(running)
            lost.isNotEmpty() -> fail(ExportState.Failed(ExportFailure.MEDIA_UNAVAILABLE, lost.joinToString()))
            codecs.isEmpty() -> fail(ExportState.Failed(ExportFailure.NO_ENCODER, "${project.width}×${project.height}"))
            else -> ask(project, codecs)
        }
    }

    /** Ekran görünmez oldu; bu arada biten iş bildirimle duyurulur. */
    fun pause() {
        watched?.onChange = null
    }

    fun resume() {
        val job = watched ?: return
        job.onChange = render
        if (job.state !is ExportState.Running) {
            activity.getSystemService(NotificationManager::class.java).cancel(ExportService.RESULT_ID)
        }
        render()
    }

    fun close() {
        dialog?.dismiss()
    }

    // --- ayarlar ------------------------------------------------------------

    private fun ask(project: Project, codecs: List<ExportCodec>) {
        var settings = ExportSettings(
            codecs.firstOrNull { it.name == saved.getString(CODEC, null) } ?: codecs.first(),
            ExportQuality.entries.firstOrNull { it.name == saved.getString(QUALITY, null) } ?: ExportQuality.MEDIUM,
        )
        val free = Gallery(activity).freeSpace()
        val summary = activity.label(size = 13f, color = activity.getColor(R.color.dim)).apply { setPadding(0, dp(12), 0, 0) }
        val warning = activity.label(size = 13f, color = activity.getColor(R.color.danger)).apply { setPadding(0, dp(8), 0, 0) }
        var refresh = {}
        val codecChips = Chips(activity, codecs.map { it to it.title }) { settings = settings.copy(codec = it); refresh() }
        val qualityChips = Chips(activity, ExportQuality.entries.map { it to activity.getString(it.title) }) {
            settings = settings.copy(quality = it)
            refresh()
        }
        refresh = {
            codecChips.selected = setOf(settings.codec)
            qualityChips.selected = setOf(settings.quality)
            val bytes = settings.estimate(project)
            val length = project.frameRate.timecode(project.duration)
            summary.text = activity.getString(R.string.export_summary, activity.spec(project), length, size(bytes))
            val tooLarge = bytes > Exporter.LARGEST_FILE
            warning.text = if (tooLarge) activity.getString(R.string.export_error_large)
            else activity.getString(R.string.export_low_space, size(free))
            warning.visibility = if (tooLarge || free < bytes * 11 / 10 + Exporter.LEAST_SPACE) View.VISIBLE else View.GONE
            dialog!!.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = !tooLarge
        }
        val content = activity.column {
            setPadding(dp(20), dp(4), dp(20), dp(4))
            section(R.string.export_format)
            add(codecChips, MATCH_PARENT)
            if (codecs.size > 1) add(hint(R.string.export_hint))
            section(R.string.export_quality)
            add(qualityChips, MATCH_PARENT)
            add(summary, MATCH_PARENT)
            add(warning, MATCH_PARENT)
        }
        replace(
            AlertDialog.Builder(activity).setTitle(R.string.export)
                .setView(ScrollView(activity).apply { addView(content) })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.export) { _, _ ->
                    saved.edit().putString(CODEC, settings.codec.name).putString(QUALITY, settings.quality.name).apply()
                    onStart()
                    watch(Exports.start(activity, project, settings))
                },
        )
        refresh()
    }

    private fun LinearLayout.section(title: Int) =
        add(context.label(context.getString(title), size = 12f, color = context.getColor(R.color.dim)).apply { setPadding(0, dp(12), 0, dp(4)) })

    private fun LinearLayout.hint(text: Int) =
        context.label(context.getString(text), size = 12f, color = context.getColor(R.color.dim)).apply { setPadding(dp(3), dp(4), 0, 0) }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(activity, bytes)

    // --- ilerleme -----------------------------------------------------------

    private fun watch(job: ExportJob) {
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = STEPS }
        val status = activity.label(size = 13f, color = activity.getColor(R.color.dim))
        val content = activity.column {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            add(activity.label(job.project.name), MATCH_PARENT)
            add(bar, MATCH_PARENT, dp(32))
            add(status, MATCH_PARENT)
        }
        replace(
            AlertDialog.Builder(activity).setTitle(R.string.exporting).setView(content)
                .setNegativeButton(android.R.string.cancel) { _, _ -> job.cancel() }
                .setPositiveButton(R.string.export_hide, null),
        ) {
            job.onChange = null
            watched = null
        }
        watched = job
        render = {
            when (val state = job.state) {
                is ExportState.Running -> {
                    bar.progress = (state.fraction * STEPS).roundToInt()
                    status.text = describe(state)
                }
                is ExportState.Done -> succeed(state)
                is ExportState.Failed -> fail(state)
                ExportState.Cancelled -> close()
            }
        }
        job.onChange = render
        render()
    }

    private fun describe(state: ExportState.Running): String {
        val percent = activity.getString(R.string.percent, (state.fraction * 100).toInt().toString())
        val left = state.remainingMs ?: return percent
        return activity.getString(R.string.export_progress, percent, DateUtils.formatElapsedTime(left / 1000))
    }

    // --- sonuç --------------------------------------------------------------

    private fun succeed(state: ExportState.Done) {
        var text = activity.getString(R.string.export_saved, state.name, size(state.bytes))
        if (state.missingFrames > 0) text += "\n\n" + activity.resources.getQuantityString(R.plurals.export_missing_frames, state.missingFrames, state.missingFrames)
        replace(
            AlertDialog.Builder(activity).setTitle(R.string.exported).setMessage(text)
                .setPositiveButton(R.string.share) { _, _ -> share(state.uri) }
                .setNeutralButton(R.string.open) { _, _ -> open(state.uri) }
                .setNegativeButton(R.string.close_panel, null),
        )
    }

    private fun fail(state: ExportState.Failed) = replace(
        AlertDialog.Builder(activity).setTitle(R.string.export_failed).setMessage(activity.describe(state))
            .setPositiveButton(android.R.string.ok, null),
    )

    private fun share(uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        activity.startActivity(Intent.createChooser(send, null))
    }

    private fun open(uri: Uri) {
        val view = ExportService.viewVideo(uri)
        try {
            activity.startActivity(view)
        } catch (_: ActivityNotFoundException) {
            // Video oynatıcı yok; sistemin penceresi bunu söyler.
            activity.startActivity(Intent.createChooser(view, null))
        }
    }

    /** Açık pencerenin yerine yenisini koyar. [onClose] yalnızca o pencere kapanınca çağrılır. */
    private fun replace(next: AlertDialog.Builder, onClose: () -> Unit = {}) {
        dialog?.dismiss()
        dialog = next.create().apply {
            setCanceledOnTouchOutside(false)
            setOnDismissListener { onClose() }
            show()
        }
    }

    private val ExportCodec.title: String
        get() = when (this) {
            ExportCodec.H264 -> "H.264"
            ExportCodec.HEVC -> "H.265"
        }

    private val ExportQuality.title: Int
        get() = when (this) {
            ExportQuality.LOW -> R.string.quality_low
            ExportQuality.MEDIUM -> R.string.quality_medium
            ExportQuality.HIGH -> R.string.quality_high
        }

    private companion object {
        const val STEPS = 1000
        const val CODEC = "codec"
        const val QUALITY = "quality"
    }
}
