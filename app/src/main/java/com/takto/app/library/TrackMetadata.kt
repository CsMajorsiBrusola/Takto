package com.takto.app.library

import java.nio.charset.Charset

internal data class EmbeddedTags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val trackNumber: String? = null,
    val albumArtist: String? = null,
    val discNumber: String? = null,
    val genre: String? = null,
    val year: String? = null,
    val mimeType: String? = null,
)

internal data class IndexedTrackMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val displayName: String? = null,
    val year: Int? = null,
)

internal data class TrackMetadata(
    val title: String?,
    val artistCredit: ArtistCredit?,
    val album: String?,
    val trackNumber: Int?,
    val embedded: EmbeddedTags?,
    val indexed: IndexedTrackMetadata,
) {
    val artist: String? get() = artistCredit?.display
}

internal data class ArtistCredit(
    val raw: String,
    val identities: List<String>,
    val display: String,
)

internal object TrackMetadataResolver {
    // Increment when display metadata rules change so saved raw tags are resolved again.
    const val VERSION = 1

    private val audioExtensions = setOf(
        "3gp", "aac", "ac3", "aif", "aifc", "aiff", "alac", "amr", "ape", "caf", "dff",
        "dsf", "eac3", "flac", "m4a", "m4b", "mka", "mp2", "mp3", "mp4", "mpc",
        "oga", "ogg", "opus", "wav", "wave", "webm", "wma", "wv",
    )
    private val trackPrefix = Regex("""^([0-9]{1,3})(?:\s+[-–—]\s*|[-–—]\s+|\.\s+|_+)(\S.*)$""")
    private val paddedPrefix = Regex("""^(0[1-9])(?:\s+|[-–—]\s*)(\S.*)$""")
    private val artistSeparator = Regex("""\s+[-–—]\s+""")
    private const val windowsContinuation = """[\u0080-\u00BF€‚ƒ„…†‡ˆ‰Š‹ŒŽ‘’“”•–—˜™š›œžŸ]"""
    private val mojibake = Regex("(?:[ÂÃ]$windowsContinuation|â$windowsContinuation$windowsContinuation)")
    private val windows1252 = Charset.forName("windows-1252")

    fun resolve(indexed: IndexedTrackMetadata, embedded: EmbeddedTags?): TrackMetadata {
        val artist = parseArtistCredit(embedded?.artist) ?: parseArtistCredit(indexed.artist)
        val number = embedded?.trackNumber?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            // The legacy MediaStore TRACK column packs the disc number in the thousands.
            ?: indexed.trackNumber?.rem(1000)?.takeIf { it > 0 }
        val filename = indexed.displayName.validText()
        val basename = filename?.let(::stripAudioExtension)
        val embeddedTitle = embedded?.title.validText()
        val indexedTitle = indexed.title.validText()
        val taggedTitle = sequenceOf(embeddedTitle, indexedTitle).filterNotNull().firstOrNull {
            !it.equals(filename, ignoreCase = true) && !it.equals(basename, ignoreCase = true)
        }
        val title = taggedTitle?.let { normalizeTaggedTitle(it, artist, number) }
            ?: basename?.let { normalizeFilenameTitle(it, artist, number) }
        return TrackMetadata(
            title = title,
            artistCredit = artist,
            album = embedded?.album.validText() ?: indexed.album.validText(),
            trackNumber = number,
            embedded = embedded,
            indexed = indexed,
        )
    }

    private fun parseArtistCredit(raw: String?): ArtistCredit? {
        val original = raw ?: return null
        val text = original.validText() ?: return null
        val identities = if (';' in text) {
            text.split(';').mapNotNull { it.validText() }
        } else {
            listOf(text)
        }
        if (identities.isEmpty()) return null
        return ArtistCredit(original, identities, identities.singleOrNull() ?: identities.joinToString(", "))
    }

    private fun stripAudioExtension(filename: String): String? {
        val extension = filename.substringAfterLast('.', "").lowercase()
        return if (extension in audioExtensions) {
            filename.substringBeforeLast('.').trim().ifEmpty { null }
        } else {
            filename
        }
    }

