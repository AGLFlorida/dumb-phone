package com.aglflorida.dumbphone.session

/**
 * The parent's unlock window. Held in memory only, so a reboot or process death ends it.
 * [clock] must be monotonic (`SystemClock.elapsedRealtime`), never wall-clock time.
 */
class AdminSession(private val clock: () -> Long) {
    private var deadline: Long? = null

    val isActive: Boolean get() = remainingMillis > 0

    val remainingMillis: Long get() = deadline?.let { maxOf(0, it - clock()) } ?: 0

    fun open() { deadline = clock() + DURATION_MILLIS }

    fun end() { deadline = null }

    companion object {
        const val DURATION_MILLIS = 10 * 60 * 1000L
    }
}
