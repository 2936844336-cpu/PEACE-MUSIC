package yos.music.player.code.utils.others

import android.util.Log

/**
 * PEACE 移植适配：诊断通知落地到 logcat（原空实现导致酷狗取址失败完全黑盒）。
 * 只记稳定标签与布尔值，不记 token/url 等敏感明文。
 */
object YosDiagnostics {
    private const val TAG = "YosDiag"
    fun log(event: String, vararg fields: Pair<String, Any?>) {
        val body = fields.joinToString(",") { (k, v) -> "$k=$v" }
        Log.d(TAG, "$event | $body")
    }
}
