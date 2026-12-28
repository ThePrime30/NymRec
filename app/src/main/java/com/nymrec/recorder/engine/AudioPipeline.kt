package com.nymrec.recorder.engine

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log

/**
 * Audio path: one or two AudioRecord sources (internal playback and/or microphone) are read on
 * their own threads into small rings; a clocked mixer thread takes 20 ms chunks, mixes them
 * (silence where a source has nothing, e.g. internal audio while nothing plays), encodes AAC-LC
 * and hands samples to the muxer. The track is continuous and locked to the recording clock.
 */
class AudioPipeline(
    private val sources: List<AudioRecord>,
    private val writer: Mp4Writer,
    private val timeline: Timeline,
    private val bitrate: Int,
    private val onRelease: () -> Unit = {},
) {
    companion object {
        const val RATE = 48_000
        const val CHANNELS = 2
        const val CHUNK_FRAMES = 960 // 20 ms
        private const val TAG = "NymRecAudio"

        fun format(): AudioFormat = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()

        fun minBuffer(): Int = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
    }

    /** Fixed-size ring of interleaved 16-bit samples; drops oldest on overflow (drift guard). */
    private class Ring(capacitySamples: Int) {
        private val buf = ShortArray(capacitySamples)
        private var r = 0; private var w = 0; private var count = 0
        @Synchronized fun write(src: ShortArray, n: Int) {
            for (i in 0 until n) {
                buf[w] = src[i]; w = (w + 1) % buf.size
                if (count == buf.size) r = (r + 1) % buf.size else count++
            }
        }
        /** Adds up to n samples into dst (mixing); returns samples taken. */
        @Synchronized fun mixInto(dst: IntArray, n: Int): Int {
            val take = minOf(n, count)
            for (i in 0 until take) { dst[i] += buf[r].toInt(); r = (r + 1) % buf.size }
            count -= take
            return take
        }
        @Synchronized fun clear() { r = 0; w = 0; count = 0 }
        /** Keep latency bounded: drop the oldest samples beyond max. */
        @Synchronized fun trimTo(max: Int) { if (count > max) { val drop = count - max; r = (r + drop) % buf.size; count = max } }
        @Synchronized fun size() = count
    }

    @Volatile private var running = false
    private val rings = sources.map { Ring(RATE * CHANNELS / 4) } // 250 ms each
    private val readers = ArrayList<Thread>()
    private var mixer: Thread? = null
    private var codec: MediaCodec? = null
    private var chunkIndex = 0L

    fun start() {
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_FRAMES * CHANNELS * 2 * 4)
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        c.start(); codec = c
        running = true
        sources.forEachIndexed { i, rec ->
            rec.startRecording()
            readers += Thread({ readLoop(rec, rings[i]) }, "nymrec-audio-in-$i").apply { priority = Thread.MAX_PRIORITY; start() }
        }
        mixer = Thread({ runCatching { mixLoop(c) }.onFailure { Log.e(TAG, "mixer", it); writer.dropAudio() } }, "nymrec-audio-mix")
            .apply { priority = Thread.MAX_PRIORITY; start() }
    }

    private fun readLoop(rec: AudioRecord, ring: Ring) {
        val tmp = ShortArray(CHUNK_FRAMES * CHANNELS)
        while (running) {
            val n = try { rec.read(tmp, 0, tmp.size) } catch (t: Throwable) { -1 }
            if (n < 0) { try { Thread.sleep(10) } catch (_: InterruptedException) {}; continue }
            if (n == 0) continue
            if (timeline.paused) continue // discard audio while paused
            ring.write(tmp, n)
        }
    }

    private fun mixLoop(c: MediaCodec) {
        val samples = CHUNK_FRAMES * CHANNELS
        val acc = IntArray(samples)
        val out = ShortArray(samples)
        val bytes = ByteArray(samples * 2)
        val info = MediaCodec.BufferInfo()
        val chunkUs = CHUNK_FRAMES * 1_000_000L / RATE
        val latencyUs = 60_000L
        while (running) {
            drain(c, info, false)
            if (timeline.paused) { rings.forEach { it.clear() }; Thread.sleep(10); continue }
            val due = (chunkIndex + 1) * chunkUs + latencyUs
            if (timeline.elapsedUs() < due) { Thread.sleep(4); continue }
            java.util.Arrays.fill(acc, 0)
            for (r in rings) { r.trimTo(samples * 4); r.mixInto(acc, samples) }
            for (i in 0 until samples) {
                val v = acc[i]
                out[i] = (if (v > Short.MAX_VALUE) Short.MAX_VALUE.toInt() else if (v < Short.MIN_VALUE) Short.MIN_VALUE.toInt() else v).toShort()
            }
            for (i in 0 until samples) { bytes[2 * i] = (out[i].toInt() and 0xFF).toByte(); bytes[2 * i + 1] = (out[i].toInt() shr 8).toByte() }
            val idx = c.dequeueInputBuffer(10_000)
            if (idx >= 0) {
                val ib = c.getInputBuffer(idx)!!
                ib.clear(); ib.put(bytes)
                c.queueInputBuffer(idx, 0, bytes.size, chunkIndex * chunkUs, 0)
                chunkIndex++
            }
        }
        // EOS
        val idx = c.dequeueInputBuffer(50_000)
        if (idx >= 0) c.queueInputBuffer(idx, 0, 0, chunkIndex * chunkUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        drain(c, info, true)
    }

    private fun drain(c: MediaCodec, info: MediaCodec.BufferInfo, untilEos: Boolean) {
        val deadline = System.currentTimeMillis() + 1500
        while (true) {
            val i = c.dequeueOutputBuffer(info, if (untilEos) 20_000 else 0)
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> writer.addAudio(c.outputFormat)
                i >= 0 -> {
                    val b = c.getOutputBuffer(i)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) writer.write(false, b, info)
                    c.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
                else -> if (!untilEos || System.currentTimeMillis() > deadline) return
            }
        }
    }

    fun stop() {
        running = false
        mixer?.join(3000)
        readers.forEach { it.interrupt() }
        sources.forEach { runCatching { it.stop() } }
        readers.forEach { it.join(500) }
        sources.forEach { runCatching { it.release() } }
        runCatching { codec?.stop() }; runCatching { codec?.release() }
        runCatching { onRelease() }
    }
}
