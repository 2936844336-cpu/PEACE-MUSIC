package com.peace.nativeapp.vocalsep

/** 人声分离诊断桥接：复刻 SP 的 YosDiagnostics.log(tag, vararg Pair)，落到主工程 PlaybackDiag。 */
internal object VocalSepDiag {
    fun log(tag: String, vararg pairs: Pair<String, Any?>) {
        val msg = pairs.joinToString(" ") { (k, v) -> "$k=$v" }
        try {
            com.peace.nativeapp.player.PlaybackDiag.log("VSEP:$tag", msg)
        } catch (_: Throwable) {}
    }
}
