package liang.hotspot.link

import android.content.Context
import android.os.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Shizuku UserService. Only two commands are accepted, with no shell input.
class Bridge(private val context: Context) : Binder() {
    override fun onTransact(code:Int, data:Parcel, reply:Parcel?, flags:Int):Boolean {
        if (code == 16777115) kotlin.system.exitProcess(0)
        if (code !in 1..2 || reply == null) return super.onTransact(code,data,reply,flags)
        data.enforceInterface("liang.hotspot.link.Bridge")
        val token = clearCallingIdentity()
        val result = try { applyHotspot(code == 1) }
            catch (e:Exception) { (e.cause ?: e).javaClass.simpleName + " " + (e.cause ?: e).message.orEmpty().take(90) }
            finally { restoreCallingIdentity(token) }
        reply.writeNoException()
        reply.writeString(result)
        return true
    }
    private fun applyHotspot(enable:Boolean):String {
        val shell = context.createPackageContext("com.android.shell",0)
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
        } else type.getMethod("stopTethering",Integer.TYPE).invoke(tm,0)
        repeat(16) {
            val state = ap() ?: return "已请求，状态未知"
            if(state==target) return "已确认"
            Thread.sleep(250)
        }
        return "未确认切换，请检查系统热点"
    }
}

fun IBinder.switchHotspot(on:Boolean):String {
    val input = Parcel.obtain()
    val output = Parcel.obtain()
    try {
        input.writeInterfaceToken("liang.hotspot.link.Bridge")
        check(transact(if(on) 1 else 2,input,output,0))
        output.readException()
        return output.readString()!!
    } finally { input.recycle(); output.recycle() }
}
