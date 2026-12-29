package liang.hotspot.link

import android.app.Activity
import android.content.*
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.*
import rikka.shizuku.Shizuku

class Home:Activity(),SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var state:TextView
    private lateinit var status:TextView
    private lateinit var battery:TextView
    private lateinit var logs:TextView
    private lateinit var toggle:Button
    private lateinit var grant:Button
    private lateinit var optimize:Button
    private val teal=0xff00675b.toInt()
    private val ink=0xff15362f.toInt()
    private val muted=0xff4a635e.toInt()
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private val exempt get()=power.isIgnoringBatteryOptimizations(packageName)
    private val appUri get()=Uri.parse("package:$packageName")
    private fun refresh(){
        val allowed=granted()
        state.text = (if(wifi()) "Wi-Fi 已连接" else "Wi-Fi 未连接") + "    /    " + when {
            allowed -> "Shizuku 已授权"
            Shizuku.pingBinder() -> "等待授权"
            else -> "Shizuku 离线"
        }
        status.text = when {
            !enabled -> "自动切换已暂停"
            !allowed -> "等待 Shizuku"
            !Monitor.running -> "正在启动监测"
            !Monitor.controlReady -> "等待热点控制服务"
            else -> "正在后台监测"
        }
        grant.text = when {
            !Shizuku.pingBinder() -> "打开 Shizuku"
            allowed -> "管理 Shizuku 授权"
            else -> "申请 Shizuku 授权"
        }
        toggle.text=if(enabled) "暂停自动切换" else "启用自动切换"
        battery.text=if(exempt) "已允许忽略电池优化。请同时在系统中允许热点联动和 Shizuku 后台运行。"
            else "电池优化可能推迟熄屏切换。可单独为热点联动申请豁免，这可能增加耗电。"
        optimize.text=if(exempt) "查看应用设置" else "允许锁屏运行"
        logs.text=prefs.getString("log","暂无记录")
    }
    private fun launchSettings(vararg intents:Intent) {
        for (i in intents) if(runCatching { startActivity(i) }.isSuccess) return
        logLine("请在系统设置中搜索电池优化")
    }
    private val result = Shizuku.OnRequestPermissionResultListener { _,code ->
        if(code==0 && enabled) startForegroundService(Intent(this,Monitor::class.java))
        if(code!=0) logLine("授权未通过，请在 Shizuku 中允许热点联动")
        refresh()
    }
    private val ready=Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }
    private val dead=Shizuku.OnBinderDeadListener { runOnUiThread { refresh() } }
    override fun onCreate(b:Bundle?) {
        super.onCreate(b)
        val box=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(18),dp(16),dp(18),dp(30))
        }
        val scroll=ScrollView(this).apply { setBackgroundColor(0xfff2f6f5.toInt());addView(box) }
        setContentView(scroll)
        fun surface(fill:Int)=GradientDrawable().apply {
            cornerRadius=dp(18).toFloat()
            setColor(fill)
        }
        fun card(fill:Int=-1)=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            background=surface(fill)
            setPadding(dp(17),dp(14),dp(17),dp(16))
            box.addView(this,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        }
        fun LinearLayout.label(s:String,size:Int,color:Int=ink,bold:Boolean=false)=TextView(this@Home).apply {
            text=s; textSize=size.toFloat(); setTextColor(color)
            if(bold) setTypeface(typeface,Typeface.BOLD)
            setPadding(0,dp(4),0,dp(4));setLineSpacing(dp(3).toFloat(),1f)
            this@label.addView(this)
        }
        fun LinearLayout.button(primary:Boolean, action:()->Unit)=Button(this@Home).apply {
            isAllCaps=false
            setTextColor(if(primary) -1 else teal)
            background=surface(if(primary) teal else 0xffe3f3ed.toInt())
            setOnClickListener { action() }
            this@button.addView(this, LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) })
        }
        box.label("热点联动   /   1.1",15,teal,true)
        val overview=card()
        status=overview.label("",24,ink,true)
        state=overview.label("",14,teal)
        overview.label("连接 Wi-Fi 时关闭热点。断开满 5 秒后开启，期间重连会取消计时。",15,muted)
        toggle=overview.button(true) {
            val start=!enabled
            val i=Intent(this,Monitor::class.java)
            if(start && !granted()) {
                Toast.makeText(this,"请先授权 Shizuku",Toast.LENGTH_SHORT).show()
                return@button
            }
            prefs.edit().putBoolean("active",start).apply()
            if(start) {
                startForegroundService(i)
                if(checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)
                    requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"),1)
            } else { stopService(i);logLine("已暂停，保留当前热点状态") }
        }
        grant=overview.button(false) {
            if(!Shizuku.pingBinder() || granted() || Shizuku.shouldShowRequestPermissionRationale()) {
                val launch=packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                if(launch!=null) startActivity(launch) else logLine("请先安装并启动 Shizuku")
            } else runCatching { Shizuku.requestPermission(7) }.onFailure { logLine("授权失败，请检查 Shizuku") }
        }
        val standby=card()
        standby.label("锁屏待机",18,ink,true)
        battery=standby.label("",14,muted)
        optimize=standby.button(false) {
            val details=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,appUri)
            if(exempt) launchSettings(details)
            else launchSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,appUri),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),details)
        }
        standby.label("重启后请检查 Shizuku。首次启用前请设置热点密码，热点可能消耗移动流量。",13,muted)
        val history=card()
        history.label("最近记录",18,ink,true)
        logs=history.label("",13,muted)
        logs.setTextIsSelectable(true)
        Shizuku.addRequestPermissionResultListener(result)
        Shizuku.addBinderReceivedListener(ready)
        Shizuku.addBinderDeadListener(dead)
        prefs.registerOnSharedPreferenceChangeListener(this)
        refresh()
    }
    override fun onSharedPreferenceChanged(p:SharedPreferences?,k:String?)=refresh()
    override fun onResume(){
        super.onResume()
        refresh()
        if(enabled) startForegroundService(Intent(this,Monitor::class.java))
    }
    override fun onDestroy(){
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        Shizuku.removeRequestPermissionResultListener(result)
        Shizuku.removeBinderReceivedListener(ready)
        Shizuku.removeBinderDeadListener(dead)
        super.onDestroy()
    }
}
