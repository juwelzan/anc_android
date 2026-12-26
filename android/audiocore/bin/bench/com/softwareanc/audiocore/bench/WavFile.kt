package com.softwareanc.audiocore.bench

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal reader and writer for mono 32-bit float WAV files. */
public class WavFile(public val sampleRate: Int, public val samples: FloatArray) {
    public fun write(file: File) {
        val dataBytes = samples.size * 4
        val buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVEfmt ".toByteArray())
        buffer.putInt(16).putShort(3).putShort(1).putInt(sampleRate).putInt(sampleRate * 4).putShort(4).putShort(32)
        buffer.put("data".toByteArray()).putInt(dataBytes)
        buffer.asFloatBuffer().put(samples)
        file.writeBytes(buffer.array())
    }

    public companion object {
        public fun read(file: File): WavFile {
            val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            require(buffer.getInt(0) == 0x46464952) { "$file is not a WAV file" }
            var sampleRate = 0
            var position = 12
            while (position + 8 <= buffer.limit()) {
                val id = buffer.getInt(position)
                val size = buffer.getInt(position + 4)
                val body = position + 8
                if (id == 0x20746d66) {
                    val format = buffer.getShort(body).toInt()
                    val channels = buffer.getShort(body + 2).toInt()
                    val bits = buffer.getShort(body + 14).toInt()
                    require(format == 3 && channels == 1 && bits == 32) { "$file must be mono 32-bit float" }
                    sampleRate = buffer.getInt(body + 4)
                } else if (id == 0x61746164) {
                    val samples = FloatArray(size / 4)
                    buffer.position(body)
                    buffer.asFloatBuffer().get(samples)
                    return WavFile(sampleRate, samples)
                }
                position = body + size + (size and 1)
            }
            error("$file has no audio data")
        }
    }
}
