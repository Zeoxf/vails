package com.vails.features.art

import com.vails.contract.ZipGuard
import java.io.*
import java.util.zip.*

/** `.vailsart`: manifest.txt + layerN.bin (ARGB mentah). Hanya data, tidak ada yang dieksekusi. */
object ArtProject {
    fun save(e: ArtEngine, file: File) {
        val tmp = File(file.path + ".tmp")
        // Huffman saja: rasio tetap kecil, jadi layer kosong tidak dianggap zip bomb oleh ZipGuard.
        object : ZipOutputStream(BufferedOutputStream(tmp.outputStream())) {
            init { def.setStrategy(Deflater.HUFFMAN_ONLY) }
        }.use { zip ->
            zip.putNextEntry(ZipEntry("manifest.txt"))
            val meta = e.layers.joinToString("\n") { "${it.visible}|${it.opacity}|${it.blend}|${it.name.replace('|', ' ').replace('\n', ' ')}" }
            zip.write("vailsart 1\n${e.w} ${e.h}\n$meta".toByteArray())
            e.layers.forEachIndexed { n, l ->
                zip.putNextEntry(ZipEntry("layer$n.bin"))
                val out = DataOutputStream(BufferedOutputStream(zip))
                l.px.forEach { out.writeInt(it) }
                out.flush()
            }
        }
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    /** Melempar IOException bila arsip tidak sah. */
    fun load(file: File, scratch: File): ArtEngine {
        if (ZipGuard.inspect(file, scratch) != ZipGuard.Verdict.Ok) throw IOException("Arsip ditolak")
        ZipFile(file).use { zip ->
            fun open(name: String) = zip.getInputStream(zip.getEntry(name) ?: throw IOException("$name hilang"))
            val lines = open("manifest.txt").use { s ->
                val buf = ByteArray(8192); var n = 0
                while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                String(buf, 0, n).split('\n')
            }
            val size = lines.getOrNull(1)?.split(' ')?.mapNotNull { it.toIntOrNull() }.orEmpty()
            if (lines[0] != "vailsart 1" || size.size != 2 || size.any { it !in 1..ArtEngine.MAX_SIDE } ||
                lines.size - 2 !in 1..ArtEngine.MAX_LAYERS) throw IOException("Manifest tidak sah")
            val layers = lines.drop(2).mapIndexed { n, line ->
                val p = line.split('|', limit = 4)
                if (p.size != 4) throw IOException("Layer tidak sah")
                val input = DataInputStream(BufferedInputStream(open("layer$n.bin")))
                val px = input.use { IntArray(size[0] * size[1]) { _ -> input.readInt() } }
                Layer(p[3], px, p[0].toBoolean(), (p[1].toFloatOrNull() ?: 1f).coerceIn(0f, 1f),
                    Blend.values().firstOrNull { it.name == p[2] } ?: Blend.NORMAL)
            }
            return ArtEngine(size[0], size[1], layers)
        }
    }
}
