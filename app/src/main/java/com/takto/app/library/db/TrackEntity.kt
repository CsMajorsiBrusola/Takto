package com.takto.app.library.db

import androidx.core.net.toUri
import androidx.room.Embedded
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.takto.app.library.ArtistCredit
import com.takto.app.library.EmbeddedTags
import com.takto.app.library.IndexedTrackMetadata
import com.takto.app.library.Track
import com.takto.app.library.TrackMetadata

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["volume", "mediaStoreId"], unique = true),
        Index(value = ["volume", "albumId"]),
    ],
)
internal data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val volume: String,
    val mediaStoreId: Long,
    val contentUri: String,
    @Embedded(prefix = "indexed_") val indexed: IndexedTrackMetadata,
    @Embedded(prefix = "embedded_") val embedded: EmbeddedTags? = null,
    val title: String? = null,
    @Embedded(prefix = "credit_") val artistCredit: ArtistCredit? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val albumId: Long? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val genre: String? = null,
    val releaseYear: Int? = null,
    val durationMs: Long? = null,
    val mimeType: String? = null,
    val audioFormat: String? = null,
    val fileSizeBytes: Long? = null,
    val dateAddedSeconds: Long? = null,
    val dateModifiedSeconds: Long? = null,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitrateBps: Long? = null,
    val scanSignature: String? = null,
    @ColumnInfo(defaultValue = "0") val resolverVersion: Int = 0,
) {
    fun toTrack() = Track(
        contentUri.toUri(),
        TrackMetadata(title, artistCredit, album, trackNumber, embedded, indexed),
        volume, albumId, albumArtist, discNumber, durationMs, dateAddedSeconds, audioFormat, sampleRateHz, bitDepth,
    )
}
