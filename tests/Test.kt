import liang.hotspot.link.*

fun main() {
    testStandby()
    testFix1()
    testBackend()
    testRoute()
    testReturn()
    testAirMode()
    var count = 0
    fun expect(ok: Boolean) { count++; check(ok) { "failed at $count" } }
    val rule=Rule()
    expect(rule.update(true,0)==0L)
    expect(rule.update(false,100)==5000L)
    expect(rule.update(false,5099)==1L)
    expect(rule.update(false,5100)==0L)
    expect(rule.update(true,5500)==0L)
    expect(rule.update(false,6000)==5000L)
    expect(rule.update(true,10999)==0L)
    expect(rule.update(false,11000)==5000L)
    expect(rule.update(false,15999)==1L)
    expect(rule.update(false,16000)==0L)
    expect(Rule().update(false,9999)==5000L)

    val plan=SwitchPlan()
    fun action(ms:Long, ready:Boolean=true, busy:Boolean=false)=plan.claim(ms, ready,busy)
    expect(action(0)==null)
    expect(plan.observe(true,false,0))
    expect(action(0)!=null) // close immediately
    expect(!plan.observe(true,false,100))
    expect(action(200)==null)
    expect(plan.observe(false,false,1000))
    expect(plan.delay(1000)==5000L)
    expect(!plan.observe(false,false,5000))
    expect(action(5999)==null)
    expect(plan.observe(true,false,5999))
    expect(action(5999)!=null)
    expect(action(6000)==null)
    expect(plan.observe(false,false,6200))
    expect(action(11199)==null)
    expect(action(11200,ready=false)==null)
    expect(plan.elapsed(11200)==5000L)
    // Shizuku connects late. Serialize with an existing binder operation.
    expect(action(19000,busy=true)==null)
    val ticket=action(20000)
    expect(ticket!=null)
    expect(action(20001)==null)
    expect(plan.observe(true,false,20002))
    expect(ticket!=plan.generation)
    expect(action(20002)!=null)
    // Flight mode blocks activation. Leaving it starts a fresh wait.
    expect(plan.observe(false,false,20100))
    expect(plan.observe(false,true,25000))
    expect(plan.blocked)
    plan.refresh()
    expect(action(90000)==null)
    expect(plan.observe(false,false,91000))
    expect(action(95999)==null)
    expect(action(96000)!=null)
    // No extra commands when screen turns on after a long idle.
    expect(!plan.observe(false,false,2000000))
    expect(action(2000000)==null)
    expect(plan.observe(true,false,2000001))
    expect(action(2000001)!=null)
    val retry=Reconnect()
    expect(retry.next()==1500L)
    expect(retry.next()==5000L)
    expect(retry.next()==15000L)
    expect(retry.next()==null)
    retry.reset()
    expect(retry.next()==1500L)
    println("$count deterministic checks passed")

    // Independent reference model for lock/wake, rapid network changes,
    // delayed timers, idle mode exits, and unavailable/busy control service.
    val r=java.util.Random(3888)
    val subject=SwitchPlan()
    var was:Pair<Boolean,Boolean>?=null
    var due:Long?=null
    var t=0L
    repeat(50000) {
        t+=if(r.nextInt(30)==0) 600000 else r.nextInt(500).toLong()
        val state=if(was==null || r.nextInt(12)==0) Pair(r.nextBoolean(),r.nextInt(7)==0) else was!!
        val (wifi,air)=state
        if(was!=state) {
            was=state
            due=when { wifi->t; air->null; else->t+5000 }
        }
        subject.observe(wifi,air,t)
        val available=r.nextInt(4)!=0
        val busy=r.nextInt(4)==0
        val act=available && !busy && due?.let { target -> t>=target }==true
        check((subject.claim(t,available,busy)!=null)==act) { "iteration $it" }
        if(act) due=null
    }
    println("50000 simulated events passed")
}

