package com.trucklauncher.display

import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Desenha a tela virtual na tela do celular com a GPU: envia os pixels como textura,
 * troca B↔R no shader (de graça) e estica mantendo a proporção.
 */
class FramebufferRenderer(private val source: () -> XwdFramebuffer?) : GLSurfaceView.Renderer {

    private var program = 0
    private var texture = 0
    private var texW = 0
    private var texH = 0
    private var viewW = 1
    private var viewH = 1

    /** Área (em pixels da View) onde a imagem do jogo está; usada para converter toques. */
    @Volatile var contentLeft = 0f; private set
    @Volatile var contentTop = 0f; private set
    @Volatile var contentScale = 1f; private set

    private val quad = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        // x, y, u, v (v invertido: a linha 0 da imagem é o topo)
        put(floatArrayOf(-1f, -1f, 0f, 1f, 1f, -1f, 1f, 1f, -1f, 1f, 0f, 0f, 1f, 1f, 1f, 0f)); position(0)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = link(
            """#version 300 es
            layout(location=0) in vec2 pos; layout(location=1) in vec2 uv; out vec2 v;
            void main(){ v = uv; gl_Position = vec4(pos, 0.0, 1.0); }""",
            """#version 300 es
            precision mediump float; in vec2 v; uniform sampler2D tex; out vec4 color;
            void main(){ color = vec4(texture(tex, v).bgr, 1.0); }""",
        )
        texture = IntArray(1).also { glGenTextures(1, it, 0) }[0]
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        texW = 0; texH = 0
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { viewW = width; viewH = height }

    override fun onDrawFrame(gl: GL10?) {
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        val fb = source() ?: return

        glBindTexture(GL_TEXTURE_2D, texture)
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4)
        glPixelStorei(GL_UNPACK_ROW_LENGTH, fb.bytesPerLine / 4)
        if (fb.width != texW || fb.height != texH) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, fb.width, fb.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, fb.pixels())
            texW = fb.width; texH = fb.height
        } else {
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, fb.width, fb.height, GL_RGBA, GL_UNSIGNED_BYTE, fb.pixels())
        }

        // Mantém a proporção (barras pretas se a tela do celular for diferente).
        val scale = minOf(viewW.toFloat() / fb.width, viewH.toFloat() / fb.height)
        val w = (fb.width * scale).toInt()
        val h = (fb.height * scale).toInt()
        contentLeft = (viewW - w) / 2f; contentTop = (viewH - h) / 2f; contentScale = scale
        glViewport(contentLeft.toInt(), contentTop.toInt(), w, h)

        glUseProgram(program)
        quad.position(0); glVertexAttribPointer(0, 2, GL_FLOAT, false, 16, quad); glEnableVertexAttribArray(0)
        quad.position(2); glVertexAttribPointer(1, 2, GL_FLOAT, false, 16, quad); glEnableVertexAttribArray(1)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun link(vs: String, fs: String): Int {
        fun compile(type: Int, src: String) = glCreateShader(type).also {
            glShaderSource(it, src); glCompileShader(it)
            val ok = IntArray(1); glGetShaderiv(it, GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { glGetShaderInfoLog(it) }
        }
        return glCreateProgram().also {
            glAttachShader(it, compile(GL_VERTEX_SHADER, vs))
            glAttachShader(it, compile(GL_FRAGMENT_SHADER, fs))
            glLinkProgram(it)
        }
    }
}
