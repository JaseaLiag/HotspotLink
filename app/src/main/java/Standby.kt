package liang.hotspot.link

const val LOSS_MS=5_000L
const val AUDIT_MS=300_000L

// An alarm, listener and UI-thread timer may all report one deadline.
// Only the main thread mutates this slot. Never deliver a superseded goal.
class DeadlineSlot {
    var at:Long?=null; private set
    private var exact=false
    fun replace(due:Long?, precise:Boolean):Boolean {
        val next=due?.takeUnless { it==Long.MAX_VALUE }
        if(at==next && (next==null || exact==precise)) return false
        at=next
        exact=precise
        return true
    }
    fun take(now:Long):Long? {
        val due=at ?: return null
        if(now<due) return null
        at=null
        return now-due
    }
}

fun needsAudit(optIn:Boolean, screenOn:Boolean, wifi:Boolean, flight:Boolean)=
    optIn && !screenOn && wifi && !flight

// The ordinary switch plan claims a transition only once. Re-arm only failed
// starts on the SAME generation. Never fight a later manual change or reconnect.
class StartRetry {
    private var failed=0
    var at:Long?=null; private set
    fun reset() { at=null; failed=0 }
    fun finish(plan:SwitchPlan, token:Long, result:String, now:Long):Long? {
        if(plan.generation!=token || plan.connected!=false || plan.blocked) return null
        at=null
        if(confirmed(result) || result=="已取消") return null
        val delay=when(++failed){ 1->5_000L; 2->15_000L; else->return null }
        plan.refresh()
        return (now+delay).also { at=it }
    }
}
fun confirmed(result:String)=result=="已确认" || result=="已符合规则"

// Respect pending waits, airplane mode and router trial protection.
fun shouldVerifyDrop(pending:Boolean,policy:LinkPolicy,decision:Choice) =
    pending && policy.wifi==false && !policy.flight && policy.ap==ON &&
        decision.request==null && decision.wake==null
