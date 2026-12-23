package com.vails.core.recovery

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.vails.contract.CrashJournal
import com.vails.contract.Failures
import com.vails.contract.ModuleState
import com.vails.contract.StartupRecovery
import com.vails.core.ui.VailsToast
import java.io.File

/** Sambungan Android untuk [CrashJournal] dan [StartupRecovery]. Semua jalur di sini gagal-aman. */
object Recovery {
    private var journal: CrashJournal? = null
    private var state: StartupRecovery? = null
    private var operation = "-"
    private var started = 0
    private val live = HashMap<String, ModuleState>()
    private val recovering = HashSet<String>()

    /** Modul yang perlu diberitahukan ke pengguna di beranda (sekali). */
    @Volatile
    var notice: String? = null

    val report: StartupRecovery.Report get() = state?.report ?: StartupRecovery.Report()

    fun install(app: Application) {
        if (state != null) return
        try {
            val dir = File(app.filesDir, "recovery")
            @Suppress("DEPRECATION")
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            val version = info.versionName ?: "?"
            val j = CrashJournal(File(dir, "crash_journal.json"), version)
            val s = StartupRecovery(File(dir, "session.json"), version)
            journal = j
            state = s
            installHandler(j, s)
            val (exit, at) = lastExit(app)
            val r = s.onProcessStart(exit, at)
            notice = r.module ?: if (r.safeMode) "aplikasi" else null
            Failures.sink = { module, op, error -> j.record(error, module, op, fatal = false) }
            app.registerActivityLifecycleCallbacks(callbacks(s))
        } catch (e: Exception) {
            android.util.Log.e("VailsRecovery", "pemulihan tidak aktif: ${e.javaClass.simpleName}")
        }
    }

    private fun installHandler(j: CrashJournal, s: StartupRecovery) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val module = StartupRecovery.moduleForStack(error)
                s.recordCrash(module)
                j.record(error, module ?: "app", operation, fatal = true)
            } catch (ignored: Throwable) {
                // jangan pernah menghalangi handler sistem
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** Android 11+ bisa membedakan crash/native/ANR dari force stop atau pembunuhan karena memori. */
    private fun lastExit(context: Context): Pair<StartupRecovery.Exit, Long> {
        if (Build.VERSION.SDK_INT < 30) return StartupRecovery.Exit.UNKNOWN to 0L
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val last = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
                .firstOrNull { it.processName == context.packageName }
                ?: return StartupRecovery.Exit.BENIGN to 0L
            val fatal = last.reason == ApplicationExitInfo.REASON_CRASH ||
                last.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                last.reason == ApplicationExitInfo.REASON_ANR ||
                last.reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE
            (if (fatal) StartupRecovery.Exit.FATAL else StartupRecovery.Exit.BENIGN) to last.timestamp
        } catch (e: Exception) {
            StartupRecovery.Exit.UNKNOWN to 0L
        }
    }

    private fun callbacks(s: StartupRecovery) = object : Application.ActivityLifecycleCallbacks {
        private val main = Handler(Looper.getMainLooper())
        private val stable = Runnable { s.markStable() }

        override fun onActivityStarted(a: Activity) { started++ }
        override fun onActivityResumed(a: Activity) {
            s.foreground(StartupRecovery.moduleForClass(a.javaClass.name))
            main.removeCallbacks(stable)
            main.postDelayed(stable, STABLE_AFTER_MS)
        }
        override fun onActivityStopped(a: Activity) {
            started--
            if (started <= 0 && !a.isChangingConfigurations) {
                main.removeCallbacks(stable)
                s.background()
            }
        }
        override fun onActivityPaused(a: Activity) = Unit
        override fun onActivityCreated(a: Activity, b: Bundle?) = Unit
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) = Unit
        override fun onActivityDestroyed(a: Activity) = Unit
    }

    fun screen(module: String) { state?.foreground(module) }
    fun blocked(module: String) = state?.isBlocked(module) == true
    fun blocksRestore(module: String) = state?.blocksRestore(module) == true
    fun retry(module: String) {
        state?.retry(module)
        live.remove(module)
        recovering.add(module)
    }

    fun disable(module: String) {
        state?.disable(module)
        live.remove(module)
        recovering.remove(module)
    }

    fun moduleState(module: String): ModuleState = when {
        state?.isDisabled(module) == true -> ModuleState.DISABLED
        blocked(module) -> ModuleState.QUARANTINED
        else -> live[module]
            ?: if (state?.hasRecentFailure(module) == true) ModuleState.CRASHED else ModuleState.AVAILABLE
    }

    fun failureCount(module: String) = state?.failureCount(module) ?: 0
    fun quarantineReason(module: String) = state?.quarantineReason(module)
    fun entries(module: String) = journal?.entries()?.filter { it.module == module }.orEmpty()
    fun moduleReport(module: String): String = journal?.report(module) ?: "Jurnal tidak tersedia."

    fun clearResolved(module: String): Boolean =
        state?.clearResolved(module) == true && journal?.clear(module) == true
    fun journalReport(): String = journal?.report() ?: "Jurnal tidak tersedia."

    /**
     * Batas modul: tandai operasi, jalankan, dan bila gagal catat lalu kembalikan false.
     * Pemanggil wajib membersihkan view/resource setengah jadi.
     * [mark] = tulis penanda ke disk (untuk aksi yang bisa mematikan proses tanpa exception).
     */
    fun guard(module: String, op: String, mark: Boolean = false, block: () -> Unit): Boolean {
        operation = op
        val marker = if (mark) state?.begin(module) else null
        val stopping = op == "bongkar"
        if (stopping) live[module] = ModuleState.STOPPING
        if (mark) live[module] = if (module in recovering) ModuleState.RECOVERING else ModuleState.INITIALIZING
        return try {
            block()
            if (mark) {
                live[module] = ModuleState.RUNNING
                recovering.remove(module)
            }
            true
        } catch (t: Throwable) {
            if (!Failures.recoverable(t)) throw t
            live.remove(module)
            recovering.remove(module)
            state?.recordFailure(module)
            // Hanya gagal membuat/membuka modul yang langsung dikarantina; galat operasi lain cukup dicatat.
            if (mark) state?.quarantine(module, "$op: ${t.javaClass.simpleName}")
            journal?.record(t, module, op, fatal = false)
            false
        } finally {
            if (stopping) live.remove(module)
            marker?.let { state?.end(it) }
            operation = "setelah $op"
        }
    }

    /** Gerbang Activity modul: bila diisolasi atau gagal dibuka, tutup Activity dan kembali ke beranda. */
    fun enter(activity: Activity, module: String, block: () -> Unit): Boolean {
        if (!blocked(module) && guard(module, "open ${activity.javaClass.simpleName}", mark = true, block = block)) return true
        notice = module
        VailsToast.show(activity.applicationContext, "Modul $module tidak bisa dibuka; lihat Pemulihan di beranda")
        activity.finish()
        return false
    }

    private const val STABLE_AFTER_MS = 10_000L
}
