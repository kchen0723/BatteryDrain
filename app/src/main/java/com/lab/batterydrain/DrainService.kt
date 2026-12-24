package com.lab.batterydrain

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** 前台服务：运行所有负载，切到后台或熄屏后仍继续。 */
class DrainService : Service() {
    private val cpu = CpuLoad()
    private val gpu = GpuLoad()
    private lateinit var power: PowerManager
    private lateinit var wakeLock: PowerManager.WakeLock
    @Volatile private var active = false

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (active) return START_STICKY

        startForeground(1, buildNotification())
        active = true
        running = true
        pausedHot = false

        power = getSystemService(PowerManager::class.java)
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "batterydrain:load")
        wakeLock.acquire()

        thread(name = "monitor") { monitor() }
        cpu.start()
        gpu.start()
        return START_STICKY
    }

    override fun onDestroy() {
        val wasActive = active
        active = false
        running = false
        cpu.stop()
        gpu.stop()
        if (wasActive) {
            ScreenSettings.restore(this)
            WhiteActivity.close()
            wakeLock.release()
        }
        super.onDestroy()
    }

    /** 每 5 秒：检查温度、保持亮屏、写日志 */
    private fun monitor() {
        // 高优先级，保证 CPU 满载时温度保护仍能及时执行
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
        val name = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val file = File(getExternalFilesDir(null) ?: filesDir, "battery_$name.csv")

        FileOutputStream(file).use { out ->
            out.write("time,level_percent,temp_c,voltage_mv,charging,screen_on,state\n".toByteArray())
            while (active) {
                val battery = readBattery(this)
                // 读不到温度时按过热处理
                val temp = battery.tempC ?: Float.MAX_VALUE
                val state = when {
                    temp >= STOP_TEMP_C -> "STOPPED_HOT"
                    temp >= PAUSE_TEMP_C -> "PAUSED"
                    else -> "FULL"
                }
                // 过热时 CPU 和 GPU 一起暂停，低于暂停温度后自动继续
                pausedHot = state != "FULL"
                cpu.paused = pausedHot
                gpu.paused = pausedHot

                val screenOn = power.isInteractive
                val line = "${timeFormat.format(Date())},${battery.level},${battery.tempC ?: ""}," +
                    "${battery.voltageMv},${battery.charging},$screenOn,$state\n"
                out.write(line.toByteArray())
                out.fd.sync() // 立即写盘，关机时不丢数据

                if (state == "STOPPED_HOT") {
                    notifyOverheat()
                    stopSelf()
                    return
                }
                if (active) ScreenSettings.force(this)
                if (active && !screenOn) showWhiteScreen()
                Thread.sleep(5000)
            }
        }
    }

    private fun showWhiteScreen() {
        startActivity(
            Intent(this, WhiteActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
    }

    private fun builder(): Notification.Builder {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("drain", "电池测试", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, "drain")
            .setSmallIcon(android.R.drawable.ic_lock_idle_low_battery)
            .setContentIntent(open)
    }

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DrainService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return builder()
            .setContentTitle("电池消耗测试运行中")
            .setContentText("手机会发热，请放在通风的硬台面上")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "停止", stop).build())
            .build()
    }

    private fun notifyOverheat() {
        val n = builder()
            .setContentTitle("测试已停止：电池过热")
            .setContentText("电池温度达到 $STOP_TEMP_C°C，或无法读取温度")
            .build()
        getSystemService(NotificationManager::class.java).notify(2, n)
    }

    class Battery(val level: Int, val tempC: Float?, val voltageMv: Int, val charging: Boolean)

    companion object {
        // 温度阈值：请按电池规格书调整
        const val PAUSE_TEMP_C = 43f // 达到时暂停 CPU 和 GPU，低于时自动继续
        const val STOP_TEMP_C = 46f  // 达到时彻底停止，需手动重新开始

        const val ACTION_STOP = "com.lab.batterydrain.STOP"

        @Volatile var running = false
            private set
        @Volatile var pausedHot = false
            private set

        fun readBattery(context: Context): Battery {
            val i = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val temp = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            return Battery(
                level = level * 100 / scale,
                tempC = if (temp == Int.MIN_VALUE) null else temp / 10f,
                voltageMv = i?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0,
                charging = (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            )
        }
    }
}
