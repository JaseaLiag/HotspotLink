@file:Suppress("UNUSED_PARAMETER")
package android.content
import android.app.AlarmManager
class Context {
    var enabled=true
    var starts=0
    val alarms=AlarmManager()
    val prefs=this
    val power=this
    var isInteractive=false
    fun getBoolean(key:String,default:Boolean)=default
    fun getSystemService(type:Class<AlarmManager>):AlarmManager?=alarms
    fun startForegroundService(i:Intent){ starts++ }
    fun logLine(s:String) { }
}
class Intent(c:Context,val clazz:Class<*>) {
    private val args=mutableMapOf<String,Int>()
    fun putExtra(key:String,v:Int)=apply { args[key]=v }
    fun getIntExtra(key:String,d:Int)=args[key] ?: d
}
abstract class BroadcastReceiver { abstract fun onReceive(c:Context,i:Intent) }
