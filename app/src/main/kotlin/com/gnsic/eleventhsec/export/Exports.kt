package com.gnsic.eleventhsec.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.model.Project

/** Bir dışa aktarmanın durumu. */
sealed interface ExportState {
    /** [remainingMs]: tahmin için henüz erkense null. */
    class Running(val fraction: Float, val remainingMs: Long?) : ExportState

    class Done(val uri: Uri, val name: String, val bytes: Long, val missingFrames: Int) : ExportState

    class Failed(val reason: ExportFailure, val detail: String) : ExportState

    data object Cancelled : ExportState
}

/** Projenin o anki halinin dışa aktarılması; sonradan yapılan düzenlemeler onu etkilemez. Ana iş parçacığından kullanılır. */
class ExportJob internal constructor(val project: Project, val settings: ExportSettings) {
    var state: ExportState = ExportState.Running(0f, null)
        internal set(value) {
            field = value
            onChange?.invoke()
        }

    /** Durumu gösteren pencere. Boşken sonuç bildirimle duyurulur. */
    var onChange: (() -> Unit)? = null

    @Volatile
    var isCancelled = false
        private set

    @Volatile
    private var exporter: Exporter? = null

    fun cancel() {
        isCancelled = true
        exporter?.cancel()
    }

    internal fun attach(exporter: Exporter) {
        this.exporter = exporter
        if (isCancelled) exporter.cancel()
    }
}

/** Uygulamanın dışa aktarma işi; aynı anda tek iş yürür. [ExportService] işi buradan alır. */
object Exports {
    /** Süren ya da en son biten iş. */
    var job: ExportJob? = null
        private set

    /** Süren iş; iptal edilmişse, dosyasını toplaması bitmemiş olsa da null. */
    val running: ExportJob? get() = job?.takeIf { it.state is ExportState.Running && !it.isCancelled }

    /** Uygulama ekrandayken çağrılmalı; Android arka plandan hizmet başlatmaya izin vermez. */
    fun start(context: Context, project: Project, settings: ExportSettings): ExportJob {
        check(running == null) { "zaten dışa aktarılıyor" }
        val job = ExportJob(project, settings)
        this.job = job
        try {
            context.startForegroundService(Intent(context, ExportService::class.java))
        } catch (e: IllegalStateException) {
            job.state = ExportState.Failed(ExportFailure.OTHER, e.message.orEmpty())
        }
        return job
    }
}

/** Hatanın kullanıcıya söylenecek hali. */
fun Context.describe(failure: ExportState.Failed): String = when (failure.reason) {
    ExportFailure.NO_ENCODER -> getString(R.string.export_error_encoder, failure.detail)
    ExportFailure.MEDIA_UNAVAILABLE -> getString(R.string.export_error_media, failure.detail)
    ExportFailure.SOUND_UNSUPPORTED -> getString(R.string.export_error_sound, failure.detail)
    ExportFailure.NO_SPACE -> getString(R.string.export_error_space)
    ExportFailure.TOO_LARGE -> getString(R.string.export_error_large)
    ExportFailure.TIME_LIMIT -> getString(R.string.export_error_time)
    ExportFailure.EMPTY_PROJECT, ExportFailure.OTHER -> getString(R.string.export_error_other, failure.detail)
}
