package com.vails.features.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.nio.ByteBuffer

/** Cadangan untuk efek tanpa shader: frame dibaca ke CPU, diolah mesin foto, lalu dikembalikan. */
class CpuFx(private val app: Context, private val state: EditState, private val clock: (() -> Long)? = null) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : BaseGlShaderProgram(useHdr, 1) {
        private val renderer = PhotoRenderer(app)
        private var program: GlProgram? = null
        private var width = 1
        private var height = 1
        private var texture = 0

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            width = inputWidth
            height = inputHeight
            return Size(inputWidth, inputHeight)
        }

        private fun pass(source: Int, gamma: Float) {
            val p = program ?: GlProgram(VERTEX, FRAGMENT).also {
                it.setBufferAttribute("aPos", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
                program = it
            }
            p.use()
            p.setSamplerTexIdUniform("uTex", source, 0)
            p.setFloatUniform("uGamma", gamma)
            p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                // 1. gambar dalam gamma lalu baca; 2. olah di CPU; 3. unggah dan kembalikan ke linear.
                pass(inputTexId, 0.4545f)
                val buffer = ByteBuffer.allocateDirect(width * height * 4)
                GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
                val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(buffer) }
                val flip = Matrix().apply { preScale(1f, -1f) }
                val upright = Bitmap.createBitmap(raw, 0, 0, width, height, flip, false).copy(Bitmap.Config.ARGB_8888, true)
                val done = renderer.renderVideoFrame(upright, state, clock?.invoke() ?: (state.inMs + presentationTimeUs / 1000), 0)
                val back = Bitmap.createBitmap(done, 0, 0, done.width, done.height, flip, false)
                if (texture == 0) texture = IntArray(1).also { GLES20.glGenTextures(1, it, 0) }[0]
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                for (key in intArrayOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER))
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, key, GLES20.GL_LINEAR)
                for (key in intArrayOf(GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_TEXTURE_WRAP_T))
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, key, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, back, 0)
                pass(texture, 2.2f)
            } catch (e: Exception) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            runCatching { program?.delete() }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPos;
            varying vec2 vUv;
            void main() { gl_Position = aPos; vUv = aPos.xy * 0.5 + 0.5; }
        """
        const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uTex;
            uniform float uGamma;
            varying vec2 vUv;
            void main() { gl_FragColor = vec4(pow(texture2D(uTex, vUv).rgb, vec3(uGamma)), 1.0); }
        """
    }
}
