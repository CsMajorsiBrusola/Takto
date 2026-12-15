package com.takto.app.library.db

import androidx.room.TypeConverter
import org.json.JSONArray

internal class ArtistIdentityConverters {
    @TypeConverter
    fun encode(artists: List<String>): String = JSONArray(artists).toString()

    @TypeConverter
    fun decode(json: String): List<String> {
        val array = JSONArray(json)
        return List(array.length(), array::getString)
    }
}
