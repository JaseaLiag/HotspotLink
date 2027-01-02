@file:Suppress("UNUSED_PARAMETER")
package android.os
object SystemClock {
    var elapsed=0L
    fun elapsedRealtime()=elapsed
}
object Looper { fun getMainLooper()=this }
class Handler(loop:Looper) {
    companion object { val timers=mutableMapOf<Runnable,Long>() }
    fun postDelayed(r:Runnable,t:Long) { timers[r]=t }
    fun removeCallbacks(r:Runnable) { timers.remove(r) }
}