private fun testAirMode(){
    var checks=0
    fun expect(b:Boolean) { ++checks; check(b) { "LinkPolicy failure $checks" } }
    val start=1800000000000L
    fun parse(s:String,time:Long=start) = AirMarker.parse("1800000000.000   200  204 I AirSIMBridge: $s",start,time)
    for(p in listOf("/v1/health","/api/events","/api/calls/events","/api/calls/status","/api/status","/api/health"))
        expect(parse("vowlan_control_forwarded method=GET path=$p")==Signal.TRAFFIC)
    expect(parse("vowlan_service_destroyed")==Signal.STOP)
    expect(parse("vowlan_ready")==null)
    expect(parse("vowlan_state paired=true agent_ready=true")==null)
    expect(parse("vowlan_control_failed path=/api/events")==null)
    expect(parse("vowlan_control_forwarded method=GET path=/api/sms")==null)
    expect(parse("vowlan_control_forwarded method=GET path=/api/events",start+3001)==null)
    expect(AirMarker.parse("1799999999.900  1 2 I AirSIMBridge: vowlan_service_destroyed",start,start)==null)
    expect(AirMarker.parse("1800000000.000  1 2 I Other: vowlan_service_destroyed",start,start)==null)
    fun plan(wifi:Boolean=true,state:Int=OFF,clients:Int=UNKNOWN)=LinkPolicy().apply {
        network(wifi,false,0)
        source(true,0)
        hotspot(state,clients,0)
    }
    val a=plan(false)
    expect(a.choose(4999).request==null)
    expect(a.choose(5000).request==true)
    a.network(true,false,5100)
    expect(a.choose(5101).wake==50100L)
    expect(a.choose(50099).request==null)
    expect(a.choose(50100).request==true)
    a.traffic(51000)
    expect(a.choose(95999).request==null)
    expect(a.choose(96000).request==true)
    a.network(false,false,97000)
    a.network(true,false,101999)
    expect(a.choose(102000).request==null)
    a.stopped(103000)
    expect(a.choose(107999).request==null)
    expect(a.choose(108000).request==true)
    a.traffic(108010)
    expect(a.choose(108030).request==null)
    a.network(false,true,109000)
    expect(a.choose(200000).request==null)
    a.network(false,false,201000)
    expect(a.choose(205999).request==null)
    expect(a.choose(206000).request==true)
    val b=plan(true,ON,1)
    repeat(11) { b.traffic(it*15000L);expect(b.choose(it*15000L).request==null) }
    b.hotspot(ON,0,151000)
    expect(b.samples==0)
    b.traffic(152000)
    b.traffic(167000)
    expect(b.choose(182000).request==null) // no third sample
    b.traffic(182000)
    expect(b.choose(182000).request==false)
    b.hotspot(ON,1,182001)
    expect(b.choose(182002).request==null)
    b.hotspot(ON,UNKNOWN,183000)
    repeat(5){ b.traffic(184000+it*15000L) }
    expect(b.choose(244000).request==null)
    b.hotspot(ON,0,245000)
    b.traffic(246000);b.traffic(272000);b.traffic(282000)
    expect(b.choose(282000).request==null)
    b.traffic(302000)
    expect(b.choose(302000).request==false)
    b.network(true,false,303000,true)
    expect(b.choose(303000).request==null)
    b.traffic(302500)
    expect(b.last==null)
    b.traffic(303001);b.traffic(318001);b.traffic(333001)
    expect(b.choose(333001).request==false)
    b.source(false,333002)
    expect(b.choose(333003).request==null)
    b.hotspot(OFF,UNKNOWN,333003)
    expect(b.choose(378001).request==null) // A broken reader cannot establish silence.
    val c=plan(true,ON,0)
    c.traffic(0);c.traffic(15000);c.traffic(30000)
    expect(c.choose(30000).request==false)
    expect(c.choose(55001).request==null)
    c.hotspot(OFF,UNKNOWN,57000)
    expect(c.choose(74999).request==null)
    expect(c.choose(75000).request==true)
    val noClients=plan(true,ON,0)
    repeat(121) { noClients.traffic(250L*it) }
    expect(noClients.choose(30000).request==false)
    noClients.hotspot(ON,1,30001)
    expect(noClients.choose(30002).request==null)
    val timeout=plan(false,ON,0)
    timeout.hotspot(10,UNKNOWN,120000)
    expect(timeout.choose(120001).request==null)
    timeout.hotspot(OFF,UNKNOWN,120500)
    expect(timeout.choose(125499).request==null)
    expect(timeout.choose(125500).request==true)
    val weak=plan(true,ON,0)
    weak.traffic(0)
    weak.traffic(10000)
    weak.traffic(20000)
    weak.traffic(29999)
    expect(weak.choose(29999).request==null)
    weak.network(true,false,30000,true)
    weak.traffic(30100)
    expect(weak.choose(30100).request==null)
    weak.traffic(45000)
    weak.traffic(60100)
    expect(weak.choose(60100).request==false)
    weak.stopped(60101)
    expect(weak.choose(60102).request==null)
    val tries=Attempts()
    tries.sync(true);tries.failed(0)
    expect(tries.retryAt==5000L)
    tries.failed(5000);expect(tries.retryAt==20000L)
    tries.failed(20000);expect(tries.retryAt==Long.MAX_VALUE)
    tries.sync(false);expect(tries.retryAt==0L)
    tries.inCall(100000);expect(tries.retryAt==115000L)
    println("$checks AirSIM checks passed")
    val rnd=java.util.Random(1203888)
    val p=plan()
    var t=0L
    var upAt=t
    var lastPeer:Long?=null
    var zeroAt=0L
    var lastChange=t
    repeat(100000){
        t+=rnd.nextInt(12000)
        when(rnd.nextInt(20)){
            0,1->{
                if(p.network(rnd.nextBoolean(),rnd.nextInt(7)==0,t)){
                    upAt=t;lastPeer=null;lastChange=t
                }
            }
            2,3->{
                val state=if(rnd.nextInt(3)==0) OFF else ON
                val n=if(state==ON) rnd.nextInt(4)-1 else UNKNOWN
                if(p.ap!=state || p.clients!=n) zeroAt=t
                p.hotspot(state,n,t)
            }
            4->{p.source(rnd.nextInt(4)!=0,t);lastChange=t}
            5->{p.stopped(t);lastPeer=null;lastChange=t}
            else->{p.traffic(t); if(p.watching && p.wifi==true && !p.flight)lastPeer=t}
        }
        val action=p.choose(t).request
        if(p.flight) check(action==null)
        if(action==false){
            check(p.wifi==true && p.ap==ON && p.clients==0 && p.watching && p.samples>=3)
            check(t-maxOf(zeroAt,lastChange)>=30000)
            check(lastPeer!=null && t-lastPeer!!<=25000)
        }
        if(action==true) {
            check(p.ap!=ON && t-upAt>=5000)
            if(lastPeer!=null)check(t-lastPeer!!>=45000)
        }
    }
    println("100000 simulated AirSIM events passed")
}

