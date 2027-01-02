package liang.hotspot.link

// Only these two package names are acceptable, on both sides of the binder.
enum class AirVariant(val wire:Int, val id:String, val label:String) {
    FIX(1, "com.airsim.phonecontrol.vowlan143test", "修补版"),
    OFFICIAL(2, "com.airsim.phonecontrol.standalone", "官方版");

    companion object {
        fun fromWire(code:Int)=values().firstOrNull { it.wire==code }
        fun known(packageName:String?)=values().any { it.id==packageName }
    }
}

enum class AirChoice(val label:String) {
    AUTO("自动"), FIX("修补版"), OFFICIAL("官方版");

    companion object {
        fun from(raw:String?)=values().firstOrNull { it.name==raw } ?: AUTO
    }

    fun select(available:List<AirTarget>):AirTarget? {
        fun find(variant:AirVariant)=available.singleOrNull { it.variant==variant && it.valid }
        return when(this) {
            AUTO -> find(AirVariant.FIX) ?: find(AirVariant.OFFICIAL)
            FIX -> find(AirVariant.FIX)
            OFFICIAL -> find(AirVariant.OFFICIAL)
        }
    }

    fun missing()=if(this==AUTO) "未找到已启用的 AirSIM" else "未找到已启用的 AirSIM $label"
}

data class AirTarget(val variant:AirVariant,val uid:Int,val version:String,val enabled:Boolean=true) {
    val valid get()=enabled && uid>=10000 && uid%100000>=10000
    val title get()=variant.label+" · "+version.take(45).filter { it.isLetterOrDigit() || it in ".-_" }.ifBlank { "版本未知" }
    fun matches(code:Int,expected:Int)=valid && variant.wire==code && uid==expected
}
