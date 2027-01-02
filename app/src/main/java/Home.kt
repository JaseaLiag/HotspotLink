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
    private lateinit var mode:CheckBox
    private lateinit var prefer:CheckBox
    private val options=linkedMapOf<RunMode,RadioButton>()
    private lateinit var help:TextView
    private lateinit var sources:LinearLayout
    private lateinit var sourceHelp:TextView
    private val airButtons=linkedMapOf<AirChoice,RadioButton>()
    private lateinit var rule:TextView
    private lateinit var feed:TextView
    private val tick=object:Runnable {
        override fun run(){
            updateFeed()
            feed.postDelayed(this,1500)
        }
    }
    private fun updateFeed() {
        if(!airMode) { feed.visibility=View.GONE;return }
        feed.visibility=View.VISIBLE
        val elapsed=AirRun.lastSignal?.let {
            "最近一次 VoWLAN 活动 · ${(android.os.SystemClock.elapsedRealtime()-it)/1000} 秒前"
        } ?: "尚未检测到 VoWLAN 活动"
        feed.text=when {
            !enabled->"启用自动切换后，这里会显示 VoWLAN 活动和热点设备数。"
            !Monitor.controlReady->"连接后开始监测 AirSIM 活动。"
            else->"${AirRun.info}\n$elapsed"
        }
    }
    private lateinit var toggle:Button
    private lateinit var grant:Button
    private lateinit var optimize:Button
    private lateinit var alarmAccess:Button
    private lateinit var audit:CheckBox
    private val teal=0xff00675b.toInt()
    private val ink=0xff15362f.toInt()
    private val muted=0xff4a635e.toInt()
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private val exempt get()=power.isIgnoringBatteryOptimizations(packageName)
    private val appUri get()=Uri.parse("package:$packageName")
    private fun refresh(){
        val selected=runMode
        val allowed=selected!=RunMode.ROOT && granted()
        options.forEach { (key,button)->
            button.isEnabled=!enabled
            button.isChecked=selected==key
        }
        help.text=when(selected) {
            RunMode.AUTO -> "优先申请 Root，失败时使用已授权的 Shizuku。"
            RunMode.ROOT -> "仅使用 Root。启用时请在手机的 Root 管理器中允许授权。"
            RunMode.SHIZUKU -> "仅使用 Shizuku，请先启动服务并授权。"
        } + if(enabled) "暂停后可切换方式。" else ""
        grant.visibility=if(selected==RunMode.ROOT) View.GONE else View.VISIBLE
        mode.isEnabled=!enabled
        mode.isChecked=airMode
        mode.text=if(enabled) "AirSIM 联动（暂停后可修改）" else "AirSIM 联动"
        sources.visibility=if(airMode) View.VISIBLE else View.GONE
        if(airMode) {
            airButtons.forEach { (key,button)->
                button.isEnabled=!enabled
                button.isChecked=key==airChoice
            }
            if(!enabled) {
                val next=selectedAirTarget()
                sourceHelp.text=(next?.let { "已识别 "+it.title } ?: airChoice.missing())+
                    if(airChoice==AirChoice.AUTO) "。两版共存时优先修补版。" else "。只监听所选版本。"
            } else sourceHelp.text="暂停后可修改来源。活动记录可来自热点或路由器。"
        }
        prefer.visibility=if(airMode) View.VISIBLE else View.GONE
        prefer.isEnabled=!enabled
        prefer.isChecked=preferRouter
        rule.text=when {
            !airMode -> "普通模式 · Wi-Fi 断开 5 秒后开热点，连接后立即关闭。"
            preferRouter -> "外部 Wi-Fi 可上网且稳定 20 秒后，可暂时断开唯一的热点设备。若未检测到 VoWLAN 恢复，会重开热点。仅建议 iPhone 独用热点时开启。"
            else -> "Wi-Fi 断开 5 秒或 45 秒没有 VoWLAN 活动时开热点。热点无人使用且 VoWLAN 持续稳定才关。"
        }
        updateFeed()
        val link=when {
            !enabled -> selected.title
            !Monitor.running -> "服务启动中"
            else -> Monitor.connectionText
        }
        state.text=(if(wifi()) "Wi-Fi 已连接" else "Wi-Fi 未连接")+"    /    "+link
        status.text = when {
            !enabled -> "自动切换已暂停"
            !Monitor.running -> "正在启动监测"
            !Monitor.controlReady -> "等待连接"
            else -> "正在后台监测"
        }
        grant.text = when {
            !Shizuku.pingBinder() -> "打开 Shizuku"
            allowed -> "管理 Shizuku 授权"
            else -> "申请 Shizuku 授权"
        }
        toggle.text=if(enabled) "暂停自动切换" else "启用自动切换"
        battery.text=if(exempt) "已允许忽略电池优化。请在系统中允许热点联动自启动和后台运行。"
            else "电池优化可能推迟熄屏切换。可单独为热点联动申请豁免，这可能增加耗电。"
        optimize.text=if(exempt) "查看应用设置" else "允许锁屏运行"
        val exact=preciseWake
        battery.append(if(exact) "\n精确唤醒可用。断网后由系统和应用双重计时。"
            else "\n精确唤醒未开启。深度待机可能推迟 5 秒切换，可在「闹钟和提醒」中允许。")
        alarmAccess.visibility=if(exact) View.GONE else View.VISIBLE
        audit.isChecked=auditEnabled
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
        box.label("热点联动   /   1.6",15,teal,true)
        val overview=card()
        status=overview.label("",24,ink,true)
        state=overview.label("",14,teal)
        overview.label("运行方式",16,ink,true)
        val modes=RadioGroup(this).apply {
            val metrics=resources.displayMetrics
            orientation=if(metrics.widthPixels/metrics.density>=350 && resources.configuration.fontScale<=1.1f)
                RadioGroup.HORIZONTAL else RadioGroup.VERTICAL
            overview.addView(this)
        }
        for(option in RunMode.values()) {
            val button=RadioButton(this).apply {
                id=View.generateViewId()
                isSaveEnabled=false
                text=option.title
                minHeight=dp(48)
                textSize=14f
                setTextColor(ink)
                setPadding(0,0,dp(4),0)
                isChecked=option==runMode
            }
            options[option]=button
            modes.addView(button)
        }
        modes.setOnCheckedChangeListener { _,id ->
            val next=options.entries.firstOrNull { it.value.id==id }?.key
            if(!enabled && next!=null && runMode!=next) {
                prefs.edit().putString("runMode",next.name).apply()
                logLine("已选择 ${next.title}")
            }
        }
        help=overview.label("",14,muted)
        mode=CheckBox(this).apply {
            isChecked=airMode
            setTextColor(ink)
            textSize=16f
            setOnCheckedChangeListener { _,v->
                if(!enabled && v!=airMode) {
                    prefs.edit().putBoolean("airMode",v).apply()
                    logLine(if(v) "已选择 AirSIM 联动" else "已选择普通模式")
                }
            }
            overview.addView(this)
        }
        sources=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            overview.addView(this)
        }
        sources.label("AirSIM 来源",15,ink,true)
        val sourceGroup=RadioGroup(this).apply {
            orientation=modes.orientation
            sources.addView(this)
        }
        for(choice in AirChoice.values()) {
            val option=RadioButton(this).apply {
                id=View.generateViewId()
                isSaveEnabled=false
                text=choice.label
                minHeight=dp(48)
                textSize=14f
                setTextColor(ink)
                setPadding(0,0,dp(4),0)
                isChecked=choice==airChoice
            }
            airButtons[choice]=option
            sourceGroup.addView(option)
        }
        sourceGroup.setOnCheckedChangeListener { _,id->
            val choice=airButtons.entries.firstOrNull { it.value.id==id }?.key
            if(!enabled && choice!=null && choice!=airChoice)
                prefs.edit().putString("airChoice",choice.name).apply()
        }
        sourceHelp=sources.label("",13,muted)
        prefer=CheckBox(this).apply {
            text="优先外部 Wi-Fi"
            isChecked=preferRouter
            setTextColor(teal)
            textSize=16f
            setOnCheckedChangeListener { _,v->
                if(!enabled && v!=preferRouter) {
                    prefs.edit().putBoolean("preferRouter",v).apply()
                    logLine(if(v) "已允许尝试切回外部 Wi-Fi" else "已停用主动试切")
                }
            }
            overview.addView(this)
        }
        rule=overview.label("",15,muted)
        feed=overview.label("",14,teal)
        toggle=overview.button(true) {
            val start=!enabled
            val i=Intent(this,Monitor::class.java)
            if(start && runMode==RunMode.SHIZUKU && !granted()) {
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
        overview.label("联动模式只在本机判断 AirSIM 活动。Wi-Fi 断开 5 秒或监听期间 45 秒无活动会开热点。切换时 iPhone 可能短暂离线，请为常用 Wi-Fi 和热点开启自动加入。",13,muted)
        val standby=card()
        standby.label("锁屏待机",18,ink,true)
        battery=standby.label("",14,muted)
        optimize=standby.button(false) {
            val details=Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,appUri)
            if(exempt) launchSettings(details)
            else launchSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,appUri),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),details)
        }
        alarmAccess=standby.button(false) {
            launchSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,appUri),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,appUri))
        }.apply { text="允许精确唤醒" }
        audit=CheckBox(this).apply {
            text="锁屏漏报补检"
            setTextColor(ink)
            textSize=16f
            isChecked=auditEnabled
            setOnCheckedChangeListener { _,v->
                if(v!=auditEnabled) {
                    prefs.edit().putBoolean("auditScreenOff",v).apply()
                    if(enabled) startForegroundService(Intent(this@Home,Monitor::class.java))
                }
            }
            standby.addView(this)
        }
        standby.label("若亮屏时才发现断网，可开启补检。熄屏且仍显示连着 Wi-Fi 时约每 5 分钟检查一次，系统可能延后，会增加耗电。正常断网仍等 5 秒。",13,muted)
        standby.label("若使用 Shizuku，重启后请检查服务。首次启用前请设置热点密码，热点可能消耗移动流量。",13,muted)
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
        feed.post(tick)
    }
    override fun onPause(){
        feed.removeCallbacks(tick)
        super.onPause()
    }
    override fun onDestroy(){
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        Shizuku.removeRequestPermissionResultListener(result)
        Shizuku.removeBinderReceivedListener(ready)
        Shizuku.removeBinderDeadListener(dead)
        super.onDestroy()
    }
}
