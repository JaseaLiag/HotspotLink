package liang.hotspot.link

import android.content.Context
import android.media.AudioManager
import android.os.*
import android.telecom.TelecomManager
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

const val WATCH=3
const val GUARDED_OFF=4
const val TRIAL_OFF=5
const val EVENT_DESCRIPTOR="liang.hotspot.link.Event"
const val BRIDGE_DESCRIPTOR="liang.hotspot.link.Bridge"
const val DEVICE_BUSY="通话中，推迟关闭"
const val OCCUPIED="设备连接或数量未知，取消关闭"
const val FEED_UNAVAILABLE="无法读取 AirSIM 活动"
const val FEED_ON="正在监听 AirSIM"
const val FEED_AP=1
const val FEED_PACKET=2
const val FEED_STOP=3
const val FEED_START=4
const val FEED_ERROR=5
const val FEED_ABSENT=6
const val FEED_MISMATCH=7

// The shell process sends only an event kind, hotspot state, aggregate count
// and timestamp over a private callback. Never send log lines or device IDs.
class AirWatch(private val shell:Context, private val sink:IBinder, private val appUid:Int, private val mismatch:Boolean) {
    private val wifi=shell.getSystemService(Context.WIFI_SERVICE)!!
    @Volatile private var active=true
    @Volatile private var reader:java.lang.Process?=null
    @Volatile private var clients=UNKNOWN
    @Volatile private var state=UNKNOWN
    @Volatile private var recent:Long?=null
    private var callback:Any?=null
    private var registration=0
    private val h=Handler(Looper.getMainLooper())
    private val death=IBinder.DeathRecipient { close() }
    fun start() {
        sink.linkToDeath(death,0)
        h.post {
            if(active) {
                state=apState()
                emit(FEED_AP)
                register()
            }
        }
        Thread({ readSignals() },"AirLink").start()
    }
    private fun emit(code:Int, t:Long=SystemClock.elapsedRealtime()) {
        if(!active) return
        val data=Parcel.obtain()
        try {
            data.writeInterfaceToken(EVENT_DESCRIPTOR)
            data.writeInt(state)
            data.writeInt(clients)
            data.writeLong(t)
            sink.transact(code,data,null,IBinder.FLAG_ONEWAY)
        } catch(_:RemoteException) { close() } finally { data.recycle() }
    }
    private fun readSignals() {
        if(appUid<10000) { emit(if(mismatch) FEED_MISMATCH else FEED_ABSENT); return }
        // -T 1 attaches to live output. Ignore the one possible pre-attach entry.
        // The expression runs inside logcat before output reaches this reader.
        for (attempt in 0..3) {
            if(!active) return
            val wallStart=System.currentTimeMillis()
            try {
                val process=ProcessBuilder("/system/bin/logcat","-b","main","-v","threadtime",
                    "-v","epoch","-T","1","--uid=$appUid","-e",AirMarker.LOG_FILTER,
                    "AirSIMBridge:I","*:S").redirectErrorStream(true).start()
                reader=process
                if(!active){ process.destroy();return }
                recent=null
                emit(FEED_START)
                process.inputStream.bufferedReader().useLines { lines ->
                    for(line in lines) {
                        if(!active) break
                        val event=AirMarker.parse(line,wallStart,System.currentTimeMillis()) ?: continue
                        val t=SystemClock.elapsedRealtime()
                        recent=if(event==Signal.TRAFFIC) t else null
                        emit(if(event==Signal.TRAFFIC) FEED_PACKET else FEED_STOP,t)
                    }
                }
            } catch(_:Exception) {
                // Only expose the category of failure, never stderr or log data.
            } finally {
                recent=null
                reader?.destroy()
                reader=null
            }
            if(!active) return
            emit(FEED_ERROR)
            if(attempt<3) Thread.sleep(longArrayOf(3000L,15000L,60000L)[attempt])
        }
    }
    private fun apState():Int = runCatching {
        wifi.javaClass.getMethod("getWifiApState").invoke(wifi) as Int
    }.getOrDefault(UNKNOWN)

