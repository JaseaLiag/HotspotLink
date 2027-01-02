package liang.hotspot.link
import android.content.Context
import android.os.*

class Monitor { companion object { var running=true } }

// Compile the real WakeTimer.kt against small in-memory Android fakes.
// Elapsed time can advance while no Handler runnable executes.
fun main(){
    var n=0
    fun expect(b:Boolean) { n++;check(b) { "wake case $n" } }
    val ctx=Context()
    val alarms=ctx.alarms
    var count=0
    val timer=WakeTimer(ctx,WakeTimer.SWITCH) { count++ }
    val receiver=WakeReceiver()
    fun request()=alarms.jobs.getValue(WakeTimer.SWITCH)
    SystemClock.elapsed=100
    timer.schedule(5100)
    val i=request().first.intent
    expect(i.clazz==WakeReceiver::class.java)
    expect(request().second==5100L && Handler.timers.values.single()==5000L)
    expect(alarms.listeners.isEmpty())
    val late=Handler.timers.keys.single()
    timer.schedule(5100)
    expect(alarms.registrations==1)
    SystemClock.elapsed=5099
    receiver.onReceive(ctx,i)
    expect(count==0 && timer.pending)
    SystemClock.elapsed=5100
    receiver.onReceive(ctx,i)
    expect(count==1 && !timer.pending)
    expect(alarms.jobs.isEmpty() && Handler.timers.isEmpty())
    late.run()
    receiver.onReceive(ctx,i)
    expect(count==1)
    alarms.exact=false
    timer.schedule(15100)
    expect(alarms.listeners.size==1 && alarms.jobs.size==1)
    val old=alarms.listeners.single()
    timer.schedule(20100)
    SystemClock.elapsed=15100
    old.onAlarm()
    receiver.onReceive(ctx,i)
    expect(count==1 && request().second==20100L)
    alarms.exact=true
    timer.schedule(20100)
    expect(alarms.listeners.isEmpty() && alarms.jobs.size==1)
    timer.cancel()
    SystemClock.elapsed=30100
    receiver.onReceive(ctx,i)
    expect(count==1 && alarms.jobs.isEmpty())
    alarms.revoked=true
    timer.schedule(35100)
    expect(alarms.jobs.size==1 && alarms.listeners.size==1)
    SystemClock.elapsed=36100
    alarms.listeners.single().onAlarm()
    expect(count==2 && alarms.jobs.isEmpty())
    alarms.broken=true
    timer.schedule(40100)
    expect(alarms.jobs.isEmpty() && Handler.timers.size==1)
    SystemClock.elapsed=40100
    Handler.timers.keys.single().run()
    expect(count==3 && Handler.timers.isEmpty())
    alarms.broken=false; alarms.revoked=false
    val bind=WakeTimer(ctx,WakeTimer.CONNECT){ count+=10 }
    val audit=WakeTimer(ctx,WakeTimer.AUDIT){ count+=100 }
    timer.schedule(45100);bind.schedule(41600);audit.schedule(340100)
    expect(alarms.jobs.size==3)
    val auditIntent=alarms.jobs.getValue(WakeTimer.AUDIT).first.intent
    SystemClock.elapsed=45100
    ctx.enabled=false
    receiver.onReceive(ctx,i)
    expect(count==3)
    timer.cancel();bind.cancel();audit.cancel()
    expect(alarms.jobs.isEmpty() && alarms.listeners.isEmpty() && Handler.timers.isEmpty())
    Monitor.running=false
    receiver.onReceive(ctx,i)
    expect(ctx.starts==0)
    ctx.enabled=true
    receiver.onReceive(ctx,auditIntent)
    expect(ctx.starts==0)
    receiver.onReceive(ctx,i)
    expect(ctx.starts==1 && count==3)
    println("$n WakeTimer checks with simulated Android alarms passed")
}
