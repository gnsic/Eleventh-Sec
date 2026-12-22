package com.gnsic.eleventhsec.core.io

/** Dosya sistemi 255 bayta izin verir; kalanı uzantı ve "(2)" gibi ekler içindir. */
private const val MAX_BYTES = 200

private val FORBIDDEN = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

/** Proje adından her dosya sisteminin kabul ettiği, uzantısız bir dosya adı. */
fun fileName(title: String): String {
    val name = title.replace(FORBIDDEN, "_").trim { it == '.' || it.isWhitespace() }.ifEmpty { "video" }
    val short = StringBuilder()
    var bytes = 0
    for (codePoint in name.codePoints()) {
        val character = String(Character.toChars(codePoint))
        bytes += character.toByteArray().size
        if (bytes > MAX_BYTES) break
        short.append(character)
    }
    return short.toString()
}
