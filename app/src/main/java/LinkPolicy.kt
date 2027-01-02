package liang.hotspot.link

const val LOST_MS=45_000L
private const val MAX_GAP=25_000L
private const val STABLE_MS=30_000L
const val OFF=11
const val ON=13
const val UNKNOWN=-1

// Accept only narrowly scoped markers from the Standalone UID and AirSIMBridge tag.
// Neither a server startup nor a "ready" notification is a peer exchange.
enum class Signal { TRAFFIC, STOP }
object AirMarker {
    const val FILTER = "^(vowlan_control_forwarded method=GET path=/(v1/health|api/(events|calls/events|calls/status|status|health))|vowlan_service_destroyed)$"
    // Match a narrow prefix in logcat, then enforce the ENTIRE event locally.
    // This tolerates record terminators and tag padding across logcat builds.
    val LOG_FILTER=FILTER.removeSuffix("$")
    private val valid=Regex(FILTER)
    private val header=Regex("""^([0-9]+[.][0-9]+)\s+[0-9]+\s+[0-9]+\s+I\s+AirSIMBridge\s*:\s*(.+)$""")
    fun parse(line:String, started:Long, wallNow:Long):Signal? {
        if(line.length>320) return null
        val s=line.trim()
        val fields=header.matchEntire(s) ?: return null
        val timestamp=fields.groupValues[1].toDoubleOrNull() ?: return null
        if(!timestamp.isFinite()) return null
        val ms=(timestamp*1000.0+0.5).toLong()
        if(ms<started || wallNow-ms !in -500L..3_000L) return null
        val msg=fields.groupValues[2]
        if(!valid.matches(msg)) return null
        return if(msg=="vowlan_service_destroyed") Signal.STOP else Signal.TRAFFIC
    }
}

data class Choice(val request:Boolean?, val message:String, val wake:Long?=null, val probe:Boolean=false)

// Confined to the foreground service's main thread. All times are elapsedRealtime.
class LinkPolicy(val trial:RouterTrial?=null) {
    var wifi:Boolean?=null; private set
    var flight=false; private set
    var ap=UNKNOWN; private set
    var clients=UNKNOWN; private set
    var watching=false; private set
    // Observed on either path. Only last can ever affect the router policy.
    var lastSeen:Long?=null; private set
    var last:Long?=null; private set
    private var sourceAt=0L
    var samples=0; private set
    private var first:Long?=null
    private var sampledAt=0L
    private var networkAt=0L
    private var stopAt:Long?=null
    private var safeAt=0L
    private var fallbackAt=0L
    private fun clearSeries(t:Long) {
        first=null
        samples=0
        safeAt=t
    }
    fun network(up:Boolean, flightMode:Boolean, t:Long, changed:Boolean=false):Boolean {
        if(wifi==up && flight==flightMode && !changed) return false
        trial?.routeChanged()
        networkAt=t
        wifi=up; flight=flightMode
        lastSeen=null; last=null; stopAt=null
        clearSeries(t)
        return true
    }
    fun source(ok:Boolean,t:Long) {
        if(!ok) trial?.feedLost() else trial?.resetObservation()
        if(!ok || !watching) {
            lastSeen=null
            last=null
            stopAt=null
            sourceAt=t
        }
        watching=ok
        clearSeries(t)
    }
    fun hotspot(state:Int,count:Int,t:Long) {
        val changed=ap!=state
        if(changed || clients!=count) { clearSeries(t); trial?.resetObservation() }
        // Most devices report 13 -> 10 -> 11, including a timeout with no clients.
        if((state==10 && ap==ON) || (state==OFF && (ap==ON || ap==10))) fallbackAt=t+5000
        if(state==ON) fallbackAt=0
        ap=state; clients=count
    }
    fun traffic(t:Long) {
        if(!watching || flight || wifi==null || t<networkAt || t<sourceAt ||
            t<(lastSeen ?: 0L) || t<(stopAt ?: 0L)) return
        if(wifi==false) { lastSeen=t;return }
        if(trial?.testing==true && (ap!=OFF || !trial.peer(t))) return
        lastSeen=t
        val previous=last
        last=t
        stopAt=null
        if(ap!=ON || clients!=0 || t<safeAt) return
        if(previous==null || t-previous>MAX_GAP || first==null) {
            first=t
            samples=1
            sampledAt=t
        } else if(t-sampledAt>=1000L) {
            samples++
            sampledAt=t
        }
    }
    fun stopped(t:Long) {
        if(!watching || t<networkAt || t<sourceAt || t<(lastSeen ?: 0L)) return
        trial?.feedLost()
        lastSeen=null; last=null; stopAt=t
        clearSeries(t)
    }
    fun startTrial(t:Long,confirmed:Boolean) {
        lastSeen=null
        last=null
        stopAt=null
        clearSeries(t)
        trial?.started(t,confirmed && ap==OFF)
    }
    fun choose(t:Long):Choice {
        val normal=ordinary(t)
        return trial?.decide(this,t,normal) ?: normal
    }
    private fun ordinary(t:Long):Choice {
        if(wifi==null || flight) return Choice(null,"飞行模式或网络未就绪")
        if(wifi==true && !watching) return Choice(null,"监测未就绪，保持当前热点状态")
        val due = if(wifi==false) networkAt+LOSS_MS else
            stopAt?.plus(5000L) ?: ((last ?: maxOf(networkAt,sourceAt))+LOST_MS)
        val openAt=maxOf(due,fallbackAt)
        if(t>=openAt) {
            val why=when {
                wifi==false -> "Wi-Fi 断开满 5 秒"
                stopAt!=null -> "VoWLAN 服务停止满 5 秒"
                else -> "45 秒未检测到 VoWLAN 活动"
            }
            return Choice(if(ap==ON) null else true, if(ap==ON) "$why，保留热点" else why)
        }
        if(wifi==false || stopAt!=null)
            return Choice(null, if(wifi==false) "Wi-Fi 已断开，等待 5 秒" else "VoWLAN 服务已停止，等待恢复",openAt)
        if(ap==ON) {
            if(clients>0) return Choice(null,"热点有设备连接，保持开启")
            if(clients<0) return Choice(null,"热点设备数未知，保持开启")
            val start=first
            val latest=last
            if(watching && samples>=3 && start!=null && latest!=null &&
                latest-start>=STABLE_MS && t-latest in 0..MAX_GAP)
                return Choice(false,"Wi-Fi 与 VoWLAN 已稳定，热点空闲",latest+MAX_GAP+1)
            return Choice(null,"保留热点，等待 VoWLAN 持续稳定")
        }
        return Choice(null, when {
            last==null -> "等待 VoWLAN 活动"
            else -> "检测到 VoWLAN 活动"
        },openAt)
    }
}

// An unchanged failure is retried twice. A new goal gets a new attempt budget.
class Attempts {
    private var goal:Boolean?=null
    private var failures=0
    var retryAt=0L; private set
    fun reset(){goal=null;failures=0;retryAt=0}
    fun sync(target:Boolean?){if(target!=goal){ reset();goal=target }}
    fun failed(t:Long) {
        retryAt=when(++failures) {
            1->t+(if(goal==true) LOSS_MS else 15000L)
            2->t+(if(goal==true) 15000L else 60000L)
            else->Long.MAX_VALUE
        }
    }
    fun inCall(t:Long){retryAt=t+15000L}
}
