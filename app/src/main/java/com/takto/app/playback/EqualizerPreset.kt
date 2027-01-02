package com.takto.app.playback

/** A persisted preset payload; built-in instances are immutable and never written back. */
internal data class EqualizerPreset(
    val id: String,
    val name: String,
    val gainsDb: List<Float>,
    val preampDb: Float = 0f,
)

internal object BuiltInEqualizerPresets {
    val all = listOf(
        EqualizerPreset("builtin_flat", "Flat", List(10) { 0f }),
        EqualizerPreset("builtin_bass_boost", "Bass Boost",
            listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f)),
        EqualizerPreset("builtin_treble", "Treble",
            listOf(0f, 0f, 0f, 0f, 0f, 1f, 2f, 4f, 5f, 6f)),
        EqualizerPreset("builtin_vocal", "Vocal",
            listOf(-2f, -1f, 0f, 2f, 3f, 3f, 2f, 1f, -1f, -2f)),
        EqualizerPreset("builtin_rock", "Rock",
            listOf(4f, 3f, 2f, 0f, -1f, 1f, 3f, 4f, 4f, 3f)),
        EqualizerPreset("builtin_jazz", "Jazz",
            listOf(3f, 2f, 1f, 1f, -1f, -1f, 0f, 2f, 3f, 4f)),
        EqualizerPreset("builtin_classical", "Classical",
            listOf(4f, 3f, 2f, 1f, 0f, -1f, -1f, 1f, 3f, 4f)),
    )

    fun find(id: String): EqualizerPreset? = all.firstOrNull { it.id == id }
}
