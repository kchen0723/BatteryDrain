package com.lab.batterydrain

import android.content.Context
import android.provider.Settings.System as Sys

/** 强制系统亮度最高；测试结束后恢复原来的设置。 */
object ScreenSettings {
    private val forced = mapOf(
        Sys.SCREEN_BRIGHTNESS_MODE to Sys.SCREEN_BRIGHTNESS_MODE_MANUAL,
        Sys.SCREEN_BRIGHTNESS to 255,
        Sys.SCREEN_OFF_TIMEOUT to 30 * 60 * 1000
    )

    fun force(context: Context) {
        if (!Sys.canWrite(context)) return
        val prefs = context.getSharedPreferences("screen", Context.MODE_PRIVATE)
        val resolver = context.contentResolver
        if (prefs.all.isEmpty()) {
            // 先保存原值。用 commit 立即写盘，手机没电关机也不会丢
            val editor = prefs.edit()
            for (key in forced.keys) editor.putInt(key, Sys.getInt(resolver, key, forced.getValue(key)))
            editor.commit()
        }
        for ((key, value) in forced) {
            if (Sys.getInt(resolver, key, -1) != value) put(context, key, value)
        }
    }

    fun restore(context: Context) {
        if (!Sys.canWrite(context)) return
        val prefs = context.getSharedPreferences("screen", Context.MODE_PRIVATE)
        for ((key, value) in prefs.all) put(context, key, value as Int)
        prefs.edit().clear().commit()
    }

    /** 个别厂商会拒绝某些值，忽略即可，不能让测试崩溃 */
    private fun put(context: Context, key: String, value: Int) {
        runCatching { Sys.putInt(context.contentResolver, key, value) }
    }
}
