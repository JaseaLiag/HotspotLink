package liang.hotspot.link

import android.app.AlarmManager
import android.content.Context
import android.os.*
import android.provider.Settings

val Context.airMode get()=prefs.getBoolean("airMode",false)
val Context.preferRouter get()=prefs.getBoolean("preferRouter",true)

class AirRun(private val ctx:Context, private val report:(String)->Unit, private val broken:()->Unit,
             private val fallback:()->Boolean) {
    companion object {
        var info:String="";private set
        var lastSignal:Long?=null;private set
    }
    private val boot=Settings.Global.getInt(ctx.contentResolver,Settings.Global.BOOT_COUNT,-1)
    private val sameBoot=boot>=0 && ctx.prefs.getInt("trialBoot",-2)==boot
    private val trial=if(ctx.preferRouter) RouterTrial(
        cooldownUntil=if(sameBoot) ctx.prefs.getLong("trialLimit",0L) else 0L,
        restore=sameBoot && ctx.prefs.getBoolean("trialPending",false)
    ) else null
    private val policy=LinkPolicy(trial)
    private val trialLock=ctx.power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HotspotLink:Return")
        .apply { setReferenceCounted(false) }
    private fun releaseTrialLock(){ if(trialLock.isHeld) trialLock.release() }
    private fun checkpoint() {
        val r=trial ?: return
        val pending=r.testing || r.restore
        if(ctx.prefs.getBoolean("trialPending",false)!=pending ||
            ctx.prefs.getLong("trialLimit",0L)!=r.cooldownUntil) {
            ctx.prefs.edit().putInt("trialBoot",boot).putBoolean("trialPending",pending)
                .putLong("trialLimit",r.cooldownUntil).apply()
        }
    }
    private val attempts=Attempts()
    private val h=Handler(Looper.getMainLooper())
    private val alarms=ctx.getSystemService(AlarmManager::class.java)!!
    private val lock=ctx.power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HotspotLink:Air")
        .apply { setReferenceCounted(false) }
    private var feed="等待控制服务"
    private var evidenceId=0L
    private fun verifyRoute() {
        val b=bridge ?: return
        if(Monitor.uid!=0 || policy.ap!=OFF || validated.isEmpty()) return
        val id=++evidenceId
        val paths=validated
        // Only once after two fresh events. No polling and no effect on the
        // restoration timer, even if the OS denies access or the socket closed.
        Thread {
            val value=runCatching {
                if(active() && bridge===b) b.controlValue(CHECK_WIFI_ROUTE) else -1
            }.getOrDefault(-1)
            h.post {
                if(active() && id==evidenceId && bridge===b && policy.ap==OFF &&
                    paths==validated && paths==ctx.wifiPaths().validated) {
                    ctx.logLine(when(value) {
                        1 -> "Root 核对 · 外部 Wi-Fi 上有 AirSIM 控制连接"
                        0 -> "Root 核对 · 未捕获控制连接，沿用活动判断"
                        else -> "Root 核对不可用，沿用活动判断"
                    })
                }
            }
        }.start()
    }
    @Volatile private var session=0
    private var listeningTo:AirTarget?=null
    private val requests=java.util.concurrent.Executors.newSingleThreadExecutor()
    // Refresh after an AirSIM install, replacement or disable event. Rebinding
    // invalidates callbacks from the previous UID and all prior stability samples.
    fun packagesChanged(force:Boolean=false) {
        val b=bridge ?: return
        if(!active()) return
        val target=ctx.selectedAirTarget()
        if(force || target!=listeningTo) {
            detach()
            attach(b)
        }
    }
    private var lastMessage=""
    private var network:Set<Long>?=null
    private var validated:Set<Long> = emptySet()
    private var busy=false
    @Volatile private var bridge:IBinder?=null
    @Volatile private var current=true
    @Volatile private var goal:Boolean?=null
    @Volatile private var revision=0L
    private var probeGoal=false
    private val timer=Runnable { checkNetwork() }
    private val alarm=AlarmManager.OnAlarmListener { checkNetwork() }
    private var scheduled=0L
    private fun now()=SystemClock.elapsedRealtime()
    private fun airplane()=Settings.Global.getInt(ctx.contentResolver,Settings.Global.AIRPLANE_MODE_ON,0)!=0
    private fun active()=current && ctx.enabled && ctx.airMode
    private fun note(s:String) {
        if(lastMessage!=s) { lastMessage=s; report(s) }
    }
    fun networkSignature()=network
    fun checkNetwork() {
        if(!active()) return
        val paths=ctx.wifiPaths()
        val ids=paths.ids
        val changed=network!=ids || (validated.isNotEmpty() && paths.usable && validated!=paths.validated)
        if(changed || validated!=paths.validated) evidenceId++
        network=ids
        validated=paths.validated
        if(policy.network(ids.isNotEmpty(),airplane(),now(),changed)) {
            revision++
            attempts.reset()
            if(!policy.flight && ids.isEmpty() && Monitor.authorized() && policy.ap!=ON)
                lock.acquire(8000)
        }
        if(trial?.validation(paths.usable && !policy.flight)==true) {
            revision++
            attempts.reset()
        }
        evaluate()
    }
    fun attach(b:IBinder) {
        if(!active()) return
        bridge=b
        val id=++session
        attempts.reset()
        val target=ctx.selectedAirTarget()
        listeningTo=target
        val title=target?.title.orEmpty()
        feed=if(target!=null) "连接 AirSIM · $title" else ctx.airChoice.missing()
        ctx.logLine(feed)
        val sink=object:Binder() {
            override fun onTransact(code:Int,data:Parcel,reply:Parcel?,flags:Int):Boolean {
                if(code !in FEED_AP..FEED_MISMATCH) return super.onTransact(code,data,reply,flags)
                data.enforceInterface(EVENT_DESCRIPTOR)
                val state=data.readInt()
                val count=data.readInt()
                val t=data.readLong()
                h.post {
                    if(!active() || session!=id) return@post
                    when(code) {
                        FEED_AP -> {
                            if(state!=OFF) evidenceId++
                            policy.hotspot(state,count,t)
                            revision++
                        }
                        FEED_PACKET -> {
                            if(now()-t !in 0..3000) return@post
                            val testing=trial?.testing==true
                            policy.traffic(t)
                            if(testing && policy.last==t && trial?.testing==false && !trial.restore)
                                verifyRoute()
                        }
                        FEED_STOP -> {
                            evidenceId++
                            policy.stopped(t)
                            if(!policy.flight && policy.ap!=ON) lock.acquire(8000)
                        }
                        else -> {
                            evidenceId++
                            if((code==FEED_ERROR || code==FEED_MISMATCH) && fallback()) return@post
                            policy.source(code==FEED_START,t)
                            feed=when(code) {
                                FEED_START->"$FEED_ON · $title"
                                FEED_ABSENT->ctx.airChoice.missing()
                                FEED_MISMATCH->"AirSIM 身份核对失败，请暂停后重新启用"
                                else->FEED_UNAVAILABLE
                            }
                            if(code!=FEED_START) ctx.logLine(feed)
                        }
                    }
                    evaluate()
                }
                return true
            }
        }
        requests.execute {
            runCatching {
                if(active() && session==id && bridge===b) b.watchLink(sink,target)
            }.onFailure {
                h.post { if(active() && session==id) {
                    if(fallback()) return@post
                    feed=FEED_UNAVAILABLE
                    policy.source(false,now())
                    ctx.logLine(feed)
                    evaluate()
                } }
            }
        }
        checkNetwork()
    }
    fun detach() {
        ++session
        evidenceId++
        revision++
        bridge=null
        listeningTo=null
        lastSignal=null
        policy.hotspot(UNKNOWN,UNKNOWN,now())
        policy.source(false,now())
        feed="等待控制服务"
        info=feed
        releaseTrialLock()
        cancel()
        release()
    }
    private fun release(){ if(lock.isHeld) lock.release() }
    fun close() {
        current=false
        requests.shutdownNow()
        detach()
        info=""
        lastSignal=null
        h.removeCallbacksAndMessages(null)
    }
    private fun cancel() {
        h.removeCallbacks(timer)
        if(scheduled!=0L) {
            runCatching { alarms.cancel(alarm) }
            scheduled=0L
        }
    }
    // One replaceable deadline, never a periodic wake-up. Handler is a fallback.
    private fun schedule(at:Long?) {
        if(at==null || at==Long.MAX_VALUE) { cancel();return }
        if(scheduled==at && at>now()) return
        cancel()
        scheduled=at
        val delay=(at-now()).coerceAtLeast(1)
        h.postDelayed(timer,delay)
        if(delay>5000 || !lock.isHeld) runCatching {
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, "HotspotLink:VoWLAN",alarm,h)
        }
    }
    private fun evaluate() {
        if(!active()) return
        val at=now()
        val decision=policy.choose(at)
        val desired=decision.request
        if(goal!=desired || probeGoal!=decision.probe) {
            goal=desired
            probeGoal=decision.probe
            revision++
        }
        lastSignal=policy.lastSeen
        val apText=when(policy.ap) {
            ON->if(policy.clients<0) "热点开启 · 设备数未知" else "热点开启 · ${policy.clients} 台设备"
            OFF->"热点已关"
            else->"热点状态待确认"
        }
        val sampling=if(policy.ap==ON && policy.clients==0 && policy.samples>0)
            " · 已采样 ${policy.samples} 次" else ""
        info="$feed\n$apText$sampling\n${decision.message}"
        if(busy) return
        if(trial?.testing==true) {
            if(!trialLock.isHeld) trialLock.acquire(40000L)
        } else releaseTrialLock()
        checkpoint()
        val b=bridge
        if(b==null) { cancel();return }
        attempts.sync(desired)
        if(desired==null) {
            note(decision.message)
            schedule(decision.wake)
            if(decision.wake==null || decision.wake-at>5000L) release()
            return
        }
        if(attempts.retryAt>at) {
            schedule(minOf(attempts.retryAt,decision.wake ?: Long.MAX_VALUE))
            return
        }
        if(!Monitor.authorized() || !b.isBinderAlive) { broken(); return }
        val paths=ctx.wifiPaths()
        if(paths.ids!=network || paths.validated!=validated || airplane()!=policy.flight) {
            checkNetwork()
            return
        }
        cancel()
        val token=revision
        val probe=decision.probe
        val action=if(desired) "开启热点" else if(probe) "暂关热点" else "关闭热点"
        busy=true
        lock.acquire(12000L)
        note("${decision.message}，正在$action")
        Thread {
            val result=runCatching {
                // Before a planned interruption, record a restart-safe obligation to restore.
                val saved=!probe || ctx.prefs.edit().putInt("trialBoot",boot)
                    .putBoolean("trialPending",true).putLong("trialLimit",now()+RETRY_MS).commit()
                if(!saved) "无法保存恢复状态"
                else if(!active() || !Monitor.authorized() || ctx.wifiPaths()!=paths || airplane() ||
                    bridge!==b || revision!=token || goal!=desired) "已取消"
                else b.switchHotspot(desired,true,probe)
            }.getOrElse { "失败 ${it.javaClass.simpleName}" }
            h.post {
                busy=false
                release()
                if(!active()) return@post
                val success=result=="已确认" || result=="已符合规则"
                if(probe && (success || policy.ap==OFF || policy.ap==10 ||
                    result.startsWith("已请求") || result.startsWith("未确认") ||
                    result.startsWith("失败") || bridge!==b || !b.isBinderAlive)) {
                    if(success && policy.ap!=OFF) policy.hotspot(OFF,UNKNOWN,now())
                    policy.startTrial(now(),policy.ap==OFF && bridge===b && b.isBinderAlive)
                    checkpoint()
                }
                if(bridge!==b) { evaluate();return@post }
                note("$action · $result")
                if(!b.isBinderAlive) { broken(); return@post }
                if(controlFailure(result) && fallback()) return@post
                if(success) {
                    val target=if(desired) ON else OFF
                    if(policy.ap!=target && (token==revision || policy.ap !in listOf(OFF,ON)))
                        policy.hotspot(target,UNKNOWN,now())
                    attempts.reset()
                } else if(result==DEVICE_BUSY || result==OCCUPIED) {
                    attempts.inCall(now())
                } else if(result!="已取消") {
                    attempts.failed(now())
                    if(attempts.retryAt==Long.MAX_VALUE) note("切换多次失败，请检查权限并重新启用")
                }
                checkNetwork()
            }
        }.start()
    }
}
