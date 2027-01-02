package com.takto.app.playback

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class PlaybackPreferences(
    val skipSilence: Boolean = false,
    val fadeDurationSeconds: Int = 0,
    val shuffleReset: Boolean = false,
    val playNextAlbum: Boolean = false,
    val sleepFadeOutSeconds: Int = 5,
    val equalizerEnabled: Boolean = false,
    val equalizerPresetId: String = BuiltInEqualizerPresets.all.first().id,
    val equalizerGainsDb: List<Float> = List(10) { 0f },
    val equalizerPreampDb: Float = 0f,
    val customEqualizerPresets: List<EqualizerPreset> = emptyList(),
)

internal class PlaybackPreferencesStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private var customPresetsLoaded = false
    private var customPresetsJson: String? = null
    private var customPresetsCache: List<EqualizerPreset> = emptyList()

    fun load(): PlaybackPreferences {
        val customPresets = loadCustomPresets()
        val selectedId = preferences.getString(EQUALIZER_PRESET, BuiltInEqualizerPresets.all.first().id)
            ?: BuiltInEqualizerPresets.all.first().id
        val validSelection = BuiltInEqualizerPresets.find(selectedId) != null ||
            customPresets.any { it.id == selectedId }
        val gains = loadGains()
        val preamp = preferences.getFloat(EQUALIZER_PREAMP, 0f).quantizedDb()
        return PlaybackPreferences(
            skipSilence = preferences.getBoolean(SKIP_SILENCE, false),
            fadeDurationSeconds = preferences.getInt(FADE_DURATION, 0).coerceIn(0, 10),
            shuffleReset = preferences.getBoolean(SHUFFLE_RESET, false),
            playNextAlbum = preferences.getBoolean(PLAY_NEXT_ALBUM, false),
            sleepFadeOutSeconds = preferences.getInt(SLEEP_FADE_OUT, 5).coerceIn(0, 30) / 5 * 5,
            equalizerEnabled = preferences.getBoolean(EQUALIZER_ENABLED, false),
            equalizerPresetId = if (validSelection) selectedId else BuiltInEqualizerPresets.all.first().id,
            equalizerGainsDb = if (validSelection) gains else BuiltInEqualizerPresets.all.first().gainsDb,
            equalizerPreampDb = if (validSelection) preamp else BuiltInEqualizerPresets.all.first().preampDb,
            customEqualizerPresets = customPresets,
        )
    }

    fun save(value: PlaybackPreferences) {
        preferences.edit {
            putBoolean(SKIP_SILENCE, value.skipSilence)
            putInt(FADE_DURATION, value.fadeDurationSeconds.coerceIn(0, 10))
            putBoolean(SHUFFLE_RESET, value.shuffleReset)
            putBoolean(PLAY_NEXT_ALBUM, value.playNextAlbum)
            putInt(SLEEP_FADE_OUT, value.sleepFadeOutSeconds.coerceIn(0, 30) / 5 * 5)
            putEqualizerSettings(value)
            putString(CUSTOM_EQUALIZER_PRESETS, JSONArray().apply {
                value.customEqualizerPresets.forEach { preset ->
                    put(JSONObject().apply {
                        put("id", preset.id)
                        put("name", preset.name)
                        put("gains", JSONArray().apply {
                            repeat(10) { index ->
                                put(preset.gainsDb.getOrElse(index) { 0f }.quantizedDb())
                            }
                        })
                        put("preamp", preset.preampDb.quantizedDb())
                    })
                }
            }.toString())
        }
    }

    fun saveEqualizer(value: PlaybackPreferences) {
        preferences.edit { putEqualizerSettings(value) }
    }

    private fun SharedPreferences.Editor.putEqualizerSettings(value: PlaybackPreferences) {
        putBoolean(EQUALIZER_ENABLED, value.equalizerEnabled)
        putString(EQUALIZER_PRESET, value.equalizerPresetId)
        putString(EQUALIZER_GAINS, JSONArray().apply {
            repeat(10) { index -> put(value.equalizerGainsDb.getOrElse(index) { 0f }.quantizedDb()) }
        }.toString())
        putFloat(EQUALIZER_PREAMP, value.equalizerPreampDb.quantizedDb())
    }

    private fun loadGains(): List<Float> {
        val serialized = preferences.getString(EQUALIZER_GAINS, null) ?: return List(10) { 0f }
        return try {
            val values = JSONArray(serialized)
            List(10) { index ->
                if (index < values.length()) values.getDouble(index).toFloat().quantizedDb() else 0f
            }
        } catch (error: JSONException) {
            Log.w(TAG, "Ignoring malformed equalizer band preferences", error)
            List(10) { 0f }
        }
    }

    private fun loadCustomPresets(): List<EqualizerPreset> {
        val serialized = preferences.getString(CUSTOM_EQUALIZER_PRESETS, null)
        if (customPresetsLoaded && serialized == customPresetsJson) return customPresetsCache
        val parsed = if (serialized == null) emptyList() else try {
            val values = JSONArray(serialized)
            buildList(values.length()) {
                repeat(values.length()) { index ->
                    val entry = values.getJSONObject(index)
                    val name = entry.getString("name").trim()
                    val id = entry.getString("id")
                    if (name.isNotEmpty() && id.isNotEmpty() &&
                        BuiltInEqualizerPresets.find(id) == null
                    ) {
                        val gains = entry.getJSONArray("gains")
                        add(EqualizerPreset(
                            id = id,
                            name = name,
                            gainsDb = List(10) { band ->
                                if (band < gains.length()) gains.getDouble(band).toFloat().quantizedDb()
                                else 0f
                            },
                            preampDb = entry.optDouble("preamp", 0.0).toFloat().quantizedDb(),
                        ))
                    }
                }
            }.distinctBy { it.id }
        } catch (error: JSONException) {
            Log.w(TAG, "Ignoring malformed custom equalizer presets", error)
            emptyList()
        }
        customPresetsJson = serialized
        customPresetsCache = parsed
        customPresetsLoaded = true
        return parsed
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)

    private companion object {
        const val TAG = "PlaybackPreferences"
        const val PREFERENCES = "playback_settings"
        const val SKIP_SILENCE = "skip_silence"
        const val FADE_DURATION = "fade_duration_seconds"
        const val SHUFFLE_RESET = "shuffle_reset"
        const val PLAY_NEXT_ALBUM = "play_next_album"
        const val SLEEP_FADE_OUT = "sleep_fade_out_seconds"
        const val EQUALIZER_ENABLED = "equalizer_enabled"
        const val EQUALIZER_PRESET = "equalizer_preset"
        const val EQUALIZER_GAINS = "equalizer_gains"
        const val EQUALIZER_PREAMP = "equalizer_preamp"
        const val CUSTOM_EQUALIZER_PRESETS = "custom_equalizer_presets"
    }
}

internal fun Float.quantizedDb(): Float =
    if (isFinite()) (coerceIn(-12f, 12f) * 2f).roundToInt() / 2f else 0f