    private fun normalizeFilenameTitle(basename: String, artist: ArtistCredit?, trackNumber: Int?): String {
        val withoutTrackNumber = stripTrackPrefix(basename, trackNumber, artist)
        val withoutArtist = stripRedundantArtist(withoutTrackNumber, artist)
        return if (withoutTrackNumber == basename && withoutArtist != basename) {
            stripTrackPrefix(withoutArtist, trackNumber, null)
        } else {
            withoutArtist
        }
    }

    private fun normalizeTaggedTitle(title: String, artist: ArtistCredit?, trackNumber: Int?): String {
        if (artist == null) return title
        val withoutNumber = stripTrackPrefix(title, trackNumber, artist)
        if (withoutNumber != title) {
            val withoutArtist = stripRedundantArtist(withoutNumber, artist)
            if (withoutArtist != withoutNumber) return withoutArtist
        }
        return if (artist.identities.size > 1) stripRedundantArtist(title, artist) else title
    }

    private fun stripTrackPrefix(title: String, trackNumber: Int?, artist: ArtistCredit?): String {
        val prefix = trackPrefix.matchEntire(title) ?: paddedPrefix.matchEntire(title)
        if (prefix == null) {
            // A space alone is ambiguous unless both the tag and the following artist corroborate it.
            val separator = title.indexOfFirst(Char::isWhitespace)
            if (trackNumber == null || artist == null || separator <= 0 ||
                title.substring(0, separator).toIntOrNull() != trackNumber
            ) return title
            val remainder = title.substring(separator).trimStart()
            return if (artistSeparator.findAll(remainder).any {
                artist.matches(remainder.substring(0, it.range.first)) &&
                    it.range.last < remainder.lastIndex
            }) remainder else title
        }
        val (prefixText, remainder) = prefix.destructured
        val prefixNumber = prefixText.toInt()
        if (prefixNumber == 0 || (trackNumber != null && trackNumber != prefixNumber)) return title
        if (prefixText.length == 3 && trackNumber == null && !prefixText.startsWith('0')) return title
        return remainder
    }

    private fun stripRedundantArtist(title: String, artist: ArtistCredit?): String {
        if (artist == null) return title
        val stripped = removeArtistAtBoundary(title, artist) ?: return title
        // If another credited boundary remains, the title has more than one plausible interpretation.
        return if (removeArtistAtBoundary(stripped, artist) == null) stripped else title
    }

    private fun removeArtistAtBoundary(title: String, artist: ArtistCredit): String? {
        var prefix: MatchResult? = null
        var suffix: MatchResult? = null
        for (separator in artistSeparator.findAll(title)) {
            val before = title.substring(0, separator.range.first)
            val after = title.substring(separator.range.last + 1)
            if (before.isBlank() || after.isBlank()) continue
            if (artist.matches(before)) prefix = separator
            if (suffix == null && artist.matches(after)) suffix = separator
        }
        return when {
            prefix != null && suffix == null -> title.substring(prefix.range.last + 1)
            suffix != null && prefix == null -> title.substring(0, suffix.range.first)
            else -> null
        }
    }

    private fun ArtistCredit.matches(candidate: String): Boolean {
        if (candidate.equals(raw.trim(), ignoreCase = true) ||
            identities.any { it.equals(candidate, ignoreCase = true) }
        ) return true
        if (';' !in candidate || identities.size < 2) return false
        val entries = candidate.split(';').mapNotNull { it.validText() }
        return entries.size == identities.size && entries.indices.all {
            entries[it].equals(identities[it], ignoreCase = true)
        }
    }

    private fun String?.validText(): String? =
        this?.let(::repairMojibake)?.trim()?.takeUnless { it.isEmpty() || it.equals("<unknown>", ignoreCase = true) }

    private fun repairMojibake(value: String): String {
        var text = value
        while (true) {
            val repaired = mojibake.replace(text) { match ->
                val candidate = match.value
                val bytes = ByteArray(candidate.length) { index ->
                    val character = candidate[index]
                    // Some decoders preserve unmapped Windows-1252 bytes as C1 controls.
                    if (character in '\u0080'..'\u009f') character.code.toByte()
                    else character.toString().toByteArray(windows1252).single()
                }
                val decoded = bytes.toString(Charsets.UTF_8)
                decoded.takeUnless { it.any { char -> char == '\uFFFD' || char.isISOControl() } } ?: candidate
            }
            if (repaired == text) return text
            text = repaired
        }
    }
}
