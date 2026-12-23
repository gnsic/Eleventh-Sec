package com.gnsic.eleventhsec.export

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.IOException

/**
 * Cihazın galerisindeki "Eleventh Sec" klasörü. Dosya [publish] çağrılana kadar başka hiçbir yerde
 * görünmez; yarım kalırsa silinir.
 */
@SuppressLint("ApplySharedPref") // [unfinished] diskteki dosyayla aynı anda değişmeli: geç yazılırsa bitmiş video silinir.
class Gallery(private val context: Context) {
    private val resolver = context.contentResolver

    private val store = context.getSharedPreferences("export", Context.MODE_PRIVATE)

    /** Yazılmakta olan dosya. Süreç aniden kapatılırsa bir sonraki açılışta silinebilsin diye diskte tutulur. */
    val unfinished: Uri? get() = store.getString(KEY, null)?.let(Uri::parse)

    /** [name]: uzantısız ad. Aynı adda dosya varsa sistem sonuna numara ekler. */
    fun create(name: String): Uri {
        unfinished?.let(::discard)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$name.mp4")
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: throw IOException("galeri kaydı açılamadı")
        store.edit().putString(KEY, uri.toString()).commit()
        return uri
    }

    fun publish(uri: Uri) {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        forget(uri)
    }

    /** Önceki süreçten kalan [unfinished] dosyasını siler; süreç tam yayımladıktan sonra öldüyse video kalır. */
    fun discard(uri: Uri) = if (isPublished(uri)) forget(uri) else delete(uri)

    private fun isPublished(uri: Uri): Boolean =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) == 0 } == true

    fun delete(uri: Uri) {
        try {
            resolver.delete(uri, null, null)
        } catch (_: SecurityException) {
            // Kayıt zaten yok: Android 10 bunu "erişim yok" diye bildirir. Unutmak yeterli.
        }
        forget(uri)
    }

    private fun forget(uri: Uri) {
        if (unfinished == uri) store.edit().remove(KEY).commit()
    }

    /** Galerideki dosya adı, uzantısıyla. */
    fun name(uri: Uri): String =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }.orEmpty()

    /** Videoların yazıldığı bölümdeki boş yer, bayt. Önceden yer ayrılmadığından silinebilir önbellekler sayılmaz. */
    @SuppressLint("UsableSpace")
    fun freeSpace(): Long = context.getExternalFilesDir(null)?.usableSpace ?: Long.MAX_VALUE

    private companion object {
        const val KEY = "unfinished"
        val FOLDER = Environment.DIRECTORY_MOVIES + "/Eleventh Sec"
    }
}