    private fun unregister() {
        registration++
        val old=callback ?: return
        callback=null
        runCatching {
            val cl=Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
            wifi.javaClass.getMethod("unregisterSoftApCallback",cl).invoke(wifi,old)
        }
    }
    private fun register() {
        unregister()
        val epoch=registration
        runCatching {
            val cl=Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
            val listener=Proxy.newProxyInstance(javaClass.classLoader,arrayOf(cl)) { obj,m,a ->
                when(m.name) {
                    "hashCode" -> System.identityHashCode(obj)
                    "equals" -> obj === a?.getOrNull(0)
                    "toString" -> "HotspotCount"
                    else -> {
                        if(active && registration==epoch) {
                            when(m.name) {
                                "onStateChanged" -> {
                                    val next=a?.getOrNull(0) as? Int ?: UNKNOWN
                                    if(next!=state) {
                                        val refresh=next==ON
                                        clients=UNKNOWN
                                        state=next
                                        emit(FEED_AP)
                                        // New registration gives a fresh aggregate including zero.
                                        if(refresh) h.post { if(active && epoch==registration) register() }
                                    }
                                }
                                "onConnectedClientsChanged" -> if(a?.size==1 && state==ON) {
                                    val count=(a[0] as? List<*>)?.size ?: UNKNOWN
                                    if(count!=clients) { clients=count; emit(FEED_AP) }
                                }
                            }
                        }
                        null
                    }
                }
            }
            val executor=Executor { r -> h.post(r) }
            wifi.javaClass.getMethod("registerSoftApCallback",Executor::class.java,cl)
                .invoke(wifi,executor,listener)
            callback=listener
        }.onFailure { clients=UNKNOWN; emit(FEED_AP) }
    }
    // Local diagnostic only. A missing or restricted table never vetoes a handoff.
    fun routeHint():Int {
        val last=recent ?: return -1
        if(!active || Process.myUid()!=0 || appUid<10000 || state!=OFF ||
            SystemClock.elapsedRealtime()-last !in 0L..25000L) return -1
        val cm=shell.getSystemService(android.net.ConnectivityManager::class.java) ?: return -1
        val valid=shell.wifiPaths().validated
        val keys=RouteEvidence.localKeys(valid.flatMap { handle ->
            cm.getLinkProperties(android.net.Network.fromNetworkHandle(handle))
                ?.linkAddresses.orEmpty().map { it.address }
        })
        if(keys.isEmpty()) return -1
        var readable=false
        for(path in listOf("/proc/net/tcp","/proc/net/tcp6")) {
            val found=runCatching {
                java.io.File(path).useLines { rows -> RouteEvidence.matches(rows,appUid,keys) }
            }.getOrNull() ?: continue
            readable=true
            if(found && active && state==OFF && valid==shell.wifiPaths().validated) return 1
        }
        return if(readable) 0 else -1
    }
    fun closeGuard(trial:Boolean):String? {
        val expected=if(trial) 1 else 0
        if(!active || state!=ON || clients!=expected) return OCCUPIED
        val call=runCatching { shell.getSystemService(TelecomManager::class.java)?.isInCall }.getOrNull()
        val mode=runCatching { shell.getSystemService(AudioManager::class.java)?.mode }.getOrNull()
        if(call!=false || mode==null || mode!=AudioManager.MODE_NORMAL) return DEVICE_BUSY
        if(trial && !runCatching { shell.wifiPaths().usable }.getOrDefault(false)) return "Wi-Fi 未通过验证"
        val last=recent ?: return OCCUPIED
        if(!active || clients!=expected || state!=ON || SystemClock.elapsedRealtime()-last !in 0L..25000L) return OCCUPIED
        return null
    }
    fun close() {
        active=false
        reader?.destroy()
        runCatching { sink.unlinkToDeath(death,0) }
        h.post { unregister() }
    }
}

fun IBinder.watchLink(callback:IBinder, target:AirTarget?) {
    val input=Parcel.obtain()
    val output=Parcel.obtain()
    try {
        input.writeInterfaceToken(BRIDGE_DESCRIPTOR)
        input.writeStrongBinder(callback)
        input.writeInt(target?.uid ?: -1)
        input.writeInt(target?.variant?.wire ?: 0)
        check(transact(WATCH,input,output,0))
        output.readException()
        check(output.readString()=="ok")
    } finally { input.recycle();output.recycle() }
}
