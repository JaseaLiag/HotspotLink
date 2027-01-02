@file:Suppress("UNUSED_PARAMETER")
package android.app
import android.content.*
import android.os.*
class PendingIntent(val code:Int,val intent:Intent) {
    companion object {
        const val FLAG_IMMUTABLE=64
        fun getBroadcast(c:Context,code:Int,i:Intent,flags:Int):PendingIntent {
            check(flags==FLAG_IMMUTABLE)
            return PendingIntent(code,i)
        }
    }
}
class AlarmManager {
    companion object { const val ELAPSED_REALTIME_WAKEUP=2 }
    var exact=true
    var revoked=false
    var broken=false
    var registrations=0
    val jobs=mutableMapOf<Int,Pair<PendingIntent,Long>>()
    val listeners=mutableSetOf<OnAlarmListener>()
    fun interface OnAlarmListener { fun onAlarm() }
    fun canScheduleExactAlarms()=exact
    fun setExactAndAllowWhileIdle(type:Int,at:Long,p:PendingIntent) {
        if(revoked || !exact || broken) throw SecurityException()
        save(type,at,p)
    }
    fun setAndAllowWhileIdle(type:Int,at:Long,p:PendingIntent) {
        if(broken) error("alarm service offline")
        save(type,at,p)
    }
    private fun save(type:Int,at:Long,p:PendingIntent) {
        check(type==ELAPSED_REALTIME_WAKEUP)
        jobs[p.code]=p to at
        registrations++
    }
    fun setExact(type:Int,at:Long,tag:String,l:OnAlarmListener,h:Handler) {
        if(broken) error("alarm service offline")
        listeners.add(l)
    }
    fun cancel(p:PendingIntent){jobs.remove(p.code)}
    fun cancel(l:OnAlarmListener){listeners.remove(l)}
}