private fun testReturn(){
    var n=0
    fun expect(value:Boolean) { ++n;check(value){"RouterTrial check $n"} }
    fun active(clients:Int=1,valid:Boolean=true,watch:Boolean=true):LinkPolicy {
        val p=LinkPolicy(RouterTrial())
        p.network(true,false,0)
        p.trial!!.validation(valid)
        p.source(watch,0)
        p.hotspot(ON,clients,0)
        p.choose(0)
        return p
    }
    fun afterCut():LinkPolicy {
        val p=active()
        p.traffic(12000)
        check(p.choose(20000).probe)
        p.hotspot(10,UNKNOWN,20500)
        p.hotspot(OFF,UNKNOWN,21000)
        p.startTrial(21000,true)
        return p
    }
    val p=active()
    expect(p.choose(1).wake==20000L)
    p.traffic(10000)
    expect(!p.choose(19999).probe)
    val d=p.choose(20000)
    expect(d.probe && d.request==false)
    p.hotspot(ON,2,20010)
    expect(!p.choose(20010).probe)
    p.hotspot(ON,1,30000)
    expect(p.choose(30000).wake==50000L)
    expect(!p.choose(50000).probe)
    p.traffic(50010)
    expect(p.choose(50010).probe)
    p.trial!!.validation(false)
    expect(p.choose(50011).request==null)
    p.trial!!.validation(true)
    expect(p.choose(50012).wake==70012L)
    expect(!p.choose(70012).probe)
    p.traffic(70013)
    expect(p.choose(70013).probe)
    p.network(true,false,70014,true)
    expect(!p.choose(70015).probe)
    for(q in listOf(active(2),active(UNKNOWN),active(1,false),active(1,true,false),active(3))) {
        q.traffic(15000)
        expect(q.choose(20000).request==null)
    }
    expect(!active().choose(60000).probe)
    val blocked=active()
    blocked.traffic(2000)
    expect(!blocked.choose(27001).probe)
    blocked.network(true,true,30000)
    expect(blocked.choose(120000).request==null)

    val s=afterCut()
    expect(s.last==null && s.trial!!.testing)
    s.traffic(20500)
    s.traffic(23999)
    expect(s.last==null)
    expect(s.choose(24000).wake==41000L)
    s.traffic(24000)
    expect(s.choose(24000).wake==56000L)
    s.traffic(28999)
    expect(s.trial!!.testing)
    s.traffic(29000)
    expect(!s.trial!!.testing && s.choose(29000).request==null)
    expect(s.choose(73999).request==null)
    expect(s.choose(74000).request==true)

    val noPeer=afterCut()
    expect(noPeer.choose(40999).request==null)
    expect(noPeer.choose(41000).request==true)
    noPeer.traffic(42000)
    expect(noPeer.choose(42000).request==true)
    noPeer.hotspot(ON,UNKNOWN,42500)
    noPeer.choose(42500)
    noPeer.hotspot(ON,1,43000)
    expect(noPeer.choose(43000).wake==621000L)
    noPeer.traffic(620000)
    expect(!noPeer.choose(620999).probe)
    expect(noPeer.choose(621000).probe)
    noPeer.hotspot(OFF,UNKNOWN,622000)
    noPeer.startTrial(622000,true)
    expect(noPeer.choose(642000).request==true)
    noPeer.hotspot(ON,1,643000)
    noPeer.choose(643000)
    noPeer.traffic(1299000)
    expect(!noPeer.choose(1300000).probe)
    noPeer.network(true,false,1301000,true)
    noPeer.trial!!.validation(true)
    noPeer.choose(1301000)
    noPeer.traffic(1319000)
    expect(noPeer.choose(1321000).probe)

    val one=afterCut()
    one.traffic(40000)
    expect(one.choose(55999).request==null)
    expect(one.choose(56000).request==true)
    val edge=afterCut()
    edge.traffic(41000)
    expect(edge.choose(41000).request==true)
    val lostNet=afterCut()
    lostNet.network(false,false,30000)
    expect(lostNet.choose(34999).request==null)
    expect(lostNet.choose(35000).request==true)
    val lostInternet=afterCut()
    lostInternet.trial!!.validation(false)
    expect(lostInternet.choose(31000).request==true)
    val lostSource=afterCut()
    lostSource.source(false,30000)
    expect(lostSource.choose(30000).request==true)
    val restarted=LinkPolicy(RouterTrial(cooldownUntil=620000L,restore=true))
    restarted.network(true,false,24000)
    restarted.hotspot(OFF,UNKNOWN,24001)
    expect(restarted.choose(24001).request==true)
    val flight=afterCut()
    flight.network(false,true,22000)
    expect(flight.choose(30000).request==null)
    val normal=active(0)
    normal.traffic(1)
    normal.traffic(15001)
    normal.traffic(30001)
    expect(!normal.choose(30001).probe && normal.choose(30001).request==false)
    val old=LinkPolicy()
    old.network(true,false,0)
    old.hotspot(ON,1,0)
    old.source(true,0)
    old.traffic(12000)
    expect(old.choose(20000).request==null)

    println("$n router return checks passed")
    val rand=java.util.Random(13001)
    var successes=0
    var restores=0
    repeat(25000) {
        val sim=afterCut()
        var first:Long?=null
        var ok=false
        var t=21000L
        repeat(rand.nextInt(7)) {
            t+=rand.nextInt(21500)
            val a=first
            if(!ok && t>=24000L) {
                if(a==null && t<41000L) first=t
                else if(a!=null && t-a>=5000L && t<56000L) ok=true
            }
            sim.traffic(t)
            sim.choose(t)
        }
        val decision=sim.choose(maxOf(t,56000L))
        if(ok) {
            check(!sim.trial!!.restore && !sim.trial!!.testing && decision.request==null)
            successes++
        } else {
            check(decision.request==true && sim.trial!!.restore)
            restores++
        }
    }
    println("25000 simulated return windows passed ($successes verified, $restores back to hotspot)")
}

