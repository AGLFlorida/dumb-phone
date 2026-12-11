package com.aglflorida.dumbphone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.aglflorida.dumbphone.policy.PolicyManager
import com.aglflorida.dumbphone.session.AdminSession

/** Process-wide session state. Call from the main thread. */
object Lockdown {
    val session = AdminSession(SystemClock::elapsedRealtime)
    var onSessionEnded: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null

    fun openSession(context: Context) {
        val app = context.applicationContext
        session.open()
        timeout?.let(handler::removeCallbacks)
        timeout = Runnable { endSession(app) }
            .also { handler.postDelayed(it, AdminSession.DURATION_MILLIS) }
    }

    /** Ends any session and reapplies the full policy. */
    fun endSession(context: Context) {
        timeout?.let(handler::removeCallbacks)
        session.end()
        PolicyManager(context.applicationContext).reapply()
        onSessionEnded?.invoke()
    }
}
