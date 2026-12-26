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

/**
 * Menjalankan shader efek apa pun. Tiap parameter efek menjadi uniform p_<id>
 * (warna = vec3, lainnya float), jadi efek baru cukup menulis isi fungsi fx().
 */
class ShaderFx(private val body: String, private val values: Map<FxParam, Float>, private val mix: Float) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = object : BaseGlShaderProgram(useHdr, 1) {
        private val program = try {
            GlProgram(VERTEX, fragment()).apply {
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
                // Uniform yang tidak dipakai shader dibuang kompilator, jadi boleh gagal diisi.
                fun set(name: String, value: FloatArray) = runCatching {
                    if (value.size == 1) program.setFloatUniform(name, value[0]) else program.setFloatsUniform(name, value)
                }
                set("uSize", floatArrayOf(width.toFloat(), height.toFloat()))
                set("uMix", floatArrayOf(mix))
                values.forEach { (param, v) ->
                    set("p_${param.id}", if (param.type != ParamType.COLOR) floatArrayOf(v) else v.toInt().let {
                        floatArrayOf((it shr 16 and 255) / 255f, (it shr 8 and 255) / 255f, (it and 255) / 255f)
                    })
                }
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

    private fun fragment() = HEAD + values.keys.joinToString("") {
        "uniform ${if (it.type == ParamType.COLOR) "vec3" else "float"} p_${it.id};\n"
    } + HELPERS + "vec3 fx(vec3 base) {\n" + body + "\n}\n" + MAIN

    companion object {
        private const val VERTEX = """
            attribute vec4 aPos;
            varying vec2 vUv;
            void main() { gl_Position = aPos; vUv = aPos.xy * 0.5 + 0.5; }
        """

        private const val HEAD = """
            precision highp float;
            uniform sampler2D uTex;
            uniform vec2 uSize;
            uniform float uMix;
            varying vec2 vUv;
        """

        // at(dx, dy): warna (gamma) pada jarak piksel dari titik ini, y ke bawah seperti jalur CPU.
        private const val HELPERS = """
            vec3 at(float dx, float dy) { return pow(texture2D(uTex, vUv + vec2(dx, -dy) / uSize).rgb, vec3(0.4545)); }
            float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
            vec3 screen(vec3 a, vec3 light) { return a + (1.0 - a) * clamp(light, 0.0, 1.0); }
            vec2 pixel() { return floor(vec2(vUv.x, 1.0 - vUv.y) * uSize); }
            vec3 blur(float r) {
                vec3 s = vec3(0.0);
                for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) s += at(float(i) * r * 0.5, float(j) * r * 0.5);
                return s / 25.0;
            }
            vec3 bright(float r, float limit) {
                vec3 s = vec3(0.0);
                for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++)
                    s += max(at(float(i) * r * 0.5, float(j) * r * 0.5) - limit, 0.0);
                return s / 25.0;
            }
            vec3 disk(float r) {
                vec3 s = vec3(0.0);
                for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++)
                    if (i * i + j * j <= 4) s += at(float(i) * r * 0.5, float(j) * r * 0.5);
                return s / 13.0;
            }
        """

        private const val MAIN = """
            void main() {
                vec3 base = at(0.0, 0.0);
                vec3 result = clamp(fx(base), 0.0, 1.0);
                gl_FragColor = vec4(pow(mix(base, result, uMix), vec3(2.2)), 1.0);
            }
        """

        /** Semua efek aktif punya shader dan tidak dianimasikan. */
        fun supports(fx: List<Fx>) = fx.all { !it.on || (ProFx.DEFS[it.type]?.gpu?.isNotEmpty() == true && !it.animated) }

        fun chain(fx: List<Fx>, at: Long): List<ShaderFx> = fx.filter { it.on }.mapNotNull { item ->
            val def = ProFx.DEFS[item.type]?.takeIf { it.gpu.isNotEmpty() } ?: return@mapNotNull null
            ShaderFx(def.gpu, def.params.associateWith { item.paramAt(it, at) }, item.amount)
        }
    }
}
