package com.gnsic.eleventhsec.export

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import com.gnsic.eleventhsec.R
import com.gnsic.eleventhsec.core.io.fileName
import com.gnsic.eleventhsec.core.time.remainingMs
import java.io.IOException
import kotlin.concurrent.thread

/** [Exports.job] işini yürütür; uygulama arka plana geçse ya da ekran kapansa da sürer. */
class ExportService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var notifications: NotificationManager
    private lateinit var awake: PowerManager.WakeLock

    private var current: ExportJob? = null
    private var lastStart = 0
    private var timedOut = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.export_channel), NotificationManager.IMPORTANCE_LOW),
        )
        awake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "eleventhsec:export")
        awake.setReferenceCounted(false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == ACTION_CANCEL) {
            current?.cancel()
            if (current == null) stopSelf(startId)
        } else if (current == null) {
            begin()
        }
        // İptal edilen iş henüz toparlanıyorsa yenisi end() içinde başlar.
        return START_NOT_STICKY
    }

    private fun begin() {
        val job = Exports.job ?: return stopSelf()
        current = job
        timedOut = false
        notifications.cancel(RESULT_ID)
        try {
            startForeground(
                PROGRESS_ID, progress(job, ExportState.Running(0f, null)),
                if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
                else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (e: IllegalStateException) {
            // Android 12 ve sonrası: uygulama arka planda kaldıysa ya da günlük süre dolduysa izin verilmez.
            Log.e("ExportService", "hizmet ön plana alınamadı", e)
            return end(job, ExportState.Failed(ExportFailure.OTHER, e.message.orEmpty()))
        }
        awake.acquire(LIMIT_MS)
        thread(name = "export") {
            val result = work(job)
            main.post { end(job, result) }
        }
    }

    private fun end(job: ExportJob, result: ExportState) {
        awake.release()
        val stopped = timedOut && result == ExportState.Cancelled
        job.state = if (stopped) ExportState.Failed(ExportFailure.TIME_LIMIT, "") else result
        if (job.onChange == null) announce(job)
        current = null
        val next = Exports.job
        if (next != null && next !== job) return begin()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStart)
    }

    /** Android 15 ve sonrası: arka plan süresi doldu, hizmet birkaç saniye içinde bitmeli. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        timedOut = true
        current?.cancel()
        stopSelf()
    }

    // --- iş (arka plan iş parçacığı) ----------------------------------------

    private fun work(job: ExportJob): ExportState = try {
        export(job)
    } catch (_: ExportCancelled) {
        ExportState.Cancelled
    } catch (e: Exception) {
        Log.e("ExportService", "dışa aktarılamadı", e)
        when {
            e is ExportException && e.reason != ExportFailure.OTHER -> ExportState.Failed(e.reason, e.detail)
            Gallery(this).freeSpace() < Exporter.LEAST_SPACE -> ExportState.Failed(ExportFailure.NO_SPACE, "")
            else -> ExportState.Failed(ExportFailure.OTHER, (e as? ExportException)?.detail ?: e.message ?: e.javaClass.simpleName)
        }
    }

    private fun export(job: ExportJob): ExportState {
        val gallery = Gallery(this)
        val uri = gallery.create(fileName(job.project.name))
        var finished = false
        try {
            var missing = 0
            var bytes = 0L
            val file = contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("galeri dosyası açılamadı")
            file.use {
                val exporter = Exporter(this, job.project, job.settings, file.fileDescriptor)
                job.attach(exporter)
                missing = exporter.run(Reporter(job)).missingFrames
                bytes = file.statSize
            }
            gallery.publish(uri)
            finished = true
            return ExportState.Done(uri, gallery.name(uri), bytes, missing)
        } finally {
            if (!finished) gallery.delete(uri)
        }
    }

    /** Her kareyi değil, gözün izleyebileceği kadarını bildirir. */
    private inner class Reporter(private val job: ExportJob) : (Float) -> Unit {
        private val started = SystemClock.elapsedRealtime()
        private var shown = 0L
        private var notified = started

        override fun invoke(fraction: Float) {
            val now = SystemClock.elapsedRealtime()
            if (now - shown < SHOW_EVERY_MS) return
            shown = now
            val notify = now - notified >= NOTIFY_EVERY_MS
            if (notify) notified = now
            val state = ExportState.Running(fraction, remainingMs(now - started, fraction))
            main.post {
                if (job.state !is ExportState.Running || job.isCancelled) return@post
                job.state = state
                if (notify) notifications.notify(PROGRESS_ID, progress(job, state))
            }
        }
    }

    // --- bildirimler --------------------------------------------------------

    private fun progress(job: ExportJob, state: ExportState.Running): Notification {
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ExportService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return notification(getString(R.string.exporting), job.project.name, openApp())
            .setProgress(1000, (state.fraction * 1000).toInt(), false)
            .setSubText(state.remainingMs?.let { DateUtils.formatElapsedTime(it / 1000) })
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(Notification.Action.Builder(null, getString(android.R.string.cancel), cancel).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    /** Pencere kapalıyken ya da uygulama arka plandayken biten işin sonucu. */
    private fun announce(job: ExportJob) {
        val (title, text, open) = when (val state = job.state) {
            is ExportState.Done -> Triple(getString(R.string.exported), state.name, openVideo(state.uri))
            is ExportState.Failed -> Triple(getString(R.string.export_failed), describe(state), openApp())
            else -> return
        }
        notifications.notify(RESULT_ID, notification(title, text, open).setAutoCancel(true).build())
        Toast.makeText(this, title, Toast.LENGTH_LONG).show()
    }

    private fun notification(title: String, text: String, open: PendingIntent?) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(getColor(R.color.accent))
        .setContentTitle(title)
        .setContentText(text)
        .setContentIntent(open)
        .setShowWhen(false)

    private fun openApp(): PendingIntent? = packageManager.getLaunchIntentForPackage(packageName)?.let {
        PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun openVideo(uri: Uri): PendingIntent = PendingIntent.getActivity(
        this, 2, viewVideo(uri), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val RESULT_ID = 2
        private const val PROGRESS_ID = 1
        private const val CHANNEL = "export"
        private const val ACTION_CANCEL = "com.gnsic.eleventhsec.CANCEL_EXPORT"
        private const val SHOW_EVERY_MS = 100L
        private const val NOTIFY_EVERY_MS = 1_000L

        /** Android'in medya işleme için izin verdiği en uzun süre. */
        private const val LIMIT_MS = 6 * 60 * 60 * 1000L

        fun viewVideo(uri: Uri): Intent =
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
