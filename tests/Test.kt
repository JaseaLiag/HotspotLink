import liang.hotspot.link.*

fun main() {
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
