package com.nymrec.recorder.server

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import com.nymrec.recorder.engine.AudioPipeline
import com.nymrec.recorder.engine.EngineConfig

/**
 * AudioRecord sources available to a shell/root process (scrcpy approach):
 *  - Android 13+: an AudioPolicy loop-back mix of app playback (ROUTE_FLAG_LOOP_BACK_RENDER keeps
 *    sound on the device speaker), registered with registerAudioPolicyStatic.
 *  - Android 11/12 (or if the above fails): REMOTE_SUBMIX, allowed by shell's CAPTURE_AUDIO_OUTPUT.
 *  - Microphone: AudioSource.MIC attributed to the shell package.
 */
@SuppressLint("MissingPermission", "PrivateApi", "WrongConstant", "NewApi")
class PrivilegedAudio {
    private val tag = "NymRecAudioSrc"
    private var policy: Any? = null

    fun create(mode: Int, warnings: MutableList<String>): List<AudioRecord> {
        val out = ArrayList<AudioRecord>()
        val wantInternal = mode == EngineConfig.AUDIO_INTERNAL || mode == EngineConfig.AUDIO_BOTH
        val wantMic = mode == EngineConfig.AUDIO_MIC || mode == EngineConfig.AUDIO_BOTH
        if (wantInternal) {
            if (Build.VERSION.SDK_INT < 30) warnings += "Internal audio needs Android 11+ in privileged mode"
            else {
                val r = (if (Build.VERSION.SDK_INT >= 33) runCatching { playbackCapture() }.onFailure { Log.w(tag, "playback capture", it) }.getOrNull() else null)
                    ?: runCatching { record(MediaRecorder.AudioSource.REMOTE_SUBMIX) }.onFailure { Log.w(tag, "submix", it) }.getOrNull()
                if (r != null) {
                    out += r
                    if (policy == null && Build.VERSION.SDK_INT < 33) warnings += "Device speaker may be muted while capturing internal audio on Android 11/12"
                } else warnings += "Internal audio capture was refused by the system"
            }
        }
        if (wantMic) {
            val r = runCatching { record(MediaRecorder.AudioSource.MIC) }.onFailure { Log.w(tag, "mic", it) }.getOrNull()
            if (r != null) out += r else warnings += "Microphone capture was refused by the system"
        }
        return out
    }

    private fun record(source: Int): AudioRecord {
        val min = AudioPipeline.minBuffer().coerceAtLeast(4096)
        val rec = if (Build.VERSION.SDK_INT >= 23) {
            val b = AudioRecord.Builder().setAudioSource(source).setAudioFormat(AudioPipeline.format())
                .setBufferSizeInBytes(min * 8)
            if (Build.VERSION.SDK_INT >= 31) b.setContext(FakeContext.get())
            b.build()
        } else AudioRecord(source, AudioPipeline.RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT, min * 8)
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord($source) not initialized" }
        return rec
    }

    private fun playbackCapture(): AudioRecord {
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val ruleBCls = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val rb = ruleBCls.getConstructor().newInstance()
        ruleBCls.getMethod("setTargetMixRole", Int::class.javaPrimitiveType).invoke(rb, ruleCls.getField("MIX_ROLE_PLAYERS").getInt(null))
        val matchUsage = ruleCls.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
        val addRule = ruleBCls.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
        for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)) {
            addRule.invoke(rb, matchUsage, AudioAttributes.Builder().setUsage(u).build())
        }
        runCatching { ruleBCls.getMethod("voiceCommunicationCaptureAllowed", Boolean::class.javaPrimitiveType).invoke(rb, true) }
        val rule = ruleBCls.getMethod("build").invoke(rb)

        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val mixBCls = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mb = mixBCls.getConstructor(ruleCls).newInstance(rule)
        mixBCls.getMethod("setFormat", AudioFormat::class.java).invoke(mb, AudioPipeline.format())
        mixBCls.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mb, mixCls.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null))
        val mix = mixBCls.getMethod("build").invoke(mb)

        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
        val polBCls = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val pb = polBCls.getConstructor(Context::class.java).newInstance(FakeContext.get())
        polBCls.getMethod("addMix", mixCls).invoke(pb, mix)
        val pol = polBCls.getMethod("build").invoke(pb)
        val reg = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", polCls).apply { isAccessible = true }
        val res = reg.invoke(null, pol) as Int
        check(res == 0) { "registerAudioPolicy returned $res" }
        policy = pol
        return polCls.getMethod("createAudioRecordSink", mixCls).invoke(pol, mix) as AudioRecord
    }

    fun release() {
        val p = policy ?: return
        policy = null
        runCatching {
            val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")
            AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyStatic", polCls).apply { isAccessible = true }.invoke(null, p)
        }
    }
}
