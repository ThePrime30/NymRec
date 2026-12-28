package com.nymrec.recorder.engine

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Encoder discovery and capability queries (MediaCodecInfo.VideoCapabilities). */
object Codecs {

    data class EncoderCaps(
        val name: String,
        val mime: String,
        val hardware: Boolean,
        /** Upper bound the codec declares for this size (getSupportedFrameRatesFor). */
        val maxFps: Double,
        /** Measured "achievable" rate published by the vendor, if any. */
        val achievableFps: Double?,
        val maxBitrate: Int,
        val sizeSupported: Boolean,
    )

    private val list: Array<MediaCodecInfo> by lazy {
        runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos }.getOrDefault(emptyArray())
    }

    fun isHardware(info: MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated && !info.isSoftwareOnly
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") || n.startsWith("omx.ffmpeg"))
    }

    fun encodersFor(mime: String): List<MediaCodecInfo> = list.filter { info ->
        info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } &&
            (Build.VERSION.SDK_INT < 29 || !info.isAlias)
    }.sortedByDescending { if (isHardware(it)) 1 else 0 }

    fun hasHardwareEncoder(mime: String): Boolean = encodersFor(mime).any { isHardware(it) }

    /** Best encoder for mime; AV1 is offered only when hardware exists. */
    fun pick(mime: String, w: Int, h: Int): MediaCodecInfo? {
        val all = encodersFor(mime).let { l -> if (mime == EngineConfig.MIME_AV1) l.filter { isHardware(it) } else l }
        return all.firstOrNull { supports(it, mime, w, h) } ?: all.firstOrNull()
    }

    private fun supports(info: MediaCodecInfo, mime: String, w: Int, h: Int): Boolean = runCatching {
        val vc = info.getCapabilitiesForType(mime).videoCapabilities
        vc.isSizeSupported(w, h) || vc.isSizeSupported(h, w)
    }.getOrDefault(false)

    fun caps(mime: String, w: Int, h: Int): EncoderCaps? {
        val info = pick(mime, w, h) ?: return null
        return runCatching {
            val vc = info.getCapabilitiesForType(mime).videoCapabilities
            val (cw, ch) = if (vc.isSizeSupported(w, h)) w to h else h to w
            val ok = vc.isSizeSupported(cw, ch)
            val maxFps = if (ok) runCatching { vc.getSupportedFrameRatesFor(cw, ch).upper }.getOrDefault(vc.supportedFrameRates.upper.toDouble())
            else vc.supportedFrameRates.upper.toDouble()
            val ach = if (ok) runCatching { vc.getAchievableFrameRatesFor(cw, ch)?.upper }.getOrNull() else null
            EncoderCaps(info.name, mime, isHardware(info), maxFps, ach, vc.bitrateRange.upper, ok)
        }.getOrNull()
    }

    /**
     * Compute the encoder size: honour orientation + short side, never upscale, align to 16,
     * then shrink until the encoder accepts it.
     */
    fun computeSize(nativeW: Int, nativeH: Int, shortSide: Int, orientation: Int, mime: String): Pair<Int, Int> {
        val nShort = min(nativeW, nativeH).coerceAtLeast(2)
        val nLong = max(nativeW, nativeH).coerceAtLeast(2)
        val portraitNow = nativeH >= nativeW
        val portrait = when (orientation) { 1 -> true; 2 -> false; else -> portraitNow }
        var s = if (shortSide <= 0 || shortSide > nShort) nShort else shortSide
        var l = (nLong.toDouble() * s / nShort).roundToInt()
        fun align(v: Int) = max(16, v / 16 * 16)
        var sw = align(s); var lw = align(l)
        val info = pick(mime, if (portrait) sw else lw, if (portrait) lw else sw)
        if (info != null) {
            val vc = runCatching { info.getCapabilitiesForType(mime).videoCapabilities }.getOrNull()
            var guard = 0
            while (vc != null && guard++ < 40) {
                val w = if (portrait) sw else lw; val h = if (portrait) lw else sw
                if (vc.isSizeSupported(w, h)) break
                s = (s * 0.92).roundToInt(); l = (nLong.toDouble() * s / nShort).roundToInt()
                sw = align(s); lw = align(l)
            }
        }
        return if (portrait) sw to lw else lw to sw
    }
}
