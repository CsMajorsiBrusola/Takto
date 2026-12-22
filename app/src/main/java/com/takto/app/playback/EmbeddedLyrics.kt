package com.takto.app.playback

internal fun decodeId3Lyrics(bytes: ByteArray): String? {
    if (bytes.size < 5) return null
    val encoding = bytes[0].toInt()
    val charset = when (encoding) {
        0 -> Charsets.ISO_8859_1
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> return null
    }
    val width = if (encoding == 1 || encoding == 2) 2 else 1
    // Skip the encoding byte, language, and terminated content descriptor.
    var cursor = 4
    while (cursor + width <= bytes.size) {
        if (bytes[cursor] == 0.toByte() && (width == 1 || bytes[cursor + 1] == 0.toByte())) {
            return bytes.decodeUsing(charset, cursor + width)
        }
        cursor += width
    }
    return null
}

private fun ByteArray.decodeUsing(charset: java.nio.charset.Charset, start: Int): String? =
    String(this, start, size - start, charset).trim('\u0000', '\r', '\n').takeIf(String::isNotBlank)
