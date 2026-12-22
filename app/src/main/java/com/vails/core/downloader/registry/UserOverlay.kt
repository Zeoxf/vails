package com.vails.core.downloader.registry

import com.vails.contract.SafeJsonFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Perubahan lokal atas satu provider (milik registry/bawaan). null = tidak diubah. */
data class UserOverride(val endpoint: String? = null, val enabled: Boolean? = null, val apiKey: String? = null) {
    val isEmpty: Boolean get() = endpoint == null && enabled == null && apiKey == null
}

/**
 * Lapisan lokal pengguna di atas registry (TIDAK pernah dikirim ke mana pun, tidak ikut rilis):
 *  - [removed]   id provider registry/bawaan yang disembunyikan (tombstone; tetap tersembunyi walau registry masih memuatnya)
 *  - [order]     urutan prioritas pilihan pengguna (daftar id). Id yang tak tercantum diurutkan setelahnya menurut `priority`
 *  - [added]     provider buatan pengguna
 *  - [overrides] ubah endpoint / aktif-nonaktif / kunci API per provider
 */
data class UserOverlay(
    val removed: Set<String> = emptySet(),
    val order: List<String> = emptyList(),
    val added: List<ProviderDescriptor> = emptyList(),
    val overrides: Map<String, UserOverride> = emptyMap(),
)

interface UserOverlayStore {
    fun load(): UserOverlay
    fun save(overlay: UserOverlay)
}

class MemoryUserOverlayStore(private var value: UserOverlay = UserOverlay()) : UserOverlayStore {
    @Synchronized override fun load() = value
    @Synchronized override fun save(overlay: UserOverlay) { value = overlay }
}

class FileUserOverlayStore(private val file: File) : UserOverlayStore {
    @Synchronized
    override fun load(): UserOverlay = read().value

    @Synchronized
    override fun save(overlay: UserOverlay) {
        if (!read().writable) throw IOException("${file.name} tidak bisa dibaca/dikarantina; tidak ditimpa")
        write(overlay)
    }

    private fun write(overlay: UserOverlay) =
        FileRegistryCache.atomicWrite(file, encode(overlay).toString().toByteArray(Charsets.UTF_8))

    private fun read(): SafeJsonFile.Loaded<UserOverlay> =
        SafeJsonFile.load(file, { UserOverlay() }, ::write) { text ->
            val o = JSONObject(text)
            val v = decode(o)
            SafeJsonFile.Parsed(v, v.added.size == (o.optJSONArray("added")?.length() ?: 0))
        }

    private fun decode(o: JSONObject): UserOverlay {
        fun strings(key: String): List<String> =
            o.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).ifEmpty { null } } }.orEmpty()
        val added = ArrayList<ProviderDescriptor>()
        o.optJSONArray("added")?.let { a ->
            for (i in 0 until a.length()) {
                val d = a.optJSONObject(i) ?: continue
                val (desc, _) = RegistryValidator.parseDescriptor(d, ProviderSource.USER)
                if (desc != null) added += desc.copy(apiKey = d.optString("apiKey", ""))
            }
        }
        val overrides = HashMap<String, UserOverride>()
        o.optJSONObject("overrides")?.let { ov ->
            ov.keys().forEach { id ->
                val x = ov.optJSONObject(id) ?: return@forEach
                overrides[id] = UserOverride(
                    endpoint = x.optString("endpoint", "").ifEmpty { null },
                    enabled = if (x.has("enabled")) x.optBoolean("enabled") else null,
                    apiKey = x.optString("apiKey", "").ifEmpty { null },
                )
            }
        }
        return UserOverlay(strings("removed").toSet(), strings("order"), added, overrides)
    }

    private fun encode(v: UserOverlay): JSONObject {
        val added = JSONArray()
        v.added.forEach { added.put(DescriptorJson.toJson(it, includeKey = true)) }
        val ov = JSONObject()
        v.overrides.forEach { (id, x) ->
            if (x.isEmpty) return@forEach
            val j = JSONObject()
            x.endpoint?.let { j.put("endpoint", it) }
            x.enabled?.let { j.put("enabled", it) }
            x.apiKey?.let { j.put("apiKey", it) }
            ov.put(id, j)
        }
        return JSONObject()
            .put("removed", JSONArray(v.removed.sorted()))
            .put("order", JSONArray(v.order))
            .put("added", added)
            .put("overrides", ov)
    }
}