private fun testBackend() {
    var n=0
    fun verify(ok:Boolean) { n++; check(ok) { "backend selection check $n" } }
    verify(RunMode.read(null)==RunMode.AUTO)
    verify(RunMode.read("unknown")==RunMode.AUTO)
    for(mode in RunMode.values()) verify(RunMode.read(mode.name)==mode)
    val auto=BackendPlan(RunMode.AUTO)
    verify(auto.choose(true)==Backend.ROOT)
    verify(auto.choose(false)==Backend.ROOT)
    verify(auto.accepts(Backend.ROOT,0))
    verify(!auto.accepts(Backend.ROOT,2000))
    verify(!auto.accepts(Backend.ROOT,-1))
    verify(!auto.accepts(Backend.SHIZUKU,0))
    verify(!auto.accepts(Backend.SHIZUKU,2000))
    auto.rejectRoot()
    verify(auto.choose(false)==null)
    verify(auto.choose(true)==Backend.SHIZUKU)
    verify(!auto.accepts(Backend.ROOT,0))
    verify(auto.accepts(Backend.SHIZUKU,2000))
    verify(auto.accepts(Backend.SHIZUKU,0))
    verify(!auto.accepts(Backend.SHIZUKU,10023))
    verify(!auto.accepts(Backend.SHIZUKU,-1))
    verify(auto.choose(false)==null && auto.choose(true)==Backend.SHIZUKU)
    verify(BackendPlan(RunMode.AUTO).choose(true)==Backend.ROOT)
    val root=BackendPlan(RunMode.ROOT)
    verify(root.choose(true)==Backend.ROOT && root.choose(false)==Backend.ROOT)
    verify(root.accepts(Backend.ROOT,0))
    verify(!root.accepts(Backend.SHIZUKU,0))
    root.rejectRoot()
    verify(root.choose(true)==null && root.choose(false)==null)
    verify(!root.accepts(Backend.SHIZUKU,2000))
    val sh=BackendPlan(RunMode.SHIZUKU)
    verify(sh.choose(false)==null)
    verify(sh.choose(true)==Backend.SHIZUKU)
    verify(!sh.accepts(Backend.ROOT,0))
    verify(sh.accepts(Backend.SHIZUKU,0) && sh.accepts(Backend.SHIZUKU,2000))
    verify(controlFailure("SecurityException access denied"))
    verify(controlFailure("系统错误 14"))
    verify(controlFailure("失败 RemoteException"))
    verify(!controlFailure("通话中，推迟关闭"))
    verify(!controlFailure("已取消"))
    verify(!controlFailure("已确认"))
    println("$n backend checks passed")
}

