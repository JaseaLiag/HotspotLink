package liang.hotspot.link

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

val Context.preciseWake:Boolean get()=runCatching {
    getSystemService(AlarmManager::class.java)!!.canScheduleExactAlarms()
}.getOrDefault(false)
val Context.auditEnabled:Boolean get()=prefs.getBoolean("auditScreenOff",false)

class WakeReceiver:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        if(!c.enabled) return
        val code=i.getIntExtra("slot",-1)
        if(code !in WakeTimer.SWITCH..WakeTimer.AUDIT) return
        // The immutable, explicit intent carries no desired state. Always use
        // current policy. A dead service must warm up and re-check from scratch.
        val live=WakeTimer.timers[code]
        if(live!=null) live.fire("系统唤醒")
        else if(!Monitor.running && code!=WakeTimer.AUDIT) runCatching {
            c.startForegroundService(Intent(c,Monitor::class.java))
        }.onFailure { c.logLine("系统限制了后台恢复，请打开热点联动") }
    }
}

// One pending operation per purpose. This class and the receiver run on main.
// Handler.postDelayed uses uptime. A second, elapsed-time route also runs
// during suspend, subject to Android alarm restrictions and user grants.
class WakeTimer(private val c:Context,private val code:Int,private val tick:()->Unit) {
    companion object {
        const val SWITCH=71
        const val CONNECT=72
        const val AUDIT=73
        internal val timers=mutableMapOf<Int,WakeTimer>()
    }
    private val slot=DeadlineSlot()
    private val h=Handler(Looper.getMainLooper())
    private val alarms=c.getSystemService(AlarmManager::class.java)!!
    private val intent=PendingIntent.getBroadcast(c,code,
        Intent(c,WakeReceiver::class.java).putExtra("slot",code),PendingIntent.FLAG_IMMUTABLE)
    private val local=Runnable { fire("进程计时") }
    private val listener=AlarmManager.OnAlarmListener { fire("系统计时") }
    private var usingListener=false
    private var usingIntent=false
    private var warned=false
    val pending get()=slot.at!=null
    private fun unschedule(){
        h.removeCallbacks(local)
        if(usingListener) runCatching { alarms.cancel(listener) }
        if(usingIntent) runCatching { alarms.cancel(intent) }
        usingListener=false
        usingIntent=false
        if(timers[code]===this) timers.remove(code)
    }
    fun cancel() { schedule(null) }
    fun schedule(at:Long?) {
        val precise=at!=null && code!=AUDIT && c.preciseWake
        if(!slot.replace(at,precise)) return
        unschedule()
        val whenDue=slot.at ?: return
        timers[code]=this
        val delay=(whenDue-SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        h.postDelayed(local,delay)
        if(delay==0L) return
        val type=AlarmManager.ELAPSED_REALTIME_WAKEUP
        if(precise) usingIntent=runCatching {
            alarms.setExactAndAllowWhileIdle(type,whenDue,intent)
        }.isSuccess
        if(!usingIntent) {
            if(code!=AUDIT) usingListener=runCatching {
                alarms.setExact(type,whenDue,"HotspotLink:deadline",listener,h)
            }.isSuccess
            usingIntent=runCatching { alarms.setAndAllowWhileIdle(type,whenDue,intent) }.isSuccess
            if(!warned && (!usingIntent || precise)) {
                warned=true
                c.logLine("系统唤醒受限，已改用备用计时")
            }
        }
    }
    internal fun fire(source:String) {
        val late=slot.take(SystemClock.elapsedRealtime()) ?: return
        unschedule()
        if(!c.enabled) return
        if(code==SWITCH && (late>1500L || !c.power.isInteractive))
            c.logLine("$source · 到期延迟 ${late} ms")
        tick()
    }
}
