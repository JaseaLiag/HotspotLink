package liang.hotspot.link

import android.app.*
import android.content.*
import android.net.*
import android.os.*
import android.provider.Settings
import rikka.shizuku.Shizuku

val Context.prefs get() = getSharedPreferences("link",0)
val Context.enabled get() = prefs.getBoolean("active",false)
val Context.power get() = getSystemService(PowerManager::class.java)!!
fun granted() = runCatching { Shizuku.pingBinder() && Shizuku.checkSelfPermission()==0 }.getOrDefault(false)

// Track infrastructure Wi-Fi even when a VPN or cellular connection is default.
// Snapshots supplement callbacks on service start, wake and before dispatch.
@Suppress("DEPRECATION")
fun Context.wifi():Boolean {
    val cm = getSystemService(ConnectivityManager::class.java)!!
    return cm.allNetworks.any { n -> cm.getNetworkCapabilities(n)?.let {
        it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) &&
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } == true }
}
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
        var controlReady = false
            private set
    }
    private val h = Handler(Looper.getMainLooper())
    private val plan = SwitchPlan()
    private val retry = Reconnect()
    private var bridge:IBinder? = null
    private var connection:ServiceConnection? = null
    private var busy = false
    @Volatile private var closed = false
    private val args by lazy { Shizuku.UserServiceArgs(ComponentName(this,Bridge::class.java))
        .processNameSuffix("control").daemon(false).version(2) }
    private val cm by lazy { getSystemService(ConnectivityManager::class.java)!! }
    private val lock by lazy { power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"HotspotLink:switch")
        .apply { setReferenceCounted(false) } }
    private val cb = object:ConnectivityManager.NetworkCallback() {
        override fun onAvailable(n:Network) { observe(true) }
        override fun onLost(n:Network) { h.post { if(!closed) observe(wifi()) } }
    }
    private val events = object:BroadcastReceiver(){
        override fun onReceive(c:Context,i:Intent) {
            if(closed || !enabled) return
            observe(wifi())
            if(plan.pending) evaluate()
        }
    }
    private val ready = Shizuku.OnBinderReceivedListener { h.post {
        if(!closed && enabled) {
            retry.reset()
            if(bridge?.isBinderAlive!=true) connect()
        }
    } }
    private val dead = Shizuku.OnBinderDeadListener { h.post {
        if(!closed && !Shizuku.pingBinder()) lostControl()
    } }
    private val timer = Runnable { evaluate() }
    private val reconnect = Runnable { connect() }
    private val timeout = Runnable {
        if(!closed && bridge==null && connection!=null) lostControl()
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
        show("正在检测 Wi-Fi")
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),cb,h)
        registerReceiver(events,IntentFilter(Intent.ACTION_AIRPLANE_MODE_CHANGED).apply {
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        },RECEIVER_NOT_EXPORTED)
        Shizuku.addBinderReceivedListener(ready)
        Shizuku.addBinderDeadListener(dead)
    }
    override fun onStartCommand(i:Intent?,flags:Int,id:Int):Int {
        if(!enabled) { stopSelf(); return START_NOT_STICKY }
        retry.reset()
        observe(wifi())
        if(granted()) connect() else show("请启动 Shizuku 并授权")
        return START_STICKY
    }
    private fun connect() {
        if(closed || !enabled || connection!=null || !granted()) return
        h.removeCallbacks(reconnect)
        val current = object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,b:IBinder) {
                val callback=this
                h.post {
                    if(closed || connection!==callback || !enabled) return@post
                    if(!b.isBinderAlive || !granted()) { lostControl(); return@post }
                    if(bridge===b) return@post
                    h.removeCallbacks(timeout)
                    bridge=b
                    controlReady=true
                    retry.reset()
                    show("热点控制已连接")
                    plan.refresh()
                    evaluate()
                }
            }
            override fun onServiceDisconnected(name:ComponentName) {
                val callback=this
                h.post { if(!closed && connection===callback) lostControl() }
            }
        }
        connection=current
        h.postDelayed(timeout,10000L)
        runCatching { Shizuku.bindUserService(args,current) }.onFailure { lostControl() }
    }
    private fun detach() {
        h.removeCallbacks(timeout)
        h.removeCallbacks(reconnect)
        val old=connection
        connection=null
        bridge=null
        controlReady=false
        if(old!=null && Shizuku.pingBinder()) {
            runCatching { Shizuku.unbindUserService(args,old,false) }
            runCatching { Shizuku.unbindUserService(args,old,true) }
        }
    }
    private fun lostControl() {
        detach()
        if(closed || !enabled) return
        plan.refresh()
        if(!busy) release()
        if(!granted()) {
            show("等待 Shizuku 重新启动并授权")
            return
        }
        val wait=retry.next()
        if(wait==null) show("控制服务未响应，请检查 Shizuku")
        else {
            show("控制服务断开，正在重连")
            h.postDelayed(reconnect,wait)
        }
    }
    private fun release() { if(lock.isHeld) lock.release() }
    private fun observe(connected:Boolean) {
        if(closed || !enabled || !plan.observe(connected,airplane(),now())) return
        h.removeCallbacks(timer)
        if(plan.blocked) {
            if(!busy) release()
            show("飞行模式，暂不开热点")
            return
        }
        if(granted()) {
            lock.acquire(8000L)
            if(connection==null) {
                retry.reset()
                connect()
            }
        }
        show(if(connected) "Wi-Fi 已连接" else "Wi-Fi 断开，等待 5 秒")
        h.post(timer)
    }
    private fun evaluate() {
        if(closed || !enabled || !plan.pending) return
        val connected=wifi()
        if(plan.connected!=connected || plan.airplane!=airplane()) { observe(connected); return }
        val wait=plan.delay(now()) ?: return
        h.removeCallbacks(timer)
        if(wait>0) { h.postDelayed(timer,wait); return }
        if(busy) return
        val b=bridge
        if(b==null || !granted() || !b.isBinderAlive) {
            release()
            if(b!=null) lostControl()
            else show(if(!granted()) "等待 Shizuku 启动并授权" else "等待热点控制服务")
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
                if(closed || !enabled || plan.generation!=token || wifi()!=connected ||
                    (!connected && airplane()) || !granted()) "已取消"
                else b.switchHotspot(!connected)
            }.getOrElse { "失败 ${it.javaClass.simpleName}" }
            h.post {
                busy=false
                if(closed || !enabled) { release(); return@post }
                show("$action · $status")
                if(bridge===b && !b.isBinderAlive) lostControl()
                observe(wifi())
                if(plan.pending) evaluate() else release()
            }
        }.start()
    }
    override fun onBind(i:Intent):IBinder? = null
    override fun onDestroy() {
        closed=true
        running=false
        h.removeCallbacksAndMessages(null)
        cm.unregisterNetworkCallback(cb)
        unregisterReceiver(events)
        Shizuku.removeBinderReceivedListener(ready)
        Shizuku.removeBinderDeadListener(dead)
        detach()
        release()
        super.onDestroy()
    }
}
