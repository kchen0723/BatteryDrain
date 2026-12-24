package com.lab.batterydrain

import kotlin.concurrent.thread

/** CPU 满载：每个核心一个线程，持续做浮点乘加运算。 */
class CpuLoad {
    @Volatile var paused = false
    @Volatile private var running = false
    @Volatile private var sink = 0f // 防止计算被优化掉

    fun start() {
        running = true
        // 保持默认线程优先级：设为 BACKGROUND 会被限制在小核上
        repeat(Runtime.getRuntime().availableProcessors()) { n ->
            thread(name = "cpu-load-$n") { work() }
        }
    }

    fun stop() {
        running = false
    }

    private fun work() {
        // 数组很小，全部留在一级缓存里，让运算单元一直忙
        val a = FloatArray(1024) { it.toFloat() }
        val b = FloatArray(1024) { 0.999f }
        val c = FloatArray(1024) { 0.001f }
        while (running) {
            if (paused) {
                Thread.sleep(200)
                continue
            }
            repeat(2000) { multiplyAdd(a, b, c) }
            sink = a[0]
        }
    }

    private fun multiplyAdd(a: FloatArray, b: FloatArray, c: FloatArray) {
        for (i in a.indices) a[i] = a[i] * b[i] + c[i]
    }
}
