package com.vails.core.downloader.provider

import android.content.Context

/**
 * Kebijakan per provider (1.2.2 part 9).
 *  - [timeoutSec] batas waktu tahap RESOLVE; 0 = bawaan (hanya timeout socket transport).
 *  - [retries]    percobaan ulang tambahan untuk resolve yang gagal sementara (0..3).
 * Tahap unduh tetap memakai timeout transport + backoff penjadwal.
 */
data class ProviderPolicy(val timeoutSec: Int = 0, val retries: Int = 0) {
    fun normalized() = ProviderPolicy(
        timeoutSec = if (timeoutSec <= 0) 0 else timeoutSec.coerceIn(MIN_TIMEOUT, MAX_TIMEOUT),
        retries = retries.coerceIn(0, MAX_RETRIES),
    )

    companion object {
        const val MIN_TIMEOUT = 5
        const val MAX_TIMEOUT = 120
        const val MAX_RETRIES = 3

        /** null = valid; selain itu pesan galat untuk form. */
        fun validate(timeoutSec: Int?, retries: Int?): String? {
            if (timeoutSec == null || retries == null) return "Isi angka bulat"
            if (timeoutSec != 0 && timeoutSec !in MIN_TIMEOUT..MAX_TIMEOUT) return "Batas waktu: 0 (bawaan) atau $MIN_TIMEOUT–$MAX_TIMEOUT dtk"
            if (retries !in 0..MAX_RETRIES) return "Percobaan ulang: 0–$MAX_RETRIES"
            return null
        }
    }
}

interface ProviderPolicyStore {
    fun get(providerId: String): ProviderPolicy
    fun put(providerId: String, policy: ProviderPolicy)
}

class MemoryProviderPolicyStore : ProviderPolicyStore {
    private val map = HashMap<String, ProviderPolicy>()
    @Synchronized override fun get(providerId: String) = map[providerId] ?: ProviderPolicy()
    @Synchronized override fun put(providerId: String, policy: ProviderPolicy) { map[providerId] = policy.normalized() }
}

class PrefsProviderPolicyStore(context: Context) : ProviderPolicyStore {
    private val prefs = context.applicationContext.getSharedPreferences("vails_provider_policy", Context.MODE_PRIVATE)

    override fun get(providerId: String): ProviderPolicy =
        ProviderPolicy(prefs.getInt("t_$providerId", 0), prefs.getInt("r_$providerId", 0)).normalized()

    override fun put(providerId: String, policy: ProviderPolicy) {
        val p = policy.normalized()
        prefs.edit().putInt("t_$providerId", p.timeoutSec).putInt("r_$providerId", p.retries).apply()
    }
}
