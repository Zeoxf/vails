package com.vails.features.editor.studio

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import java.util.concurrent.Executors

/**
 * Thumbnail galeri dirender hanya untuk kartu yang terlihat, maksimal 3×3 per putaran,
 * setelah scroll berhenti dan di luar main thread.
 */
internal class LazyThumbs(
    private val host: View,
    private val cache: android.util.LruCache<String, Bitmap>,
) {
    private class Job(val view: ImageView, val key: String, val render: () -> Bitmap?, val show: (Bitmap) -> Unit)

    private val main = Handler(Looper.getMainLooper())
    private val pending = ArrayList<Job>()
    private var busy = false
    private var waiting = false
    private val load = Runnable { waiting = false; next() }
    // Bagian yang dibuka tanpa scroll juga harus memicu pemuatan.
    private val laid = ViewTreeObserver.OnGlobalLayoutListener { if (pending.isNotEmpty() && !waiting) schedule() }
    private val scrolled = ViewTreeObserver.OnScrollChangedListener { schedule() }

    init {
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnScrollChangedListener(scrolled)
                v.viewTreeObserver.addOnGlobalLayoutListener(laid)
                schedule()
            }
            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.removeOnScrollChangedListener(scrolled)
                v.viewTreeObserver.removeOnGlobalLayoutListener(laid)
                main.removeCallbacks(load)
                waiting = false
            }
        })
    }

    fun clear() = pending.clear()

    fun add(view: ImageView, key: String, render: () -> Bitmap?, show: (Bitmap) -> Unit) {
        cache.get(key)?.let { return show(it) }
        pending.add(Job(view, key, render, show))
        schedule()
    }

    private fun schedule() {
        main.removeCallbacks(load)
        waiting = true
        main.postDelayed(load, 80)
    }

    private fun next() {
        if (busy) return
        val seen = Rect()
        val batch = pending.filter { it.view.isShown && it.view.getGlobalVisibleRect(seen) }.take(9)
        if (batch.isEmpty()) return
        pending.removeAll(batch.toSet())
        busy = true
        worker.execute {
            for (job in batch) {
                val bitmap = cache.get(job.key) ?: runCatching(job.render).getOrNull()?.also { cache.put(job.key, it) }
                if (bitmap != null) main.post { job.show(bitmap) }
            }
            main.post { busy = false; schedule() }
        }
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor()
    }
}
