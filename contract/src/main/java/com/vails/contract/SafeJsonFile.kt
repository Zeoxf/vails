package com.vails.contract

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Baca/tulis JSON anti-wipe: berkas yang gagal di-parse DIPINDAHKAN ke `<name>.corrupt-<timestamp>`
 * sebelum boleh ditulis ulang. Bila karantina/baca gagal, [Loaded.writable] = false (jangan menulis).
 */
object SafeJsonFile {
    class Loaded<T>(val value: T, val writable: Boolean)

    /** [complete] = false bila ada entri yang terpaksa dilewati. */
    class Parsed<T>(val value: T, val complete: Boolean = true)

    fun <T> load(file: File, empty: () -> T, rewrite: (T) -> Unit, parse: (String) -> Parsed<T>): Loaded<T> {
        if (!file.exists()) return Loaded(empty(), true)
        val text = try {
            file.readText()
        } catch (e: IOException) {
            return Loaded(empty(), false) // gagal baca bukan berarti rusak: jangan sentuh berkasnya
        } catch (e: OutOfMemoryError) {
            return Loaded(empty(), false)
        }
        val parsed = try {
            parse(text)
        } catch (e: Exception) {
            return Loaded(empty(), quarantine(file) != null)
        } catch (e: StackOverflowError) { // JSON bersarang tak wajar = berkas rusak
            return Loaded(empty(), quarantine(file) != null)
        } catch (e: OutOfMemoryError) {
            return Loaded(empty(), false) // memori kurang bukan bukti rusak
        }
        if (parsed.complete) return Loaded(parsed.value, true)
        if (quarantine(file) == null) return Loaded(parsed.value, false)
        try {
            rewrite(parsed.value) // simpan entri yang selamat; aslinya sudah ada di karantina
        } catch (e: IOException) {
            // tidak fatal: salinan asli aman
        }
        return Loaded(parsed.value, true)
    }

    fun quarantine(file: File, now: Long = System.currentTimeMillis()): File? {
        var target = File(file.parentFile, "${file.name}.corrupt-$now")
        var n = 1
        while (target.exists()) target = File(file.parentFile, "${file.name}.corrupt-$now-${n++}")
        if (file.renameTo(target)) return target
        return try {
            file.copyTo(target)
        } catch (e: IOException) {
            null
        }
    }

    /** .tmp + fsync + rename. Gagal = IOException dan berkas lama tetap utuh. */
    @Throws(IOException::class)
    fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.flush()
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) throw IOException("Gagal menyimpan ${file.name}")
    }
}
