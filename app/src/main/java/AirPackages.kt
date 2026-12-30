package liang.hotspot.link

import android.content.Context
import android.content.pm.PackageManager

val Context.airChoice get()=AirChoice.from(prefs.getString("airChoice",null))

fun Context.airTarget(variant:AirVariant):AirTarget? = runCatching {
    val pkg=packageManager.getPackageInfo(variant.id,PackageManager.PackageInfoFlags.of(0L))
    val app=pkg.applicationInfo ?: return@runCatching null
    if(pkg.packageName!=variant.id) return@runCatching null
    AirTarget(variant,app.uid,pkg.versionName.orEmpty(),app.enabled)
}.getOrNull()

fun Context.selectedAirTarget()=airChoice.select(AirVariant.values().mapNotNull { airTarget(it) })
