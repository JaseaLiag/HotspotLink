package liang.hotspot.link

import java.net.Inet4Address
import java.net.InetAddress
import java.util.Locale

// Read only for a completed handoff. Require both states on the same
// interface, address family, app uid and default control port.
object RouteEvidence {
    private const val CONTROL_PORT=7592
    private val columns=Regex("\\s+")
    fun localKeys(addrs:List<InetAddress>):Set<String> {
        val result=mutableSetOf<String>()
        val port=String.format(Locale.US,"%04X",CONTROL_PORT)
        for(a in addrs) {
            if(a !is Inet4Address || a.isLoopbackAddress || a.isAnyLocalAddress ||
                a.isMulticastAddress || a.isLinkLocalAddress) continue
            val ip=a.address.reversedArray().joinToString("") { String.format(Locale.US,"%02X",it.toInt() and 255) }
            result.add("$ip:$port")
            result.add("0000000000000000FFFF0000$ip:$port")
        }
        return result
    }
    fun matches(rows:Sequence<String>,uid:Int,keys:Set<String>):Boolean {
        if(uid<10000 || keys.isEmpty()) return false
        val states=mutableMapOf<String,Int>()
        for(row in rows) {
            val f=row.trim().split(columns,limit=9)
            if(f.size<8 || f[7].toIntOrNull()!=uid || f[1] !in keys) continue
            val bit=when(f[3]) { "0A"->1; "01"->2; else->continue }
            val seen=(states[f[1]] ?: 0) or bit
            if(seen==3) return true
            states[f[1]]=seen
        }
        return false
    }
}
