package com.hypercam.camera

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 2.0/3.0 Focus Peaking overlay renderer.
 *
 * Applies a real-time Sobel edge detection shader to a camera texture and
 * highlights sharp in-focus edges in a configurable peaking color (default green).
 */
class FocusPeakingRenderer : GLSurfaceView.Renderer {

    companion object {
        private const val TAG = "FocusPeakingRenderer"

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform vec2 uTexelSize;
            uniform float uThreshold;
            uniform vec3 uPeakColor;
            uniform int uEnabled;

            float luma(vec3 c) {
                return dot(c, vec3(0.299, 0.587, 0.114));
            }

            void main() {
                if (uEnabled == 0) {
                    discard;
                }
                float tl = luma(texture2D(uTexture, vTexCoord + vec2(-uTexelSize.x,  uTexelSize.y)).rgb);
                float t  = luma(texture2D(uTexture, vTexCoord + vec2( 0.0,           uTexelSize.y)).rgb);
                float tr = luma(texture2D(uTexture, vTexCoord + vec2( uTexelSize.x,  uTexelSize.y)).rgb);
                float l  = luma(texture2D(uTexture, vTexCoord + vec2(-uTexelSize.x,  0.0)).rgb);
                float r  = luma(texture2D(uTexture, vTexCoord + vec2( uTexelSize.x,  0.0)).rgb);
                float bl = luma(texture2D(uTexture, vTexCoord + vec2(-uTexelSize.x, -uTexelSize.y)).rgb);
                float b  = luma(texture2D(uTexture, vTexCoord + vec2( 0.0,          -uTexelSize.y)).rgb);
                float br = luma(texture2D(uTexture, vTexCoord + vec2( uTexelSize.x, -uTexelSize.y)).rgb);

                float gx = -tl - 2.0 * l - bl + tr + 2.0 * r + br;
                float gy = -tl - 2.0 * t - tr + bl + 2.0 * b + br;
                float mag = sqrt(gx * gx + gy * gy);

                if (mag > uThreshold) {
                    gl_FragColor = vec4(uPeakColor, 0.85);
                } else {
                    gl_FragColor = vec4(0.0, 0.0, 0.0, 0.0);
                }
            }
        """

        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f
        )
    }

    @Volatile
    var isEnabled: Boolean = false

    @Volatile
    var threshold: Float = 0.28f

    @Volatile
    var peakColor: Int = Color.GREEN

    private var programId: Int = 0
    private var textureId: Int = 0
    private var width: Int = 1
    private var height: Int = 1

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_VERTICES)
            position(0)
        }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
        }

        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        textureId = tex[0]
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = maxOf(1, width)
        this.height = maxOf(1, height)
        GLES20.glViewport(0, 0, this.width, this.height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (!isEnabled || programId == 0) return

        GLES20.glUseProgram(programId)

        val posLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        GLES20.glUniform2f(
            GLES20.glGetUniformLocation(programId, "uTexelSize"),
            1.0f / width,
            1.0f / height
        )
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programId, "uThreshold"), threshold)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programId, "uEnabled"), if (isEnabled) 1 else 0)
        GLES20.glUniform3f(
            GLES20.glGetUniformLocation(programId, "uPeakColor"),
            Color.red(peakColor) / 255f,
            Color.green(peakColor) / 255f,
            Color.blue(peakColor) / 255f
        )

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.e(TAG, "Shader compile error: ${GLES20.glGetShaderInfoLog(shader)}")
        }
        return shader
    }
}
