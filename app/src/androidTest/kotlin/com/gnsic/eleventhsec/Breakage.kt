package com.gnsic.eleventhsec

import com.gnsic.eleventhsec.media.AudioFeed
import com.gnsic.eleventhsec.media.VideoDecoder

/** Çözücüleri çalışırken bozar: elindeki dosya kapanır, sıradaki okuma gerçek kodek hatası gibi IllegalStateException fırlatır. */
object Breakage {
    fun videoDecoders(within: Any): List<VideoDecoder> = find(within, VideoDecoder::class.java)

    fun audioFeeds(within: Any): List<AudioFeed> = find(within, AudioFeed::class.java)

    fun kill(decoder: Any) {
        val track = decoder.javaClass.getDeclaredField("track").apply { isAccessible = true }
        (track.get(decoder) as AutoCloseable).close()
    }

    /** [root] nesnesinden, uygulamanın kendi sınıfları ve koleksiyonlar izlenerek ulaşılan bütün [type] nesneleri. */
    private fun <T : Any> find(root: Any, type: Class<T>): List<T> {
        val found = LinkedHashSet<T>()
        val seen = HashSet<Int>()
        fun visit(value: Any?) {
            when {
                value == null || !seen.add(System.identityHashCode(value)) -> return
                type.isInstance(value) -> found += type.cast(value)!!
                value is Map<*, *> -> value.values.toList().forEach(::visit)
                value is Iterable<*> -> value.toList().forEach(::visit)
                value.javaClass.name.startsWith("com.gnsic.") -> for (field in value.javaClass.declaredFields) {
                    if (field.type.isPrimitive) continue
                    field.isAccessible = true
                    visit(field.get(value))
                }
            }
        }
        visit(root)
        return found.toList()
    }
}
