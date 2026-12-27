package com.yuanzhe.kotomo.ime

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message

/**
 * Scopes requests and replies to one IME instance on a process-wide engine queue.
 * Android can recreate the service on another display before the previous teardown finishes.
 * Only the main thread creates and retires sessions. An already running request finishes before
 * teardown, even when it posts more work after retirement.
 */
internal class EngineSession {
    @Volatile private var retired = false

    /** Discards late posts as well as work already queued when the service was destroyed. */
    private inner class ScopedHandler(looper: Looper) : Handler(looper) {
        /** Checks the owner at dispatch time, including callbacks posted from an in-flight job. */
        override fun dispatchMessage(msg: Message) {
            if (!retired) super.dispatchMessage(msg)
        }
    }

    val engine: Handler = ScopedHandler(worker.looper)
    val main: Handler = ScopedHandler(Looper.getMainLooper())

    /** Enqueues teardown before any subsequent service startup without joining on the UI thread. */
    fun retire(release: () -> Unit) {
        if (retired) return
        retired = true
        main.removeCallbacksAndMessages(null)
        engine.removeCallbacksAndMessages(null)
        worker.post(release)
    }

    companion object {
        /** Serializes native lifetime and user-requested data erasure even between service instances. */
        val worker by lazy { Handler(HandlerThread("kotomo-engine").apply { start() }.looper) }
    }
}