private fun testRoute() {
    var n=0
    fun verify(ok:Boolean) { n++; check(ok) { "route evidence check $n" } }
    fun ip(addr:String)=java.net.InetAddress.getByName(addr)
    val keys=RouteEvidence.localKeys(listOf(ip("192.168.1.5"),ip("127.0.0.1"),ip("::1"),
        ip("0.0.0.0"),ip("169.254.1.1"),ip("224.0.0.1")))
    val v4="0501A8C0:1DA8"
    val v6="0000000000000000FFFF0000$v4"
    verify(keys==setOf(v4,v6))
    val uid=10227
    fun row(local:String=v4,state:String="01",owner:Int=uid)=
        "   3: $local 00000000:0000 $state 00000000:00000000 00:00000000 00000000  $owner  0 0 1"
    fun hit(vararg records:String)=RouteEvidence.matches(records.asSequence(),uid,keys)
    val listen=row(state="0A")
    verify(hit(listen,row()))
    verify(hit("sl local_address","",row(),listen))
    verify(hit(row(v6,"0A"),row(v6)))
    verify(!hit(listen))
    verify(!hit(row()))
    verify(!hit(listen,row(owner=uid+1)))
    verify(!hit(row(state="0A",owner=2000),row()))
    verify(!hit(listen,row("0501A8C0:1DA9")))
    verify(!hit(listen,row("0601A8C0:1DA8")))
    verify(!hit(listen,row("00000000:1DA8")))
    verify(!hit(listen,row(v6)))
    verify(!hit(listen,row(state="06")))
    verify(!hit("garbage", "0: $v4 x 01 ",listen))
    verify(!RouteEvidence.matches(sequenceOf(listen,row()),uid,emptySet()))
    verify(!RouteEvidence.matches(sequenceOf(row(state="0A",owner=0),row(owner=0)),0,keys))
    println("$n route evidence checks passed")
}

