package com.takto.app.library

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import android.provider.MediaStore.MediaColumns
import androidx.core.net.toUri
import com.takto.app.library.db.TrackEntity
import com.takto.app.logMetadata
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class Track(
    val uri: Uri,
    val metadata: TrackMetadata,
    val volume: String = "",
    val albumId: Long? = null,
    val albumArtist: String? = null,
    val discNumber: Int? = null,
    val durationMs: Long? = null,
    val dateAddedSeconds: Long? = null,
    val audioFormat: String? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
)

internal class LocalAudioLibrary(private val context: Context) : LibrarySource {
    private val localPreferences = LocalMusicPreferenceStore(context)

    companion object {
        suspend fun availableFolders(context: Context): List<String> = withContext(Dispatchers.IO) {
            val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                arrayOf(MediaColumns.RELATIVE_PATH)
            } else {
                arrayOf(MediaColumns.DATA)
            }
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_AUDIO
            } else Manifest.permission.READ_EXTERNAL_STORAGE
            if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return@withContext emptyList()
            val folders = linkedSetOf<String>()
            val volumes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.getExternalVolumeNames(context)
            } else setOf("external")
            for (volume in volumes) {
                val cursor = context.contentResolver.query(Media.getContentUri(volume), projection, null, null, null)
                    ?: continue
                cursor.use {
                    val column = projection[0]
                    while (cursor.moveToNext()) {
                        val path = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            cursor.getString(cursor.getColumnIndexOrThrow(column))
                        } else {
                            cursor.getString(cursor.getColumnIndexOrThrow(column))
                                ?.substringBeforeLast('/', "")
                                ?.substringAfter("/storage/", "")
                                ?.let { "$it/" }
                        }
                        path?.takeIf(String::isNotBlank)?.let(folders::add)
                    }
                }
            }
            folders.toList().sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
        }
    }

    private data class AudioTags(
        val embedded: EmbeddedTags,
        val sampleRateHz: Int?,
        val bitDepth: Int?,
        val bitrateBps: Long?,
        val durationMs: Long?,
    )

    override suspend fun discover(): LibraryDiscovery = withContext(Dispatchers.IO) {
        requireAudioAccess()
        val volumes = mountedVolumes()
        val snapshots = readSnapshots(volumes)
        val projection = buildList {
            addAll(
                listOf(
                    Media._ID, Media.TITLE, Media.ARTIST, Media.ALBUM, Media.TRACK, Media.DISPLAY_NAME,
                    Media.YEAR, Media.ALBUM_ID, Media.DURATION, Media.MIME_TYPE,
                    Media.SIZE, Media.DATE_ADDED, Media.DATE_MODIFIED,
                )
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaColumns.VOLUME_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                addAll(listOf(MediaColumns.ALBUM_ARTIST, MediaColumns.DISC_NUMBER, MediaColumns.GENRE, MediaColumns.BITRATE))
                add(MediaColumns.GENERATION_MODIFIED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaColumns.RELATIVE_PATH)
            else add(MediaColumns.DATA)
            add(Media.IS_MUSIC)
        }.toTypedArray()
        val entries = mutableListOf<TrackEntity>()
        val digest = MessageDigest.getInstance("SHA-256")
        for (volume in volumes) {
            ensureActive()
            val collection = Media.getContentUri(volume)
            val cursor = checkNotNull(context.contentResolver.query(collection, projection, null, null, null))
            cursor.use {
                while (cursor.moveToNext()) {
                    ensureActive()
                    val mediaId = cursor.getLong(cursor.getColumnIndexOrThrow(Media._ID))
                    val reportedVolume = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        checkNotNull(cursor.text(MediaColumns.VOLUME_NAME))
                    } else {
                        "external"
                    }
                    check(volume == reportedVolume) { "Unexpected MediaStore volume" }
                    val indexed = IndexedTrackMetadata(
                        title = cursor.text(Media.TITLE),
                        artist = cursor.text(Media.ARTIST),
                        album = cursor.text(Media.ALBUM),
                        trackNumber = cursor.number(Media.TRACK)?.toInt(),
                        displayName = cursor.text(Media.DISPLAY_NAME),
                        year = cursor.number(Media.YEAR)?.toInt(),
                    )
                    val entry = TrackEntity(
                        volume = volume,
                        mediaStoreId = mediaId,
                        contentUri = ContentUris.withAppendedId(Media.EXTERNAL_CONTENT_URI, mediaId).toString(),
                        indexed = indexed,
                        albumId = cursor.number(Media.ALBUM_ID)?.takeIf { it > 0 },
                        albumArtist = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            cursor.text(MediaColumns.ALBUM_ARTIST)?.nonBlankTag()
                        } else null,
                        discNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            cursor.text(MediaColumns.DISC_NUMBER)?.positiveTagNumber()
                        } else null,
                        genre = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            cursor.text(MediaColumns.GENRE)?.nonBlankTag()
                        } else null,
                        durationMs = cursor.number(Media.DURATION)?.takeIf { it > 0 },
                        mimeType = cursor.text(Media.MIME_TYPE),
                        fileSizeBytes = cursor.number(Media.SIZE)?.takeIf { it >= 0 },
                        dateAddedSeconds = cursor.number(Media.DATE_ADDED)?.takeIf { it > 0 },
                        dateModifiedSeconds = cursor.number(Media.DATE_MODIFIED)?.takeIf { it > 0 },
                        bitrateBps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            cursor.number(MediaColumns.BITRATE)?.takeIf { it > 0 }
                        } else null,
                    )
                    val preferences = localPreferences.load()
                    val relativePath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.text(MediaColumns.RELATIVE_PATH)
                    } else {
                        cursor.text(MediaColumns.DATA)?.substringBeforeLast('/', "")
                            ?.substringAfter("/storage/", "")
                            ?.let { "$it/" }
                    }
                    val excluded = preferences.excludedFolders.any { folder ->
                        relativePath?.startsWith(folder, ignoreCase = true) == true
                    }
                    val minimumDuration = preferences.minimumDurationSeconds * 1000L
                    val tooShort = minimumDuration > 0 &&
                        (entry.durationMs ?: 0L) in 1 until minimumDuration
                    val nonMusic = preferences.filterNonMusic && isNonMusicAudio(cursor)
                    if (excluded || tooShort || nonMusic) continue
                    val generation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        cursor.number(MediaColumns.GENERATION_MODIFIED)
                    } else null
                    entries.add(
                        entry.copy(scanSignature = signature(entry, snapshots[volume]?.version, generation, digest))
                    )
                }
            }
        }
        val seenIds = HashSet<Long>()
        val sharedIds = entries.asSequence().map { it.mediaStoreId }.filterNot(seenIds::add).toSet()
        val tracks = entries.map { entry ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && entry.mediaStoreId in sharedIds) {
                entry.copy(contentUri = ContentUris.withAppendedId(
                    Media.getContentUri(entry.volume), entry.mediaStoreId
                ).toString())
            } else entry
        }
        LibraryDiscovery(tracks, volumes, snapshots)
    }

    override suspend fun resolve(
        discovered: TrackEntity,
        cached: TrackEntity?,
        extract: Boolean,
    ): TrackEntity? = withContext(Dispatchers.IO) {
        val entry = discovered
        val uri = entry.contentUri.toUri()
        val indexed = entry.indexed
        val tags = if (extract) readEmbeddedTags(uri) else null
        if (extract && tags == null && (cached?.embedded != null || !canOpen(uri))) return@withContext null
        val embedded = if (extract) tags?.embedded else cached?.embedded
        val resolved = TrackMetadataResolver.resolve(indexed, embedded)
        logMetadata {
            "scan id=$uri filename=${indexed.displayName} " +
                "mediaStoreTitle=${indexed.title} mediaStoreArtist=${indexed.artist} " +
                "embeddedTitle=${embedded?.title} embeddedArtist=${embedded?.artist} " +
                "embeddedTrackNumber=${embedded?.trackNumber} mediaStoreTrackNumber=${indexed.trackNumber} " +
                "resolvedTitle=${resolved.title} resolvedArtist=${resolved.artist}"
        }
        val mime = entry.mimeType?.nonBlankTag() ?: embedded?.mimeType?.nonBlankTag()
        entry.copy(
            contentUri = uri.toString(),
            embedded = embedded,
            title = resolved.title,
            artistCredit = resolved.artistCredit,
            album = resolved.album,
            albumArtist = embedded?.albumArtist?.nonBlankTag() ?: entry.albumArtist,
            trackNumber = resolved.trackNumber,
            discNumber = embedded?.discNumber?.positiveTagNumber()
                ?: entry.discNumber
                ?: indexed.trackNumber?.div(1000)?.takeIf { it > 0 },
            genre = embedded?.genre?.nonBlankTag() ?: entry.genre,
            releaseYear = embedded?.year?.trim()?.toIntOrNull()?.takeIf { it in 1..9999 }
                ?: indexed.year?.takeIf { it in 1..9999 },
            mimeType = mime,
            durationMs = entry.durationMs ?: tags?.durationMs ?: cached?.durationMs?.takeUnless { extract },
            audioFormat = when ((embedded?.mimeType?.nonBlankTag() ?: mime)?.lowercase()) {
                "audio/flac", "audio/x-flac" -> "FLAC"
                "audio/mpeg-l3", "audio/mp3" -> "MP3"
                "audio/mpeg" -> "MPEG audio"
                "audio/wav", "audio/x-wav" -> "WAV"
                "audio/opus" -> "Opus"
                "audio/alac" -> "ALAC"
                else -> null
            },
            sampleRateHz = if (extract) tags?.sampleRateHz else cached?.sampleRateHz,
            bitDepth = if (extract) tags?.bitDepth else cached?.bitDepth,
            bitrateBps = tags?.bitrateBps ?: entry.bitrateBps ?: cached?.bitrateBps?.takeUnless { extract },
            resolverVersion = TrackMetadataResolver.VERSION,
        )
    }

    override suspend fun confirmRemovals(
        discovery: LibraryDiscovery,
        missing: List<TrackEntity>,
    ): Set<Long> = withContext(Dispatchers.IO) {
        validateDiscovery(discovery)
        val removed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            buildSet {
                for (track in missing) {
                    ensureActive()
                    if (track.volume !in discovery.snapshots) continue
                    // Files includes rows that were reclassified, moved to trash, or marked pending.
                    val args = Bundle().apply {
                        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
                        putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                        putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${Media._ID} = ?")
                        putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(track.mediaStoreId.toString()))
                    }
                    val cursor = checkNotNull(context.contentResolver.query(
                        MediaStore.Files.getContentUri(track.volume), arrayOf(Media._ID), args, null
                    ))
                    if (cursor.use { !it.moveToFirst() }) add(track.id)
                }
            }
        } else emptySet()
        validateDiscovery(discovery)
        removed
    }

    private fun validateDiscovery(discovery: LibraryDiscovery) {
        requireAudioAccess()
        val volumes = mountedVolumes()
        check(volumes == discovery.mountedVolumes && readSnapshots(volumes) == discovery.snapshots) {
            "MediaStore changed during synchronization"
        }
    }

    private fun mountedVolumes(): Set<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.getExternalVolumeNames(context)
    } else setOf("external")

    private fun readSnapshots(volumes: Set<String>): Map<String, VolumeSnapshot> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            volumes.associateWith { volume ->
                VolumeSnapshot(checkNotNull(MediaStore.getVersion(context, volume)), MediaStore.getGeneration(context, volume))
            }
        } else emptyMap()

    private fun requireAudioAccess() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else Manifest.permission.READ_EXTERNAL_STORAGE
        if (context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Audio permission is required to synchronize the library")
        }
    }

    private fun signature(entry: TrackEntity, version: String?, generation: Long?, digest: MessageDigest): String {
        val indexed = entry.indexed
        val values = JSONArray(listOf(
            version, generation, entry.fileSizeBytes, entry.dateModifiedSeconds, entry.dateAddedSeconds,
            indexed.title, indexed.artist, indexed.album, indexed.trackNumber, indexed.displayName, indexed.year,
            entry.albumId, entry.albumArtist, entry.discNumber, entry.genre, entry.durationMs, entry.mimeType, entry.bitrateBps,
        ))
        return android.util.Base64.encodeToString(digest.digest(values.toString().toByteArray(Charsets.UTF_8)), android.util.Base64.NO_WRAP)
    }

    private fun isNonMusicAudio(cursor: Cursor): Boolean {
        val mime = try {
            cursor.text(Media.MIME_TYPE)?.lowercase()
        } catch (_: RuntimeException) {
            null
        }
        val commonMusicMime = mime in setOf(
            "audio/flac", "audio/x-flac", "audio/mpeg", "audio/mpeg-l3", "audio/mp3",
            "audio/wav", "audio/x-wav", "audio/opus", "audio/ogg", "audio/vorbis",
            "audio/mp4", "audio/x-m4a", "audio/aac", "audio/x-aac",
        )
        if (commonMusicMime) return false
        val isMusic = try {
            if (cursor.getColumnIndex(Media.IS_MUSIC) >= 0) cursor.getInt(cursor.getColumnIndex(Media.IS_MUSIC))
            else null
        } catch (_: RuntimeException) {
            null
        }
        return isMusic == 0
    }

    private fun canOpen(uri: Uri): Boolean = try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
    } catch (_: IOException) {
        false
    }

    private fun Cursor.text(column: String): String? = getString(getColumnIndexOrThrow(column))

    private fun Cursor.number(column: String): Long? {
        val index = getColumnIndexOrThrow(column)
        return if (isNull(index)) null else getLong(index)
    }

    private fun String.nonBlankTag(): String? =
        trim().takeUnless { it.isEmpty() || it.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true) }

    private fun String.positiveTagNumber(): Int? =
        substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }

    private fun readEmbeddedTags(uri: Uri): AudioTags? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            AudioTags(
                embedded = EmbeddedTags(
                    title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                    artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                    album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                    trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER),
                    albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                    discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER),
                    genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE),
                    year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR),
                    mimeType = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                ),
                sampleRateHz = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull()?.takeIf { it > 0 }
                } else null,
                bitDepth = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()?.takeIf { it > 0 }
                } else null,
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.takeIf { it > 0 },
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
            )
        } catch (denied: SecurityException) {
            throw denied
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
