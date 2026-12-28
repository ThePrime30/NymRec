package com.nymrec.recorder.core

import java.util.Calendar

/** File name templates. Tokens: {yyyy} {MM} {dd} {HH} {mm} {ss} {res} {fps} {mode} {codec}. */
object FileNamer {
    val PRESETS = listOf(
        "NymRec_{yyyy}{MM}{dd}_{HH}{mm}{ss}",
        "NymRec_{yyyy}{MM}{dd}_{HH}{mm}{ss}_{res}_{fps}fps",
        "Screen_{yyyy}-{MM}-{dd}_{HH}-{mm}-{ss}",
        "{mode}_{yyyy}{MM}{dd}-{HH}{mm}{ss}_{codec}",
    )
    val TOKENS = listOf("{yyyy}", "{MM}", "{dd}", "{HH}", "{mm}", "{ss}", "{res}", "{fps}", "{mode}", "{codec}")

    fun format(template: String, res: String, fps: Int, mode: String, codec: String, now: Calendar = Calendar.getInstance()): String {
        fun p2(v: Int) = v.toString().padStart(2, '0')
        var s = template.ifBlank { PRESETS.first() }
            .replace("{yyyy}", now.get(Calendar.YEAR).toString())
            .replace("{MM}", p2(now.get(Calendar.MONTH) + 1))
            .replace("{dd}", p2(now.get(Calendar.DAY_OF_MONTH)))
            .replace("{HH}", p2(now.get(Calendar.HOUR_OF_DAY)))
            .replace("{mm}", p2(now.get(Calendar.MINUTE)))
            .replace("{ss}", p2(now.get(Calendar.SECOND)))
            .replace("{res}", res).replace("{fps}", fps.toString())
            .replace("{mode}", mode).replace("{codec}", codec)
        s = sanitize(s)
        return s.ifBlank { "NymRec_${System.currentTimeMillis()}" }
    }

    fun sanitize(s: String): String = s.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().take(120)
}
