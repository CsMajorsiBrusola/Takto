package com.takto.app.library

import android.content.Context
import android.net.Uri
import com.takto.app.BuildConfig
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class PrivateAudioFixtures(context: Context, suite: String) : Closeable {
    init {
        check(BuildConfig.BUILD_TYPE == "instrumentation") {
            "Audio fixtures require the isolated instrumentation app."
        }
    }

    private val directory = File(context.cacheDir, "audio-fixtures-$suite").apply {
        check(deleteRecursively())
        check(mkdir())
    }

    fun silentWave(name: String, sampleRate: Int, seconds: Int): Uri {
        val bytes = sampleRate * 2 * seconds
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".encodeToByteArray()).putInt(bytes + 36)
            .put("WAVEfmt ".encodeToByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
            .put("data".encodeToByteArray()).putInt(bytes)
        val file = File(directory, "$name.wav")
        file.outputStream().use { output ->
            output.write(header.array())
            output.write(ByteArray(bytes))
        }
        return Uri.fromFile(file)
    }

    override fun close() {
        check(directory.deleteRecursively())
    }
}
