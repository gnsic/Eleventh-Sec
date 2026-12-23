package com.gnsic.eleventhsec.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.gnsic.eleventhsec.core.io.ProjectStore
import com.gnsic.eleventhsec.core.model.Project
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/** Uygulamanın tek proje deposu ve onun iş parçacığı; yazmalar sırayla yapılır. */
class Projects private constructor(private val context: Context) {
    val store = ProjectStore(File(context.filesDir, "projects"))
    val io = Executors.newSingleThreadExecutor()!!

    /** Hiçbir projenin kullanmadığı dosya izinlerini bırakır; sistemin verdiği izin sayısı sınırlıdır. */
    fun releaseUnused() {
        val used = store.usedUris() ?: return
        for (grant in context.contentResolver.persistedUriPermissions) {
            if (grant.uri.toString() in used) continue
            context.contentResolver.releasePersistableUriPermission(grant.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Dosya hâlâ yerinde ve okunabilir mi? Diske dokunur, arka planda çağrılmalı. */
    fun canRead(uri: String): Boolean = try {
        context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")?.use { true } ?: false
    } catch (_: Exception) {
        // Sağlayıcılar silinmiş dosyada türlü türlü hata fırlatır; hepsi "okunamıyor" demektir.
        false
    }

    companion object {
        @SuppressLint("StaticFieldLeak") // Uygulama bağlamı tutulur; o da süreçle aynı ömürde.
        @Volatile
        private var instance: Projects? = null

        fun of(context: Context): Projects = instance ?: synchronized(this) {
            instance ?: Projects(context.applicationContext).also { instance = it }
        }
    }
}

/** Projeyi değişikliklerden kısa süre sonra kendiliğinden kaydeder. Ana iş parçacığından kullanılır. */
class AutoSave(private val projects: Projects, private val onError: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())

    /** Henüz diske ulaşmamış son hal; yazılamazsa sonraki [save] ya da [flush] yeniden dener. */
    private val pending = AtomicReference<Project?>()
    private val later = Runnable(::save)

    fun changed(project: Project) {
        pending.set(project)
        main.removeCallbacks(later)
        main.postDelayed(later, DELAY_MS)
    }

    /** Bekleyen kaydı bitirir; ekran kapanırken çağrılır. */
    fun flush() {
        save()
        try {
            projects.io.submit {}.get(2, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            // Disk yavaş; kayıt arkada sürüyor. Daha fazla beklemek ekranı dondurur.
        }
    }

    /** Bekleyen kaydı gecikmeden sıraya koyar; bitmesini beklemez. */
    fun save() {
        main.removeCallbacks(later)
        if (pending.get() == null) return
        projects.io.execute {
            val project = pending.get() ?: return@execute
            try {
                projects.store.save(project)
                // Yazarken yeni bir düzenleme geldiyse o beklemeyi sürdürür.
                pending.compareAndSet(project, null)
            } catch (_: IOException) {
                main.post(onError)
            }
        }
    }

    private companion object {
        const val DELAY_MS = 500L
    }
}
