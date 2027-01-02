package liang.hotspot.link

// All deadlines are based on elapsedRealtime, which includes time spent asleep.
class Rule {
    private var lost: Long? = null
    fun update(wifi: Boolean, now: Long): Long {
        if (wifi) { lost = null; return 0 }
        val since = lost ?: now.also { lost = it }
        return (LOSS_MS - (now - since)).coerceAtLeast(0)
    }
    fun elapsed(now: Long) = lost?.let { (now - it).coerceAtLeast(0) } ?: 0L
}

// One state machine per monitoring session. A wake-up or a repeated network
// event alone must not override a manual hotspot change.
class SwitchPlan {
    private val rule = Rule()
    var connected: Boolean? = null
        private set
    var airplane = false
        private set
    var pending = false
        private set
    @Volatile var generation = 0L
        private set
    val blocked get() = connected == false && airplane
    fun observe(wifi: Boolean, flight: Boolean, now: Long): Boolean {
        if (connected == wifi && airplane == flight) return false
        generation++
        connected = wifi
        airplane = flight
        rule.update(wifi || flight, now)
        pending = !blocked
        return true
    }
    fun refresh() {
        if (connected != null && !blocked) pending = true
    }
    fun delay(now: Long) = if (pending) rule.update(connected == true, now) else null
    fun elapsed(now: Long) = rule.elapsed(now)
    fun claim(now: Long, ready: Boolean, busy: Boolean): Long? {
        if (busy || !ready || delay(now) != 0L) return null
        pending = false
        return generation
    }
}

// Limit failed background binds. A fresh Shizuku binder or a new network
// transition gives another opportunity without a periodic wake-up.
class Reconnect {
    private var attempts = 0
    private val intervals = longArrayOf(1500L, 5000L, 15000L)
    fun next(): Long? = intervals.getOrNull(attempts)?.also { attempts++ }
    fun reset() { attempts = 0 }
}
