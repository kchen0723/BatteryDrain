package com.lab.batterydrain

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 唯一的操作界面：开始 / 停止。 */
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var button: Button

    private val refresh = object : Runnable {
        override fun run() {
            val b = DrainService.readBattery(this@MainActivity)
            val state = when {
                !DrainService.running -> "未运行"
                DrainService.pausedHot -> "过热暂停中，降温后自动继续"
                else -> "运行中"
            }
            status.text = "$state\n电量 ${b.level}%   电池 ${b.tempC ?: "?"}°C"
            button.text = if (DrainService.running) "停止" else "开始"
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply {
            textSize = 22f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 60)
        }
        button = Button(this).apply {
            textSize = 22f
            setOnClickListener { toggle() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setGravity(Gravity.CENTER)
            addView(status)
            addView(button, LinearLayout.LayoutParams(500, 200))
        })
    }

    override fun onResume() {
        super.onResume()
        // 上次测试耗尽关机时来不及恢复亮度，在这里补上
        if (!DrainService.running) ScreenSettings.restore(this)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun toggle() {
        val service = Intent(this, DrainService::class.java)
        when {
            DrainService.running -> stopService(service)
            openMissingPermission() -> Unit
            DrainService.readBattery(this).charging -> toast("请先拔掉充电线")
            else -> startForegroundService(service)
        }
    }

    /** 逐个打开还没授权的设置页；全部授权后返回 false */
    @SuppressLint("BatteryLife")
    private fun openMissingPermission(): Boolean {
        val (action, hint) = when {
            !Settings.canDrawOverlays(this) ->
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION to "请允许“显示在其他应用上层”"
            !Settings.System.canWrite(this) ->
                Settings.ACTION_MANAGE_WRITE_SETTINGS to "请允许“修改系统设置”"
            !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) ->
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS to "请允许忽略电池优化"
            else -> return false
        }
        toast("$hint，然后返回再点“开始”")
        startActivity(Intent(action, Uri.parse("package:$packageName")))
        return true
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