private fun testFix1() {
    var n=0
    fun verify(value:Boolean) { ++n; check(value){"Fix1 case $n failed"} }
    val fix=AirTarget(AirVariant.FIX,10214,"0.9.12-vowlanfix.1")
    val stock=AirTarget(AirVariant.OFFICIAL,10429,"0.9.12")
    val both=listOf(stock,fix)
    verify(fix.variant.id=="com.airsim.phonecontrol.vowlan143test")
    verify(stock.variant.id=="com.airsim.phonecontrol.standalone")
    verify(AirVariant.known(fix.variant.id))
    verify(!AirVariant.known(fix.variant.id+".test"))
    verify(AirChoice.from(null).select(listOf(fix))==fix)
    verify(AirChoice.from("invalid").select(both)==fix)
    verify(AirChoice.AUTO.select(both.reversed())==fix)
    verify(AirChoice.AUTO.select(listOf(stock))==stock)
    verify(AirChoice.AUTO.select(listOf(fix.copy(enabled=false),stock))==stock)
    verify(AirChoice.AUTO.select(listOf(fix.copy(uid=-1),stock))==stock)
    verify(AirChoice.AUTO.select(emptyList())==null)
    verify(AirChoice.FIX.select(listOf(stock))==null)
    verify(AirChoice.OFFICIAL.select(listOf(fix))==null)
    verify(AirChoice.OFFICIAL.select(both)==stock)
    verify(AirChoice.FIX.select(both)==fix)
    verify(AirChoice.FIX.select(listOf(fix.copy(enabled=false)))==null)
    verify(fix.matches(AirVariant.FIX.wire,10214))
    verify(!fix.matches(AirVariant.FIX.wire,stock.uid))
    verify(!stock.matches(AirVariant.FIX.wire,stock.uid))
    verify(!fix.copy(uid=2000).matches(AirVariant.FIX.wire,2000))
    verify(!fix.copy(enabled=false).matches(AirVariant.FIX.wire,10214))
    verify(AirVariant.fromWire(0)==null && AirVariant.fromWire(-1)==null)
    verify(AirVariant.fromWire(1)==AirVariant.FIX && AirVariant.fromWire(2)==AirVariant.OFFICIAL)
    verify(fix.title.contains("0.9.12-vowlanfix.1"))
    val epoch=1800000000123L
    val prefix="         1800000000.123  2582  3441 I AirSIMBridge: "
    val marker="vowlan_control_forwarded method=GET path=/api/events"
    verify(Regex(AirMarker.LOG_FILTER).containsMatchIn(marker+"\u0000"))
    verify(AirMarker.parse(prefix+marker,epoch,epoch+321)==Signal.TRAFFIC)
    verify(AirMarker.parse(prefix.replace("Bridge:","Bridge  :")+marker,epoch,epoch)==Signal.TRAFFIC)
    verify(AirMarker.parse(prefix.replace("AirSIMBridge","OtherAirSIMBridge")+marker,epoch,epoch)==null)
    verify(AirMarker.parse(prefix+marker+"-other",epoch,epoch)==null)
    verify(AirMarker.parse(prefix+"vowlan_control_listening port=7592",epoch,epoch)==null)
    verify(AirMarker.parse(prefix+"vowlan_service_destroyed",epoch,epoch)==Signal.STOP)
    val p=LinkPolicy(RouterTrial())
    p.network(false,false,0)
    p.source(true,10)
    p.hotspot(OFF,0,100)
    p.traffic(140)
    verify(p.lastSeen==140L && p.last==null)
    verify(p.choose(4999).request==null)
    verify(p.choose(5000).request==true)
    p.hotspot(ON,1,5500)
    p.traffic(5600)
    verify(p.lastSeen==5600L && p.last==null)
    p.network(true,false,6000)
    p.trial!!.validation(true)
    p.choose(6000)
    verify(p.lastSeen==null && p.last==null)
    p.traffic(5999)
    verify(!p.choose(26000).probe)
    p.traffic(26200)
    verify(p.choose(26201).probe)
    p.hotspot(OFF,UNKNOWN,27000)
    p.startTrial(27000,true)
    p.traffic(27001)
    verify(p.last==null && p.lastSeen==null)
    p.traffic(33000)
    verify(p.last==33000L && p.lastSeen==33000L)
    p.traffic(39000)
    verify(!p.trial!!.testing && !p.trial!!.restore)
    p.source(false,40000)
    verify(p.last==null && p.lastSeen==null && p.samples==0)
    verify(p.choose(120000).request==null)
    p.source(true,121000)
    p.traffic(119000)
    verify(p.lastSeen==null)
    verify(p.choose(165999).request==null)
    verify(p.choose(166000).request==true)
    p.source(false,170000)
    p.network(false,false,171000)
    verify(p.choose(176000).request==true)
    p.network(false,true,180000)
    verify(p.choose(190000).request==null)
    println("$n Fix1 package, event and handoff checks passed")
}