/** Serialisasi descriptor (format yang sama dengan registry Raw). Kunci API hanya ikut bila diminta (berkas lokal). */
object DescriptorJson {
    fun toJson(d: ProviderDescriptor, includeKey: Boolean = false): JSONObject {
        val o = JSONObject()
            .put("id", d.id).put("name", d.name).put("adapter", d.adapter.name)
            .put("priority", d.priority).put("enabled", d.enabled)
        if (d.adapter != AdapterType.DIRECT_HTTP) o.put("endpoint", d.endpoint).put("mode", d.mode.name)
        if (d.platforms.isNotEmpty()) o.put("platforms", JSONArray(d.platforms.sorted()))
        if (d.hosts.isNotEmpty()) o.put("hosts", JSONArray(d.hosts.sorted()))
        if (d.auth != AuthScheme.NONE) o.put("auth", d.auth.name)
        if (d.minIntervalMs > 0) o.put("minIntervalMs", d.minIntervalMs)
        if (d.notes.isNotEmpty()) o.put("notes", d.notes)
        if (includeKey && d.apiKey.isNotEmpty()) o.put("apiKey", d.apiKey)
        return o
    }
}

/** Hasil gabungan registry (dasar) + lapisan pengguna. */
class MergeResult(val providers: List<ProviderDescriptor>, val overridden: Set<String>, val warnings: List<String>)

object RegistryMerger {
    fun merge(base: List<ProviderDescriptor>, overlay: UserOverlay): MergeResult {
        val warnings = ArrayList<String>()
        val overridden = LinkedHashSet<String>()

        fun applyOverride(d: ProviderDescriptor): ProviderDescriptor {
            val ov = overlay.overrides[d.id]
            if (ov == null || ov.isEmpty) return d
            var x = d
            ov.endpoint?.let { ep ->
                val err = if (d.adapter == AdapterType.DIRECT_HTTP) "DIRECT_HTTP tidak punya endpoint" else RegistryValidator.validateEndpoint(d.adapter, ep)
                if (err == null) { x = x.copy(endpoint = ep.trim()); overridden += d.id } else warnings += "override ${d.id} diabaikan: $err"
            }
            ov.enabled?.let { x = x.copy(enabled = it); overridden += d.id }
            ov.apiKey?.let { x = x.copy(apiKey = it); overridden += d.id }
            return x
        }

        val list = ArrayList<ProviderDescriptor>()
        for (d in base) {
            if (d.id in overlay.removed) continue
            list += applyOverride(d)
        }

        val ids = list.mapTo(HashSet()) { it.id }
        for (a in overlay.added) {
            val err = RegistryValidator.validate(a)
            when {
                err != null -> warnings += "provider saya ${a.id} diabaikan: $err"
                a.id in ids -> warnings += "provider saya ${a.id} diabaikan: id bentrok dengan provider lain"
                else -> { list += applyOverride(a.copy(source = ProviderSource.USER)); ids += a.id }
            }
        }

        val index = HashMap<String, Int>()
        list.forEachIndexed { i, d -> index[d.id] = i }
        val byId = list.associateBy { it.id }
        val first = overlay.order.distinct().mapNotNull { byId[it] }
        val firstIds = first.mapTo(HashSet()) { it.id }
        val rest = list.filter { it.id !in firstIds }.sortedWith(compareBy({ it.priority }, { index[it.id] }))

        val seen = HashSet<String>()
        val out = (first + rest).filter { seen.add(it.dedupKey()) }
        return MergeResult(out, overridden, warnings)
    }
}

/** Operasi pengeditan lokal (dipakai UI). Aman dipanggil dari thread mana pun. */
class UserRegistryEditor(private val store: UserOverlayStore) {

    fun overlay(): UserOverlay = store.load()

    /** null = berhasil; selain itu alasan penolakan. [takenIds] = id yang sudah dipakai provider lain. */
    @Synchronized
    fun add(d: ProviderDescriptor, takenIds: Set<String>): String? {
        val x = d.copy(source = ProviderSource.USER)
        RegistryValidator.validate(x)?.let { return it }
        if (x.id in takenIds || store.load().added.any { it.id == x.id }) return "id \"${x.id}\" sudah dipakai"
        val o = store.load()
        store.save(o.copy(added = o.added + x, order = listOf(x.id) + o.order))
        return null
    }

