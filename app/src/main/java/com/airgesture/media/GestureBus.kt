package com.airgesture.media

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/** In-process event bus from the service to the screen. Everything is delivered on the main thread. */
object GestureBus {
    interface Listener {
        fun onRunning(running: Boolean) {}
        fun onHand(hand: HandSample?, phase: Phase, armProgress: Float) {}
        fun onGesture(g: Gesture) {}
        fun onStatus(text: String) {}
    }

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<Listener>()

    fun add(l: Listener) { listeners.add(l) }
    fun remove(l: Listener) { listeners.remove(l) }

    fun postRunning(b: Boolean) = main.post { listeners.forEach { it.onRunning(b) } }
    private class HandEvent(val hand: HandSample?, val phase: Phase, val progress: Float)
    private val pendingHand = java.util.concurrent.atomic.AtomicReference<HandEvent?>(null)

    /** Only the newest hand position is delivered: if the screen is busy, older ones are dropped
     *  instead of piling up on the main thread. */
    fun postHand(h: HandSample?, phase: Phase, armProgress: Float) {
        if (listeners.isEmpty()) return
        if (pendingHand.getAndSet(HandEvent(h, phase, armProgress)) != null) return
        main.post {
            val e = pendingHand.getAndSet(null) ?: return@post
            listeners.forEach { it.onHand(e.hand, e.phase, e.progress) }
        }
    }
    fun postGesture(g: Gesture) = main.post { listeners.forEach { it.onGesture(g) } }
    fun postStatus(s: String) = main.post { listeners.forEach { it.onStatus(s) } }
}
