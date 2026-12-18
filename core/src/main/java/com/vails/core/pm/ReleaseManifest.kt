package com.vails.core.pm

import com.vails.core.security.Sha256
import org.json.JSONException
import org.json.JSONObject

enum class PackageType { APK, ZIP }

data class ManifestPackage(
    val id: String,
    val type: PackageType,
    val name: String,
    val packageName: String?,
    val versionName: String,
    val versionCode: Long,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
)

data class ReleaseManifest(
    val manifestVersion: Int,
    val versionName: String,
    val versionCode: Long,
    val packages: List<ManifestPackage>,
)

class ManifestParseException(message: String, cause: Throwable? = null) : Exception(message, cause)

object ManifestParser {
    private val SAFE_ID = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")

    fun parse(json: String): ReleaseManifest {
        try {
            val root = JSONObject(json)
            val version = root.getInt("manifestVersion")
            if (version != 1) throw ManifestParseException("manifestVersion tidak didukung: $version")
            val release = root.getJSONObject("release")
            val arr = root.getJSONArray("packages")
            val packages = ArrayList<ManifestPackage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (!SAFE_ID.matches(id)) throw ManifestParseException("id paket tidak aman: $id")
                val type = when (o.getString("type").lowercase()) {
                    "apk" -> PackageType.APK
                    "zip" -> PackageType.ZIP
                    else -> throw ManifestParseException("type paket tidak dikenal untuk $id")
                }
                val packageName = o.optString("packageName", "").ifEmpty { null }
                if (type == PackageType.APK && packageName == null) {
                    throw ManifestParseException("packageName wajib untuk APK: $id")
                }
                val url = o.getString("url")
                if (!url.startsWith("https://")) throw ManifestParseException("URL harus https: $id")
                val sha = o.getString("sha256")
                if (!Sha256.isValidHex(sha)) throw ManifestParseException("sha256 tidak valid: $id")
                packages.add(
                    ManifestPackage(
                        id = id,
                        type = type,
                        name = o.optString("name", id),
                        packageName = packageName,
                        versionName = o.optString("versionName", ""),
                        versionCode = o.getLong("versionCode"),
                        url = url,
                        sha256 = sha.lowercase(),
                        sizeBytes = o.optLong("sizeBytes", 0),
                    )
                )
            }
            return ReleaseManifest(
                manifestVersion = version,
                versionName = release.getString("versionName"),
                versionCode = release.getLong("versionCode"),
                packages = packages,
            )
        } catch (e: JSONException) {
            throw ManifestParseException("manifest.json rusak: ${e.message}", e)
        }
    }
}
