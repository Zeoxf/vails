package com.vails.features.editor

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/** Neon Glow di GPU; rumusnya sama dengan GlowFx: rata-rata terang 25 titik, lalu blend screen berwarna. */
class NeonGlowEffect(private val color: Int, private val radius: Float, private val power: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : BaseGlShaderProgram(useHdr, 1) {
        private val program = try {
            GlProgram(VERTEX, FRAGMENT).apply {
                setBufferAttribute("aPos", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var width = 1
        private var height = 1

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            width = inputWidth
            height = inputHeight
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                program.setFloatsUniform("uStep", floatArrayOf(radius / width, radius / height))
                program.setFloatsUniform("uColor", floatArrayOf((color shr 16 and 255) / 255f,
                    (color shr 8 and 255) / 255f, (color and 255) / 255f))
                program.setFloatUniform("uPower", power)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try {
                program.delete()
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
        }
    }

    private companion object {
        const val VERTEX = """
            attribute vec4 aPos;
            varying vec2 vUv;
            void main() { gl_Position = aPos; vUv = aPos.xy * 0.5 + 0.5; }
        """

        // Media3 bekerja di ruang linear; hitung di gamma agar sama dengan preview lama.
        const val FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uStep;
            uniform vec3 uColor;
            uniform float uPower;
            varying vec2 vUv;
            vec3 gam(vec2 p) { return pow(texture2D(uTex, p).rgb, vec3(0.4545)); }
            void main() {
                float light = 0.0;
                for (int i = 0; i < 5; i++) {
                    for (int j = 0; j < 5; j++) {
                        vec3 c = gam(vUv + uStep * vec2(float(i - 2), float(j - 2)) * 0.5);
                        light += (c.r + c.g + c.b) / 3.0;
                    }
                }
                vec3 base = gam(vUv);
                vec3 glow = clamp(uColor * (light / 25.0) * uPower * 2.0, 0.0, 1.0);
                gl_FragColor = vec4(pow(base + (1.0 - base) * glow, vec3(2.2)), 1.0);
            }
        """
    }
}