    /**
     * Pasang provider dari PROVIDER_BUNDLE: SELALU nonaktif dan di urutan alami (pengguna yang mengaktifkan).
     * [previous] = id dari versi paket sebelumnya. null = berhasil.
     */
    @Synchronized
    fun installBundle(list: List<ProviderDescriptor>, previous: Set<String>): String? {
        val o = store.load()
        val others = o.added.filterNot { it.id in previous }
        list.firstOrNull { d -> others.any { it.id == d.id } }?.let { return "id provider \"${it.id}\" sudah dipakai" }
        val added = list.map { it.copy(source = ProviderSource.USER, enabled = false, apiKey = "") }
        // Pilihan aktif/nonaktif pengguna dipertahankan hanya bila endpoint tidak berubah.
        val unchanged = added.filter { n -> o.added.any { it.id == n.id && it.endpoint == n.endpoint } }.map { it.id }.toSet()
        val stale = (previous + added.map { it.id }) - unchanged
        store.save(o.copy(added = others + added, overrides = o.overrides - stale, removed = o.removed - added.map { it.id }.toSet()))
        return null
    }

    @Synchronized
    fun removeBundle(ids: Set<String>) {
        val o = store.load()
        store.save(o.copy(added = o.added.filterNot { it.id in ids }, overrides = o.overrides - ids, order = o.order.filterNot { it in ids }))
    }

    @Synchronized
    fun remove(id: String) {
        val o = store.load()
        val wasUser = o.added.any { it.id == id }
        store.save(
            o.copy(
                added = o.added.filterNot { it.id == id },
                removed = if (wasUser) o.removed else o.removed + id,
                order = o.order.filterNot { it == id },
                overrides = o.overrides - id,
            )
        )
    }

    @Synchronized
    fun restoreRemoved() { store.save(store.load().copy(removed = emptySet())) }

    @Synchronized
    fun setEnabled(id: String, enabled: Boolean) = patch(id) { it.copy(enabled = enabled) }

    /** [endpoint] null/kosong = kembali ke endpoint asli. Mengembalikan alasan bila tidak valid. */
    @Synchronized
    fun setEndpoint(id: String, adapter: AdapterType, endpoint: String?): String? {
        val t = endpoint?.trim().orEmpty()
        if (t.isNotEmpty()) RegistryValidator.validateEndpoint(adapter, t)?.let { return it }
        val o = store.load()
        // Provider buatan pengguna: ubah langsung pada descriptor-nya.
        val own = o.added.firstOrNull { it.id == id }
        if (own != null) {
            if (t.isEmpty()) return "provider buatan sendiri tidak punya endpoint asli"
            store.save(o.copy(added = o.added.map { if (it.id == id) it.copy(endpoint = t) else it }))
            return null
        }
        patch(id) { it.copy(endpoint = t.ifEmpty { null }) }
        return null
    }

    @Synchronized
    fun setApiKey(id: String, key: String?) {
        val o = store.load()
        if (o.added.any { it.id == id }) {
            store.save(o.copy(added = o.added.map { if (it.id == id) it.copy(apiKey = key?.trim().orEmpty()) else it }))
        } else patch(id) { it.copy(apiKey = key?.trim()?.ifEmpty { null }) }
    }

    @Synchronized
    fun saveOrder(ids: List<String>) { store.save(store.load().copy(order = ids.distinct())) }

    /** Geser [id] sebesar [delta] posisi dalam [currentOrder] (urutan yang sedang tampil), lalu simpan. */
    @Synchronized
    fun move(id: String, delta: Int, currentOrder: List<String>) {
        val i = currentOrder.indexOf(id)
        val j = i + delta
        if (i < 0 || j !in currentOrder.indices) return
        val l = currentOrder.toMutableList()
        l.add(j, l.removeAt(i))
        saveOrder(l)
    }

    @Synchronized
    fun resetOverrides() { store.save(store.load().copy(overrides = emptyMap(), order = emptyList())) }

    private fun patch(id: String, f: (UserOverride) -> UserOverride) {
        val o = store.load()
        val next = f(o.overrides[id] ?: UserOverride())
        store.save(o.copy(overrides = if (next.isEmpty) o.overrides - id else o.overrides + (id to next)))
    }
}
