package com.nymrec.recorder.engine

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Thread-safe MediaMuxer wrapper. Samples that arrive before every expected track has
 * reported its format are buffered, then flushed once the muxer starts.
 */
class Mp4Writer(fd: FileDescriptor, private var expectAudio: Boolean) {
    private val muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
    private var videoTrack = -1
    private var audioTrack = -1
    private var started = false
    private var stopped = false
    private var lastVideoPts = -1L
    private var lastAudioPts = -1L
    private val pending = ArrayList<Triple<Boolean, ByteArray, MediaCodec.BufferInfo>>()
    private var pendingBytes = 0L

    var videoFrames = 0L; private set
    var lastPtsUs = 0L; private set

    @Synchronized fun setOrientationHint(deg: Int) { if (!started) muxer.setOrientationHint(deg) }

    @Synchronized fun addVideo(fmt: MediaFormat) {
        if (videoTrack >= 0 || started) return
        videoTrack = muxer.addTrack(fmt); maybeStart()
    }

    @Synchronized fun addAudio(fmt: MediaFormat) {
        if (audioTrack >= 0 || started || !expectAudio) return
        audioTrack = muxer.addTrack(fmt); maybeStart()
    }

    /** Audio pipeline failed before producing a format: go on with video only. */
    @Synchronized fun dropAudio() {
        if (started) return
        expectAudio = false
        pending.removeAll { !it.first }
        maybeStart()
    }

    private fun maybeStart() {
        if (started || videoTrack < 0 || (expectAudio && audioTrack < 0)) return
        muxer.start(); started = true
        pending.sortBy { it.third.presentationTimeUs }
        for ((isVideo, data, info) in pending) writeNow(isVideo, ByteBuffer.wrap(data), info)
        pending.clear(); pendingBytes = 0
    }

    @Synchronized fun write(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (stopped || info.size <= 0) return
        if (!isVideo && !expectAudio) return
        if (!started) {
            if (pendingBytes > 48L * 1024 * 1024) return // safety cap
            val copy = ByteArray(info.size)
            buf.position(info.offset); buf.limit(info.offset + info.size); buf.get(copy)
            val ni = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            pending.add(Triple(isVideo, copy, ni)); pendingBytes += info.size
            return
        }
        writeNow(isVideo, buf, info)
    }

    private fun writeNow(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        val track = if (isVideo) videoTrack else audioTrack
        if (track < 0) return
        // MP4 needs strictly increasing timestamps per track.
        val last = if (isVideo) lastVideoPts else lastAudioPts
        if (info.presentationTimeUs <= last) info.presentationTimeUs = last + 1
        if (isVideo) { lastVideoPts = info.presentationTimeUs; videoFrames++ } else lastAudioPts = info.presentationTimeUs
        if (info.presentationTimeUs > lastPtsUs) lastPtsUs = info.presentationTimeUs
        buf.position(info.offset); buf.limit(info.offset + info.size)
        muxer.writeSampleData(track, buf, info)
    }

    /** @return true when a playable file was produced. */
    @Synchronized fun finish(): Boolean {
        if (stopped) return started
        stopped = true
        val ok = started && videoFrames > 0
        runCatching { if (started) muxer.stop() }
        runCatching { muxer.release() }
        return ok
    }
}

/**
 * Recording timeline with pauses. Raw monotonic timestamps (µs, System.nanoTime base) are mapped
 * to file time by removing paused intervals.
 */
class Timeline {
    @Volatile var startUs = -1L; private set
    private val pauses = ArrayList<LongArray>() // [from, to] (to = Long.MAX while open)
    @Volatile var paused = false; private set

    fun nowUs() = System.nanoTime() / 1000

    @Synchronized fun begin() { startUs = nowUs() }

    @Synchronized fun pause() {
        if (paused) return
        paused = true; pauses.add(longArrayOf(nowUs(), Long.MAX_VALUE))
    }

    @Synchronized fun resume() {
        if (!paused) return
        paused = false; pauses.last()[1] = nowUs()
    }

    /** File time of a raw timestamp, or -1 if it falls inside a pause (or before start). */
    @Synchronized fun map(rawUs: Long): Long {
        if (startUs < 0 || rawUs < startUs) return -1
        var removed = 0L
        for (p in pauses) {
            if (rawUs >= p[1]) removed += p[1] - p[0]
            else if (rawUs >= p[0]) return -1
        }
        return rawUs - startUs - removed
    }

    /** Elapsed recorded time right now. */
    @Synchronized fun elapsedUs(): Long {
        if (startUs < 0) return 0
        val now = nowUs()
        var removed = 0L
        for (p in pauses) removed += (minOf(p[1], now) - p[0])
        return now - startUs - removed
    }
}
