package com.vails.core.viewer

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/** Tombol putar/jeda di jendela PiP sistem. */
@RequiresApi(26)
class PipControls(
    private val activity: Activity,
    private val isPlaying: () -> Boolean,
    private val toggle: () -> Unit,
) {
    private val action = activity.packageName + ".PIP_TOGGLE"
    private var registered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            toggle()
            refresh()
        }
    }

    fun start() {
        ContextCompat.registerReceiver(activity, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
        refresh()
    }

    fun refresh() {
        if (!registered) return
        val playing = isPlaying()
        val label = if (playing) "Jeda" else "Putar"
        val icon = if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val intent = PendingIntent.getBroadcast(
            activity, 0, Intent(action).setPackage(activity.packageName), PendingIntent.FLAG_IMMUTABLE,
        )
        val remote = RemoteAction(Icon.createWithResource(activity, icon), label, label, intent)
        activity.setPictureInPictureParams(PictureInPictureParams.Builder().setActions(listOf(remote)).build())
    }

    fun stop() {
        if (!registered) return
        registered = false
        activity.unregisterReceiver(receiver)
    }
}
