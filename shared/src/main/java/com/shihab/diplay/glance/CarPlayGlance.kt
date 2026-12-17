package com.shihab.diplay.glance

import com.shihab.diplay.iap2.wire.Iap2Frame
import com.shihab.diplay.util.AppLog
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What CarPlay is doing, at a glance, for widgets and other screens outside CarPlay: the next
 * maneuver from iAP2 route guidance (0x5201/0x5202) and the song from NowPlayingUpdate (0x5001).
 */
object CarPlayGlance {
    /** One state of the glance; [maneuverType] is Apple's RouteGuidanceManeuverType, null without a route. */
    data class Snapshot(
        val connected: Boolean = false,
        val maneuverType: Int? = null,
        val drivingSide: Int = 0,
        val distanceMeters: Int = 0,
        val road: String = "",
        /** Road currently being driven on; [road] is the one the next maneuver turns onto. */
        val currentRoad: String = "",
        val arrivalEpochSeconds: Long? = null,
        val remainingSeconds: Long? = null,
        val remainingMeters: Long? = null,
        val song: String? = null,
        val playing: Boolean = false,
    )

    private val route = GlanceRouteState()
    private val song = NowPlayingState()
    private var connected = false
    private var last = Snapshot()

    private val observers = CopyOnWriteArrayList<(Snapshot) -> Unit>()

    /** Each consumer owns its subscription. Callbacks run outside the route-state lock. */
    fun subscribe(listener: (Snapshot) -> Unit): Closeable {
        val observer: (Snapshot) -> Unit = { listener(it) }
        observers.add(observer)
        return Closeable { observers.remove(observer) }
    }

    private fun notifyObservers(snapshot: Snapshot) {
        for (observer in observers) {
            try {
                observer(snapshot)
            } catch (error: Exception) {
                AppLog.w("CarPlayGlance", "Snapshot observer failed", error)
            }
        }
    }

    /** Refresh time-dependent guidance even when no new metadata frame has arrived. */
    fun snapshot(): Snapshot {
        val (changed, current) = synchronized(this) { publishLocked() to last }
        changed?.let(::notifyObservers)
        return current
    }

    fun onFrame(frame: Iap2Frame) {
        val changed = synchronized(this) {
            when (frame.messageId) {
                GlanceRouteState.ROUTE_GUIDANCE_UPDATE, GlanceRouteState.ROUTE_GUIDANCE_MANEUVER_UPDATE ->
                    runCatching { route.accept(frame.messageId, frame.payload) }
                NowPlayingState.NOW_PLAYING_UPDATE -> runCatching { song.accept(frame) }
                else -> return
            }
            publishLocked()
        }
        changed?.let(::notifyObservers)
    }

    fun setConnected(next: Boolean) {
        val changed = synchronized(this) {
            if (connected == next) return
            connected = next
            if (!next) {
                route.clear()
                song.clear()
            }
            publishLocked()
        }
        changed?.let(::notifyObservers)
    }

    private fun publishLocked(): Snapshot? {
        val maneuver = route.currentApple()
        val current = song.current()
        val next = Snapshot(
            connected = connected,
            maneuverType = maneuver?.type,
            drivingSide = maneuver?.drivingSide ?: 0,
            distanceMeters = maneuver?.distanceMeters ?: 0,
            road = maneuver?.road.orEmpty(),
            currentRoad = maneuver?.currentRoad.orEmpty(),
            arrivalEpochSeconds = maneuver?.arrivalEpochSeconds,
            remainingSeconds = maneuver?.remainingSeconds,
            remainingMeters = maneuver?.remainingMeters,
            song = current?.text,
            playing = current?.playing ?: false,
        )
        if (next == last) return null
        last = next
        return next
    }
}