private fun testStandby() {
    var checks=0
    fun expect(b:Boolean) { checks++; check(b) { "standby check $checks" } }
    val t=DeadlineSlot()
    expect(t.at==null && t.take(0)==null)
    expect(t.replace(5000,true))
    expect(!t.replace(5000,true))
    expect(t.take(4999)==null)
    expect(t.take(5000)==0L)
    expect(t.take(5000)==null)
    expect(!t.replace(null,true))
    expect(t.replace(10200,false))
    expect(t.replace(10200,true)) // granting access upgrades an existing deadline
    expect(t.replace(16000,true))
    expect(t.take(10200)==null)
    expect(t.take(65000)==49000L) // elapsed time continues in suspend
    expect(t.take(65001)==null)
    expect(t.replace(80000,true))
    expect(t.replace(Long.MAX_VALUE,false))
    expect(t.take(90000)==null)
    expect(AUDIT_MS>=300000L)
    for(i in 0..15) {
        val actual=needsAudit(i and 1!=0,i and 2!=0,i and 4!=0,i and 8!=0)
        expect(actual==(i==5))
    }

    val p=SwitchPlan()
    val retries=StartRetry()
    p.observe(false,false,1000)
    expect(p.claim(5999,true,false)==null)
    val token=p.claim(6000,true,false)!!
    expect(retries.finish(p,token,"未确认切换",6100)==11100L && p.pending)
    expect(p.claim(11100,true,false)==token)
    expect(retries.finish(p,token,"失败",11200)==26200L && p.pending)
    expect(p.claim(26200,true,false)==token)
    expect(retries.finish(p,token,"失败",26400)==null && !p.pending)
    expect(p.claim(100000,true,false)==null)
    p.observe(true,false,100001)
    retries.reset()
    expect(retries.finish(p,token,"失败",100002)==null)
    val closing=p.claim(100003,true,false)!!
    expect(retries.finish(p,closing,"失败",100004)==null && !p.pending)
    p.observe(false,false,100005)
    val opening=p.claim(105005,true,false)!!
    expect(retries.finish(p,opening,"已确认",105006)==null && !p.pending)
    expect(retries.finish(p,opening,"已符合规则",105006)==null && !p.pending)
    expect(retries.finish(p,opening,"已取消",105006)==null && !p.pending)
    p.observe(false,true,105007)
    expect(retries.finish(p,opening,"失败",105008)==null && !p.pending)
    expect(p.claim(500000,true,false)==null)
    val attempts=Attempts()
    attempts.sync(false)
    attempts.failed(100); expect(attempts.retryAt==15100L)
    attempts.failed(15100);expect(attempts.retryAt==75100L)
    attempts.sync(true);expect(attempts.retryAt==0L)

    val a=LinkPolicy(RouterTrial())
    a.network(true,false,0)
    a.hotspot(ON,1,10)
    expect(!shouldVerifyDrop(true,a,a.choose(9000)))
    a.network(false,false,10000)
    expect(!shouldVerifyDrop(true,a,a.choose(14999)))
    expect(shouldVerifyDrop(true,a,a.choose(15000)))
    expect(!shouldVerifyDrop(false,a,a.choose(16000)))
    a.network(false,true,20000)
    expect(!shouldVerifyDrop(true,a,a.choose(100000)))
    a.network(false,false,100001)
    a.hotspot(OFF,0,100500)
    expect(a.choose(105499).request==null)
    expect(a.choose(105500).request==true)
    expect(!shouldVerifyDrop(true,a,a.choose(105500)))
    a.network(true,false,105501)
    expect(a.choose(105502).request==null)
    println("$checks standby and start retry checks passed")

    val rnd=java.util.Random(388816)
    repeat(25000) {
        val due=DeadlineSlot()
        val basic=SwitchPlan()
        val air=LinkPolicy(RouterTrial())
        val start=rnd.nextInt(3000000).toLong()
        val target=start+5000
        val paused=rnd.nextInt(8)==0
        val returned=rnd.nextInt(3)==0
        val flight=rnd.nextInt(10)==0
        basic.observe(false,false,start)
        air.network(false,false,start)
        air.hotspot(OFF,UNKNOWN,start)
        check(air.choose(start).wake==target)
        due.replace(target,rnd.nextBoolean())
        val before=start+rnd.nextInt(5000)
        check(due.take(before)==null)
        if(paused) due.replace(null,false)
        if(returned || flight) {
            basic.observe(returned,flight,before)
            air.network(returned,flight,before)
        }
        val trigger=target+if(rnd.nextBoolean()) 0 else rnd.nextInt(600000).toLong()
        var opens=0
        repeat(3) { // alarm, delayed Handler and screen event can arrive in any order
            if(due.take(trigger)!=null) {
                val open=basic.claim(trigger,true,false)!=null && basic.connected==false
                check(open==(air.choose(trigger).request==true))
                if(open) opens++
            }
        }
        check(opens==if(paused||returned||flight) 0 else 1)
    }
    println("25000 simulated lock, wake, cancellation and duplicate timer scenarios passed")
}
