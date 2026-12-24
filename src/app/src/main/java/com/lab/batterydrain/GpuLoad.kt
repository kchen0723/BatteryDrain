package com.lab.batterydrain

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.util.Log
import kotlin.concurrent.thread

/** GPU 满载：离屏渲染，不需要窗口，所以在后台和熄屏时也能运行。 */
class GpuLoad {
    @Volatile var paused = false
    @Volatile private var running = false

    fun start() {
        running = true
        thread(name = "gpu-load") {
            while (running) {
                try {
                    render()
                } catch (e: Exception) {
                    // 例如 GPU 上下文丢失：稍等后重建
                    Log.e("GpuLoad", "GPU 负载出错，1 秒后重试", e)
                    Thread.sleep(1000)
                }
            }
        }
    }

    fun stop() {
        running = false
    }

    private fun render() {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize" }

        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val configAttrs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        check(EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, count, 0) && count[0] > 0) {
            "eglChooseConfig"
        }
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
        )
        check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext" }
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0],
            intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
        try {
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent" }
            drawLoop()
        } finally {
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }

    private fun drawLoop() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, SIZE, SIZE)
        val texture = ids[0]
        GLES30.glGenFramebuffers(1, ids, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, ids[0])
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0
        )
        check(
            GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
        ) { "framebuffer" }
        GLES30.glViewport(0, 0, SIZE, SIZE)

        val program = buildProgram()
        GLES30.glUseProgram(program)
        val uSteps = GLES30.glGetUniformLocation(program, "steps")
        val uSeed = GLES30.glGetUniformLocation(program, "seed")

        var steps = 64
        var frame = 0
        var previous = 0L
        var last = System.nanoTime()
        while (running) {
            if (paused) {
                Thread.sleep(200)
                last = System.nanoTime()
                continue
            }
            GLES30.glUniform1i(uSteps, steps)
            GLES30.glUniform1f(uSeed, (frame++ % 1000) * 0.001f)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)

            // 始终多排一批任务，GPU 做完一批能立刻接下一批，不留空档
            val fence = GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            GLES30.glFlush()
            if (previous != 0L) {
                GLES30.glClientWaitSync(previous, 0, 2_000_000_000L)
                GLES30.glDeleteSync(previous)
            }
            previous = fence

            val error = GLES30.glGetError()
            check(error == GLES30.GL_NO_ERROR) { "GL error $error" }

            // 自动调整计算量，让每批约 30 毫秒：太长会被系统判定为 GPU 卡死
            val now = System.nanoTime()
            val ms = ((now - last) / 1e6).coerceAtLeast(0.1)
            last = now
            steps = (steps * (TARGET_MS / ms).coerceIn(0.5, 1.5)).toInt().coerceIn(8, 50_000)
        }
    }

    private fun buildProgram(): Int {
        val program = GLES30.glCreateProgram()
        for ((type, source) in listOf(
            GLES30.GL_VERTEX_SHADER to VERTEX, GLES30.GL_FRAGMENT_SHADER to FRAGMENT
        )) {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES30.glGetShaderInfoLog(shader) }
            GLES30.glAttachShader(program, shader)
        }
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES30.glGetProgramInfoLog(program) }
        return program
    }

    private companion object {
        const val SIZE = 1024
        const val TARGET_MS = 30.0

        // 一个覆盖全屏的三角形
        val VERTEX = """#version 300 es
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
        """.trimIndent()

        // 每个像素循环做大量浮点运算
        val FRAGMENT = """#version 300 es
            precision highp float;
            uniform int steps;
            uniform float seed;
            out vec4 color;
            void main() {
                vec4 v = vec4(gl_FragCoord.xy * 0.001, seed, 0.5);
                vec4 w = v.wzyx + 0.3;
                for (int i = 0; i < steps; i++) {
                    v = v * w + w.yzwx;
                    w = w * 0.7 + v.zwxy * 0.2;
                    v = sin(v);
                    w = fract(w * 1.3 + v);
                }
                color = v * 0.5 + 0.5;
            }
        """.trimIndent()
    }
}
