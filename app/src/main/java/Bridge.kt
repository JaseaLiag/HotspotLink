package liang.hotspot.link

import android.content.Context
import android.os.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Fixed transactions only. No arbitrary commands, paths or user-defined filters.
class Bridge(private val context: Context) : Binder() {
    @Volatile private var watch:AirWatch?=null
    private val shell by lazy { context.createPackageContext("com.android.shell",0) }
    fun shutdown() { watch?.close(); watch=null }
    override fun onTransact(code:Int, data:Parcel, reply:Parcel?, flags:Int):Boolean {
        if (code == 16777115) { watch?.close(); kotlin.system.exitProcess(0) }
        if (code !in 1..CHECK_WIFI_ROUTE || reply == null) return super.onTransact(code,data,reply,flags)
        data.enforceInterface(BRIDGE_DESCRIPTOR)
        val token = clearCallingIdentity()
        if(code==GET_CONTROL_UID || code==CHECK_WIFI_ROUTE) {
            try {
                reply.writeNoException()
                val value=if(code==GET_CONTROL_UID) Process.myUid()
                    else runCatching { watch?.routeHint() ?: -1 }.getOrDefault(-1)
                reply.writeInt(value)
                return true
            } finally { restoreCallingIdentity(token) }
        }
        val result = try {
            if(code==WATCH) {
                val sink=requireNotNull(data.readStrongBinder())
                val expected=data.readInt()
                val codeId=data.readInt()
                val source=AirVariant.fromWire(codeId)?.let { shell.airTarget(it) }
                val verified=source?.matches(codeId,expected)==true
                val uid=if(verified) expected else -1
                watch?.close()
                watch=AirWatch(shell,sink,uid,codeId!=0 && !verified).also { it.start() }
                "ok"
            } else applyHotspot(code == 1, code == GUARDED_OFF || code == TRIAL_OFF, code == TRIAL_OFF)
        }
            catch (e:Exception) { (e.cause ?: e).javaClass.simpleName + " " + (e.cause ?: e).message.orEmpty().take(90) }
            finally { restoreCallingIdentity(token) }
        reply.writeNoException()
        reply.writeString(result)
        return true
    }
    private fun applyHotspot(enable:Boolean,guard:Boolean,trial:Boolean):String {
        val wifi = shell.getSystemService(Context.WIFI_SERVICE)!!
        fun ap() = runCatching { wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as Int }.getOrNull()
        val target = if(enable) 13 else 11
        if(ap()==target) return "已符合规则"
        val tm = shell.getSystemService("tethering") ?: error("找不到网络共享服务")
        val type = Class.forName("android.net.TetheringManager")
        val latch = CountDownLatch(1)
        var result = ""
        if(enable) {
            val cb = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
            val proxy = java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader,arrayOf(cb)) { obj,m,a ->
                when(m.name) {
                    "onTetheringStarted" -> { latch.countDown(); null }
                    "onTetheringFailed" -> { result = "系统错误 ${a?.firstOrNull()}"; latch.countDown(); null }
                    "hashCode" -> System.identityHashCode(obj)
                    "equals" -> obj === a?.firstOrNull()
                    "toString" -> "HotspotCallback"
                    else -> null
                }
            }
            val ex = java.util.concurrent.Executor { it.run() }
            type.getMethod("startTethering",Integer.TYPE,java.util.concurrent.Executor::class.java,cb)
                .invoke(tm,0,ex,proxy)
            if(latch.await(5,TimeUnit.SECONDS) && result.isNotEmpty()) return result
        } else {
            if(guard) {
                val current=watch ?: return OCCUPIED
                current.closeGuard(trial)?.let { return it }
            }
            type.getMethod("stopTethering",Integer.TYPE).invoke(tm,0)
        }
        repeat(16) {
            val state = ap() ?: return "已请求，状态未知"
            if(state==target) return "已确认"
            Thread.sleep(250)
        }
        return "未确认切换，请检查系统热点"
    }
}

fun IBinder.switchHotspot(on:Boolean,guard:Boolean=false,trial:Boolean=false):String {
    val input = Parcel.obtain()
    val output = Parcel.obtain()
    try {
        input.writeInterfaceToken(BRIDGE_DESCRIPTOR)
        check(transact(if(on) 1 else if(trial) TRIAL_OFF else if(guard) GUARDED_OFF else 2,input,output,0))
        output.readException()
        return output.readString()!!
    } finally { input.recycle(); output.recycle() }
}
