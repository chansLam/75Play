package com.shihab.diplay

import android.app.Activity
import java.lang.ref.WeakReference

/**
 * Points the focused activity's volume keys at the navigation stream while a prompt is
 * playing, and back at the media stream when it ends. Music and navigation stay on
 * different AudioTrack streams; this only chooses which one the knob edits.
 */
internal object CarPlayVolumeTarget {
    @Volatile private var navigationStream: Int? = null
    @Volatile private var activity: WeakReference<Activity>? = null
    private var navigationOwner: Any? = null

    /** A retired sink can finish its prompt after a replacement has already started one. */
    fun navigationListener(): (Int?) -> Unit {
        val owner = Any()
        return { stream -> navigation(owner, stream) }
    }

    private fun navigation(owner: Any, stream: Int?) {
        synchronized(this) {
            if (stream == null && navigationOwner !== owner) return
            navigationOwner = if (stream == null) null else owner
            navigationStream = stream
        }
        val target = activity ?: return
        target.get()?.runOnUiThread { target.get()?.let(::apply) }
    }

    fun attach(host: Activity) {
        activity = WeakReference(host)
        host.runOnUiThread { apply(host) }
    }

    fun detach(host: Activity) {
        if (activity?.get() === host) activity = null
    }

    private fun apply(host: Activity) {
        if (activity?.get() !== host || host.isDestroyed) return
        val media = AirPlayPersistence.loadMediaAudioChannel(host).let {
            if (it != 0) it else AirPlayPersistence.DEFAULT_MEDIA_AUDIO_CHANNEL
        }
        host.volumeControlStream = navigationStream ?: media
    }
}
