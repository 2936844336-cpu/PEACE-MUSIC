package com.peace.nativeapp

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 崩溃堆栈显示页：App 发生未捕获异常时由崩溃处理器拉起，
 * 直接把堆栈显示到屏幕上，方便用户截图定位机型相关闪退。
 */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val msg = intent.getStringExtra("crash") ?: "未知错误"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(0x1E, 0x1E, 0x24))
            setPadding(32, 64, 32, 32)
        }
        val title = TextView(this).apply {
            text = "Peace Music 遇到问题"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 12)
        }
        val tip = TextView(this).apply {
            text = "请把下面的信息截图或复制发给开发者，帮助定位闪退原因。"
            textSize = 14f
            setTextColor(Color.rgb(0xB0, 0xB0, 0xBC))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }
        val copyBtn = Button(this).apply {
            text = "复制错误内容"
            setOnClickListener {
                val cb = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cb.setPrimaryClip(ClipData.newPlainText("crash", msg))
                Toast.makeText(this@CrashActivity, "已复制", Toast.LENGTH_SHORT).show()
            }
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(0x12, 0x12, 0x16))
            addView(TextView(this@CrashActivity).apply {
                text = msg
                textSize = 12f
                setTextColor(Color.rgb(0xFF, 0x9A, 0x9A))
                setPadding(16, 16, 16, 16)
            })
        }
        root.addView(title)
        root.addView(tip)
        root.addView(copyBtn)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ).apply { topMargin = 24 })
        setContentView(root)
    }
}
