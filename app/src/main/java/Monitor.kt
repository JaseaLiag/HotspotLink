package liang.hotspot.link

import android.app.*
import android.content.*
import android.net.*
import android.net.wifi.WifiManager
import android.os.*
import android.provider.Settings
import rikka.shizuku.Shizuku
import com.topjohnwu.superuser.ipc.RootService

val Context.prefs get() = getSharedPreferences("link",0)
val Context.enabled get() = prefs.getBoolean("active",false)
val Context.power get() = getSystemService(PowerManager::class.java)!!
fun granted() = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission()==0 }.getOrDefault(false)

// Track infrastructure Wi-Fi even when a VPN or cellular connection is default.
// Snapshots supplement callbacks on service start, wake and before dispatch.
// AOSP NetworkCapabilities.PARTIAL_CONNECTIVITY is not in the SDK 34 public stubs.
private const val PARTIAL_CONNECTIVITY = 24
data class WifiPaths(val ids:Set<Long>,val validated:Set<Long>) {
    val usable get() = validated.isNotEmpty()
}
@Suppress("DEPRECATION")
fun Context.wifiPaths():WifiPaths {
    val cm=getSystemService(ConnectivityManager::class.java)!!
    val all=mutableSetOf<Long>()
    val valid=mutableSetOf<Long>()
    for(net in cm.allNetworks) {
        val c=cm.getNetworkCapabilities(net) ?: continue
        if(!c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
            !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
        all.add(net.networkHandle)
        if(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
            !c.hasCapability(PARTIAL_CONNECTIVITY))
            valid.add(net.networkHandle)
    }
    return WifiPaths(all,valid)
}
fun Context.wifiIds()=wifiPaths().ids
fun Context.wifi():Boolean = wifiIds().isNotEmpty()
fun Context.logLine(s:String) {
    val time = java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.CHINA).format(java.util.Date())
    val mode = when {
        power.isDeviceIdleMode -> "深度待机"
        !power.isInteractive -> "熄屏"
        else -> "亮屏"
    }
    prefs.edit().putString("log",("$time  $mode  $s\n"+prefs.getString("log","")).lines()
        .take(36).joinToString("\n")).apply()
}
class Boot:BroadcastReceiver() {
    override fun onReceive(c:Context,i:Intent) {
        if(c.enabled) runCatching { c.startForegroundService(Intent(c,Monitor::class.java)) }
            .onFailure { c.logLine("请打开应用恢复监测") }
    }
}
class Monitor:Service() {
    companion object {
        var running = false
            private set
        @Volatile var actual:Backend?=null
            private set
        @Volatile var uid=-1
            private set
        var connectionText="未连接"
            private set
        val controlReady get()=actual!=null
        fun authorized()=when(actual) {
            Backend.ROOT -> uid==0
            Backend.SHIZUKU -> granted()
            null -> false
        }
    }
    private val h = Handler(Looper.getMainLooper())
    private var air:AirRun?=null
    private val plan = SwitchPlan()
    private val retry = Reconnect()
    private val selection by lazy { BackendPlan(runMode) }
    private var connecting:Backend?=null
    private var rootBindStarted=false
    @Volatile private var bridge:IBinder? = null
    private var connection:ServiceConnection? = null
    private var busy = false
    @Volatile private var closed = false
    private val args by lazy { Shizuku.UserServiceArgs(ComponentName(this,Bridge::class.java))
        .processNameSuffix("control").daemon(false).version(7) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private val lock by lazy { power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HotspotLink:switch")
        .apply { setReferenceCounted(false) } }
    // Acquire before posting work, including when the framework still reports
    // the old Wi-Fi path for a short time. Never keep the CPU awake all night.
    private val hintLock by lazy { power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HotspotLink:edge")
        .apply { setReferenceCounted(false) } }
    private var lastWifi:Boolean?=null
    private val settle=Runnable { if(!closed && enabled) reconcile("断网复查") }
    private fun hint(reason:String, loss:Boolean=false) {
        if(closed || !enabled) return
        if(loss && !hintLock.isHeld) hintLock.acquire(2500L)
        h.post {
            if(!closed && enabled) {
                reconcile(reason)
                if(loss && lastWifi==true) {
                    h.removeCallbacks(settle)
                    h.postDelayed(settle,850L)
                }
            }
        }
    }
    private val cb = object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n:Network) { hint("网络接入") }
        override fun onCapabilitiesChanged(n:Network,c:NetworkCapabilities) {
            if(air!=null || lastWifi!=true) hint("网络状态")
        }
        override fun onLost(n:Network) { hint("断网回调",true) }
    }
    // Some devices report the cellular handover before the Wi-Fi callback.
    // A default path (including VPN) never authorizes a switch by itself.
    private var observingDefault=false
    private val defaultCb=object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n:Network) {
            if(lastWifi==true) hint("默认网络变化",true)
        }
        override fun onLost(n:Network) {
            if(lastWifi==true) hint("默认网络断开",true)
        }
    }
    private val events = object:BroadcastReceiver(){
        @Suppress("DEPRECATION")
        override fun onReceive(c:Context,i:Intent) {
            if(closed || !enabled) return
            when(i.action) {
                WifiManager.NETWORK_STATE_CHANGED_ACTION,WifiManager.WIFI_STATE_CHANGED_ACTION ->
                    hint("Wi-Fi 广播",lastWifi==true)
                Intent.ACTION_SCREEN_ON -> reconcile("亮屏复查")
                Intent.ACTION_SCREEN_OFF -> reconcile("熄屏复查")
                AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> reconcile("授权变化")
                else -> reconcile("系统状态")
            }
        }
    }
    private fun reconcile(source:String) {
        if(closed || !enabled) return
        val paths=wifiPaths()
        val up=paths.ids.isNotEmpty()
        if(lastWifi!=up) {
            lastWifi=up
            if(!up && !airplane()) {
                // Cover the 5 s interval even if control must be reconnected.
                hintLock.acquire(8500L)
                logLine("$source · 发现 Wi-Fi 断开，等待 5 秒")
            } else if(up && hintLock.isHeld) hintLock.release()
        }
        if(needsAudit(auditEnabled,power.isInteractive,up,airplane())) {
            if(!audit.pending) audit.schedule(now()+AUDIT_MS)
        } else audit.cancel()
        if(bridge?.isBinderAlive==false) lostControl()
        observe(up,paths)
        if(air==null && plan.pending) evaluate()
    }
    private val airPackages=object:BroadcastReceiver() {
        override fun onReceive(c:Context,i:Intent) {
            if(closed || !enabled || !AirVariant.known(i.data?.schemeSpecificPart)) return
            if(i.action==Intent.ACTION_PACKAGE_REMOVED && i.getBooleanExtra(Intent.EXTRA_REPLACING,false)) return
            air?.packagesChanged(i.action==Intent.ACTION_PACKAGE_ADDED &&
                i.data?.schemeSpecificPart==selectedAirTarget()?.variant?.id)
        }
    }
    private val ready = Shizuku.OnBinderReceivedListener { h.post {
        if(!closed && enabled && connection==null && selection.choose(true)==Backend.SHIZUKU) {
            retry.reset()
            connect()
        }
    } }
    private val dead = Shizuku.OnBinderDeadListener { h.post {
        if(!closed && connecting==Backend.SHIZUKU && !Shizuku.pingBinder()) lostControl()
    } }
    private val startRetry=StartRetry()
    private val timer:WakeTimer by lazy { WakeTimer(this,WakeTimer.SWITCH,::evaluate) }
    private val audit:WakeTimer by lazy { WakeTimer(this,WakeTimer.AUDIT) { reconcile("锁屏补检") } }
    private val controlTimer:WakeTimer by lazy {
        WakeTimer(this,WakeTimer.CONNECT) {
            if(!closed && enabled && bridge==null) {
                if(connection==null) connect() else lostControl()
            }
        }
    }
    private fun airplane() = Settings.Global.getInt(contentResolver,Settings.Global.AIRPLANE_MODE_ON,0)!=0
    private fun now() = SystemClock.elapsedRealtime()

    private fun show(s:String) {
        if(closed) return
        logLine(s)
        val open = PendingIntent.getActivity(this,0,Intent(this,Home::class.java),PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this,"link")
            .setSmallIcon(R.drawable.status).setContentTitle("热点联动 · 后台监测")
            .setContentText(s).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE).build()
        if(!running) {
            startForeground(7,notification)
            running=true
        } else getSystemService(NotificationManager::class.java)!!.notify(7,notification)
    }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel("link","自动切换",NotificationManager.IMPORTANCE_LOW))
        if(airMode) {
            air=AirRun(this,::show,::lostControl,::fallback)
            registerReceiver(airPackages, IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            },RECEIVER_NOT_EXPORTED)
        }
        show("正在检测 Wi-Fi")
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),cb,h)
        observingDefault=runCatching { cm.registerDefaultNetworkCallback(defaultCb,h) }.isSuccess
        registerReceiver(events,IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED).apply {
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED)
        },RECEIVER_NOT_EXPORTED)
        Shizuku.addBinderReceivedListener(ready)
        Shizuku.addBinderDeadListener(dead)
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int {
        if(!enabled) { stopSelf(); return START_NOT_STICKY }
        retry.reset()
        if(lastWifi==null) logLine("锁屏计时 · "+(if(preciseWake) "精确" else "普通")+
            (if(power.isIgnoringBatteryOptimizations(packageName)) " · 电池已豁免" else " · 电池未豁免"))
        reconcile("启动检查")
        if(bridge!=null && (!authorized() || bridge?.isBinderAlive!=true)) lostControl()
        else if(connection==null) connect()
        else air?.packagesChanged()
        return START_STICKY
    }
    private fun available():Backend? {
        // Do not call into a separate permission service to select direct root.
        return selection.choose(false) ?: if(selection.mode!=RunMode.ROOT) selection.choose(granted()) else null
    }
    private fun status(text:String) {
        connectionText=text
        show(text)
    }
    private fun connect() {
        if(closed || !enabled || connection!=null) return
        controlTimer.cancel()
        val kind=available() ?: return status(selection.waiting())
        val current=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,b:IBinder) {
                val callback=this
                // UID is reported by the remote process. Do not block the UI on Binder.
                Thread {
                    val remote=runCatching { b.controlValue(GET_CONTROL_UID) }.getOrDefault(-1)
                    h.post {
                        if(closed || connection!==callback || !enabled) {
                            if(kind==Backend.ROOT) runCatching { RootService.unbind(callback) }
                            return@post
                        }
                        if(!b.isBinderAlive || !selection.accepts(kind,remote) ||
                            (kind==Backend.SHIZUKU && !granted())) { lostControl(); return@post }
                        if(bridge===b) return@post
                        controlTimer.cancel()
                        bridge=b
                        uid=remote
                        actual=kind
                        retry.reset()
                        connectionText=when {
                            kind==Backend.ROOT -> "Root 直连"
                            remote==0 -> "Shizuku · Root"
                            else -> "Shizuku · ADB"
                        }
                        show("热点控制已连接 · $connectionText")
                        air?.let { it.attach(b); return@post }
                        plan.refresh()
                        evaluate()
                    }
                }.start()
            }
            override fun onServiceDisconnected(name:ComponentName) {
                val callback=this
                h.post { if(!closed && connection===callback) lostControl() }
            }
            override fun onNullBinding(name:ComponentName)=onServiceDisconnected(name)
            override fun onBindingDied(name:ComponentName)=onServiceDisconnected(name)
        }
        connecting=kind
        connection=current
        if(kind==Backend.ROOT) {
            status("正在申请 Root")
            controlTimer.schedule(now()+25000L)
            RootShell.acquire { ok ->
                h.post {
                    if(closed || connection!==current || !enabled) return@post
                    if(!ok) { lostControl();return@post }
                    rootBindStarted=true
                    runCatching { RootService.bind(Intent(this,RootControl::class.java),current) }
                        .onFailure { lostControl() }
                }
            }
        } else {
            status(if(selection.mode==RunMode.AUTO) "Root 不可用，正在连接 Shizuku" else "正在连接 Shizuku")
            controlTimer.schedule(now()+10000L)
            runCatching { Shizuku.bindUserService(args,current) }.onFailure { lostControl() }
        }
    }
    private fun detach() {
        air?.detach()
        controlTimer.cancel()
        val old=connection
        val kind=connecting
        connection=null
        bridge=null
        actual=null
        uid=-1
        connecting=null
        connectionText="未连接"
        if(old!=null && kind==Backend.ROOT && rootBindStarted) {
            runCatching { RootService.unbind(old) }
        } else if(old!=null && kind==Backend.SHIZUKU && Shizuku.pingBinder()) {
            runCatching { Shizuku.unbindUserService(args,old,false) }
            runCatching { Shizuku.unbindUserService(args,old,true) }
        }
        if(kind==Backend.ROOT) RootShell.release()
        rootBindStarted=false
    }
    private fun fallback():Boolean {
        if(closed || !enabled || actual!=Backend.ROOT || selection.mode!=RunMode.AUTO || !granted()) return false
        show("Root 控制操作失败，尝试已授权的 Shizuku")
        lostControl()
        return true
    }
    private fun lostControl() {
        val kind=connecting ?: return
        val wasBound=bridge!=null
        detach()
        if(closed || !enabled) return
        if(air==null) plan.refresh()
        if(!busy) release()
        if(kind==Backend.ROOT) {
            // On a dropped live root binder, allow a single reconnect when
            // there's no authorized backup. Never loop on a denied su request.
            if(wasBound && (selection.mode==RunMode.ROOT || !granted())) {
                status("Root 连接断开，正在重连")
                controlTimer.schedule(now()+1500L)
                return
            }
            selection.rejectRoot()
            connect()
            return
        }
        if(!granted()) return status(selection.waiting())
        val wait=retry.next()
        if(wait==null) status("控制服务未响应，请检查 Shizuku")
        else {
            status("Shizuku 断开，正在重连")
            controlTimer.schedule(now()+wait)
        }
    }
    private fun release() { if(lock.isHeld) lock.release() }
    private fun observe(connected:Boolean,paths:WifiPaths?=null) {
        if(closed || !enabled) return
        air?.let {
            val before=it.networkSignature()
            it.checkNetwork(paths ?: wifiPaths())
            if(connection==null && before!=it.networkSignature() && available()!=null && !controlTimer.pending) {
                retry.reset()
                connect()
            }
            return
        }
        if(!plan.observe(connected,airplane(),now())) return
        startRetry.reset()
        timer.cancel()
        if(plan.blocked) {
            if(!busy) release()
            show("飞行模式，暂不开热点")
            return
        }
        if(authorized() || available()!=null) {
            lock.acquire(8000L)
            if(connection==null && !controlTimer.pending) {
                retry.reset()
                connect()
            }
        }
        show(if(connected) "Wi-Fi 已连接" else "Wi-Fi 断开，等待 5 秒")
        timer.schedule(now())
    }
    private fun evaluate() {
        if(closed || !enabled || air!=null || airMode || !plan.pending) return
        val connected=wifi()
        if(plan.connected!=connected || plan.airplane!=airplane()) { observe(connected); return }
        val at=now()
        val wait=plan.delay(at) ?: return
        val due=maxOf(at+wait,startRetry.at ?: 0L)
        if(due>at) { timer.schedule(due); return }
        timer.cancel()
        if(busy) return
        val b=bridge
        if(b==null || !authorized() || !b.isBinderAlive) {
            release()
            if(b!=null) lostControl()
            else show(connectionText)
            return
        }
        val token=plan.claim(now(),true,busy) ?: return
        busy=true
        // Covers both directions, including the status check in the remote service.
        lock.acquire(12000L)
        val action=if(connected) "关闭热点" else "开启热点"
        show(if(connected) "正在$action" else "正在$action · 已断开 ${plan.elapsed(now())} ms")
        Thread {
            val status=runCatching {
                if(closed || !enabled || airMode || plan.generation!=token || wifi()!=connected ||
                    (!connected && airplane()) || bridge!==b || !authorized()) "已取消"
                else b.switchHotspot(!connected)
            }.getOrElse { "失败 ${it.javaClass.simpleName}" }
            h.post {
                busy=false
                if(closed || !enabled) { release(); return@post }
                if(bridge===b) show("$action · $status")
                if(bridge===b && !b.isBinderAlive) lostControl()
                else if(bridge===b && controlFailure(status)) fallback()
                if(bridge===b && !connected) {
                    val next=startRetry.finish(plan,token,status,now())
                    if(next!=null) {
                        show("热点未确认，${(next-now()+999)/1000} 秒后重试")
                        if(next-now()<=5000L) lock.acquire(8000L)
                    } else if(plan.generation==token && !confirmed(status) && status!="已取消")
                        show("开启热点未成功，请检查授权与系统热点设置")
                }
                observe(wifi())
                if(plan.pending) evaluate() else release()
            }
        }.start()
    }
    override fun onBind(i:Intent):IBinder? = null
    override fun onDestroy() {
        closed=true
        running=false
        if(air!=null) unregisterReceiver(airPackages)
        audit.cancel()
        timer.cancel()
        controlTimer.cancel()
        if(hintLock.isHeld) hintLock.release()
        air?.close()
        air=null
        h.removeCallbacksAndMessages(null)
        if(observingDefault) runCatching { cm.unregisterNetworkCallback(defaultCb) }
        cm.unregisterNetworkCallback(cb)
        unregisterReceiver(events)
        Shizuku.removeBinderReceivedListener(ready)
        Shizuku.removeBinderDeadListener(dead)
        detach()
        release()
        super.onDestroy()
    }
}
