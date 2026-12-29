package liang.hotspot.link

import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService

val Context.runMode get()=RunMode.read(prefs.getString("runMode",null))
const val GET_CONTROL_UID=6
const val CHECK_WIFI_ROUTE=7

// libsu starts this in the APK's separate root process. No exported service,
// network listener or IPC for arbitrary commands.
class RootControl:RootService() {
    private var control:Bridge?=null
    override fun onBind(intent:Intent):IBinder {
        check(android.os.Process.myUid()==0)
        return control ?: Bridge(this).also { control=it }
    }
    override fun onDestroy() {
        control?.shutdown()
        control=null
        super.onDestroy()
    }
}

fun IBinder.controlValue(code:Int):Int {
    require(code==GET_CONTROL_UID || code==CHECK_WIFI_ROUTE)
    val request=Parcel.obtain()
    val result=Parcel.obtain()
    try {
        request.writeInterfaceToken(BRIDGE_DESCRIPTOR)
        check(transact(code,request,result,0))
        result.readException()
        return result.readInt()
    } finally { request.recycle(); result.recycle() }
}

// Keep slow authorization and teardown off the Android main thread. Serialize
// release with the next session so switching to Shizuku leaves no cached su shell.
object RootShell {
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor()
    fun acquire(result:(Boolean)->Unit) {
        worker.execute {
            val ok=runCatching { Shell.getShell().isRoot }.getOrDefault(false)
            result(ok)
        }
    }
    fun release() {
        worker.execute { runCatching { Shell.getCachedShell()?.close() } }
    }
}
