package liang.hotspot.link

const val PREPARE_MS = 20_000L
const val FIRST_MS = 20_000L
const val CONFIRM_MS = 35_000L
const val RETRY_MS = 600_000L
private const val DRAIN_MS = 3_000L
private const val MIN_PAIR_MS = 5_000L

// The Android route and a lone hotspot client are hints. Only data received
// after this app confirmed AP shutdown can validate a trial.
class RouterTrial(
    var cooldownUntil:Long=0L,
    var restore:Boolean=false
) {
    private var valid=false
    private var since:Long?=null
    private var offAt:Long?=null
    private var firstPeer:Long?=null
    private var tries=0
    private var succeededAt:Long?=null
    private var reason="试切中断"
    val testing get()=offAt!=null
    val validated get()=valid

    fun routeChanged() {
        if(testing) fail("试切时网络已变化")
        valid=false
        since=null
        tries=0
        succeededAt=null
    }
    fun validation(value:Boolean):Boolean {
        if(valid==value) return false
        valid=value
        if(!value) {
            since=null
            if(testing) fail("外部 Wi-Fi 失去互联网连接")
        }
        return true
    }
    fun resetObservation() { since=null }
    fun started(now:Long, confirmedOff:Boolean) {
        tries++
        cooldownUntil=now+RETRY_MS
        since=null
        succeededAt=null
        firstPeer=null
        if(!confirmedOff || !valid) {
            fail("无法确认热点已关或外部 Wi-Fi 已失效")
            return
        }
        offAt=now
        restore=false
    }
    private fun fail(why:String) {
        reason=why
        restore=true
        offAt=null
        firstPeer=null
        since=null
    }
    fun feedLost() {
        if(testing) fail("试切时 AirSIM 监测中断")
        since=null
    }
    fun peer(t:Long):Boolean {
        val start=offAt ?: return true
        // An in-flight reply or delayed log record must not confirm the switch.
        if(t-start<DRAIN_MS) return false
        val initial=firstPeer
        if(t-start >= (if(initial==null) FIRST_MS else CONFIRM_MS)) {
            fail("试切确认超时")
            return false
        }
        if(initial==null) firstPeer=t
        else if(t-initial>=MIN_PAIR_MS) {
            offAt=null
            firstPeer=null
            succeededAt=t
        }
        return true
    }
    fun decide(p:LinkPolicy,now:Long,base:Choice):Choice {
        if(p.ap==ON) {
            if(testing) { offAt=null;firstPeer=null }
            restore=false
            succeededAt=null
        }
        if(p.flight || p.wifi==null) { since=null;return base }
        offAt?.let { start ->
            val due=start+if(firstPeer==null) FIRST_MS else CONFIRM_MS
            when {
                !valid || p.wifi!=true -> fail("试切时 Wi-Fi 不可用")
                !p.watching -> fail("活动来源不可用")
                now>=due -> fail(if(firstPeer==null) "未收到新的 VoWLAN 活动" else "VoWLAN 未持续恢复")
                else -> return Choice(null,
                    if(firstPeer==null) "热点已暂关，等待新的 VoWLAN 活动" else "已收到新活动，等待第二次确认",due)
            }
        }
        if(restore) {
            if(p.wifi==false && base.request==null) return base
            return Choice(true,"$reason，恢复热点")
        }
        if(p.wifi!=true || p.ap!=ON || !p.watching || p.clients!=1) {
            since=null
            if(p.ap==OFF && succeededAt!=null && base.request==null && valid &&
                now-succeededAt!!<LOST_MS && p.last!=null)
                return base.copy(message="热点关闭后 VoWLAN 已恢复")
            if(p.ap==ON && base.request==false && !valid)
                return Choice(null,"外部 Wi-Fi 尚未验证，保留热点")
            return base
        }
        if(!valid) { since=null; return Choice(null,"外部 Wi-Fi 尚未验证，保留热点") }
        val first=since ?: now.also { since=it }
        if(tries>=2) return Choice(null,"本次联网已试切两次，保留热点")
        if(now<cooldownUntil) return Choice(null,"试切冷却中，保留热点",cooldownUntil)
        if(now-first<PREPARE_MS) return Choice(null,"外部 Wi-Fi 已验证，等待稳定 20 秒",first+PREPARE_MS)
        val peer=p.last
        if(peer==null || peer<first || now-peer !in 0..25000L)
            return Choice(null,"等待近期 VoWLAN 活动，暂不试切")
        return Choice(false,"尝试让 iPhone 加入外部 Wi-Fi",peer+25001L,true)
    }
}
