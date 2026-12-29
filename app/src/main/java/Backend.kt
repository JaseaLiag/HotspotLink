package liang.hotspot.link

enum class Backend { ROOT, SHIZUKU }
enum class RunMode(val title:String) {
    AUTO("自动推荐"), ROOT("Root"), SHIZUKU("Shizuku");
    companion object {
        fun read(raw:String?)=values().firstOrNull { it.name==raw } ?: AUTO
    }
}

// Only a new session can clear a denied root request.
// A late Shizuku binder must never supersede a successful or pending root attempt.
class BackendPlan(val mode:RunMode) {
    var rootUnavailable=false;private set
    fun choose(shizukuGranted:Boolean):Backend? {
        if(mode!=RunMode.SHIZUKU && !rootUnavailable) return Backend.ROOT
        if(mode!=RunMode.ROOT && shizukuGranted) return Backend.SHIZUKU
        return null
    }
    fun rejectRoot() { rootUnavailable=true }
    fun accepts(kind:Backend,uid:Int):Boolean = when(kind) {
        Backend.ROOT -> mode!=RunMode.SHIZUKU && !rootUnavailable && uid==0
        Backend.SHIZUKU -> mode!=RunMode.ROOT && (mode==RunMode.SHIZUKU || rootUnavailable) &&
            (uid==0 || uid==2000)
    }
    fun waiting():String = when(mode) {
        RunMode.ROOT -> "Root 不可用，请检查授权后重试"
        RunMode.AUTO -> if(rootUnavailable) "Root 不可用，请启动并授权 Shizuku" else "正在申请 Root"
        RunMode.SHIZUKU -> "请启动并授权 Shizuku"
    }
}

// A refused control API differs from a policy guard or missing VoWLAN activity.
fun controlFailure(result:String)=result.startsWith("失败 ") ||
    result.startsWith("SecurityException") || result.startsWith("NoSuchMethodException") ||
    result.startsWith("IllegalAccessException") || result.startsWith("ClassNotFoundException") ||
    result.startsWith("IllegalStateException") || result.startsWith("系统错误 ")
