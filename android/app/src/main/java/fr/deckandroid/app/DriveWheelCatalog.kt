package fr.deckandroid.app

import kotlin.math.*

internal enum class DriveSector(val key: String, val label: String, val shortLabel: String, val glyph: String) {
    GPS("gps","GPS","GPS","⌖"),
    VEHICLES("vehicles","Véhicules","Véhicules","▣"),
    PARKING("parking","Stationnement","Parking","P"),
    FIND("find","Trouver une borne","Bornes","⌕"),
    NETWORKS("networks","Réseaux de recharge","Recharge","⚡︎"),
    SERVICES("services","Autres raccourcis","Autres","✦");
    companion object { fun fromKey(key: String?) = entries.firstOrNull { it.key == key } }
}

internal data class DriveEntry(val id: String, val label: String, val sector: DriveSector, val officialPackage: String = "", val custom: Boolean = false)

/** Package identifiers verified against the corresponding official Google Play listings.
 * A missing official app never resolves by a similar name; the user may explicitly associate
 * another installed launcher component. No network lookups are performed on the device. */
internal object DriveWheelCatalog {
    private fun e(id: String, name: String, sector: DriveSector, pkg: String) = DriveEntry(id,name,sector,pkg)
    val entries = listOf(
        e("maps","Google Maps",DriveSector.GPS,"com.google.android.apps.maps"),
        e("waze","Waze",DriveSector.GPS,"com.waze"),
        e("abrp","ABRP",DriveSector.GPS,"com.iternio.abrpapp"),
        e("hyundai","myHyundai",DriveSector.VEHICLES,"com.hyundai.oneapp.eu"),
        e("kia","Kia",DriveSector.VEHICLES,"com.kia.oneapp.eu"),
        e("easypark","EasyPark",DriveSector.PARKING,"net.easypark.android"),
        e("paybyphone","PayByPhone",DriveSector.PARKING,"com.paybyphone"),
        e("prestopark","PrestoPark",DriveSector.PARKING,"com.iemgroup.v2.prestopark"),
        e("indigo","Indigo Neo",DriveSector.PARKING,"com.opngo.live"),
        e("chargeprice","Chargeprice",DriveSector.FIND,"fr.chargeprice.app"),
        e("chargemap","Chargemap",DriveSector.FIND,"com.chargemap_beta.android"),
        e("roole","Roole Map",DriveSector.FIND,"com.roole.roolemap"),
        e("electromaps","Electromaps",DriveSector.FIND,"com.enredats.electromaps"),
        e("electra","Electra",DriveSector.NETWORKS,"com.electra.app"),
        e("atlante","myAtlante",DriveSector.NETWORKS,"com.atlante.charging"),
        e("ionity","IONITY",DriveSector.NETWORKS,"com.cleevio.ionity.android.app"),
        e("vianeo","ENGIE Vianeo",DriveSector.NETWORKS,"com.engie.vianeo"),
        e("electroverse","Electroverse",DriveSector.NETWORKS,"energy.octopus.electricjuice.android"),
        e("zunder","Zunder",DriveSector.NETWORKS,"es.easycharger.app"),
        e("fastned","Fastned",DriveSector.NETWORKS,"nl.fastned.my"),
        e("total","Charge+ TotalEnergies",DriveSector.NETWORKS,"com.totalenergies.chargeplus"),
        e("izivia","IZIVIA",DriveSector.NETWORKS,"com.izivia.izivia"),
        e("eleclerc","Charge E-Lec",DriveSector.NETWORKS,"leclerc.siplec.charge_e_lec"),
        e("evzen","EVzen Charge",DriveSector.NETWORKS,"com.evzen.app"),
        e("ulys","Ulys",DriveSector.PARKING,"com.sii.asf"),
        e("macif","Macif",DriveSector.VEHICLES,"com.macif.mobile.application.android"),
        e("andcharge","&Charge",DriveSector.FIND,"com.andcharge"),
        e("tesla","Tesla",DriveSector.NETWORKS,"com.teslamotors.tesla"),
        e("lidl","Lidl Plus",DriveSector.NETWORKS,"com.lidl.eci.lidlplus")
    )
    fun page(entries: List<DriveEntry>, index: Int): List<DriveEntry> = entries.drop(index.coerceAtLeast(0)*5).take(5)
    fun pageCount(entries: List<DriveEntry>) = max(1,(entries.size+4)/5)
}

internal data class WheelPoint(val x: Float,val y: Float)
internal data class WheelRect(val x: Float,val y: Float,val width: Float,val height: Float)
internal data class WheelPlacement(val center: WheelPoint,val outer: Float,val inner: Float,val rects: List<WheelRect>)

/** One annulus for drawing and hit testing. The center, outside and narrow radial gaps
 * are intentionally neutral; switching across one resets the dwell timer. */
internal object DriveWheelGeometry {
    const val HOLD_MS = 700L
    const val HALF_GAP = 1.8f
    fun place(width: Float,height: Float,count: Int,density:Float): WheelPlacement? {
        if(count !in 1..6 || density<=0f)return null
        val outer=min(width,height)/2f-5f*density
        if(outer<105f*density)return null
        val inner=max(38f*density,outer*.33f)
        val r=(inner+outer)*.5f
        val tileW=min(94f*density,2*r*sin(Math.PI/count).toFloat()*.85f).let { if(count==1)94f*density else it }
        val tileH=min(65f*density,(outer-inner)*.78f)
        val center=WheelPoint(width/2f,height/2f)
        if(tileW<48f*density || tileH<43f*density)return null
        val rects=(0 until count).map { i ->
            val theta=-Math.PI/2 + i*(2*Math.PI/count)
            WheelRect(center.x+(r*cos(theta)).toFloat()-tileW/2f,center.y+(r*sin(theta)).toFloat()-tileH/2f,tileW,tileH)
        }
        return WheelPlacement(center,outer,inner,rects)
    }
    fun isCenter(p:WheelPlacement,x:Float,y:Float):Boolean = hypot(x-p.center.x,y-p.center.y)<p.inner
    fun hit(p:WheelPlacement,x:Float,y:Float):Int? {
        val dx=x-p.center.x;val dy=y-p.center.y;val radius=hypot(dx,dy)
        val count=p.rects.size
        if(count<1||radius<p.inner||radius>p.outer)return null
        val angle=(Math.toDegrees(atan2(dy.toDouble(),dx.toDouble()))+450.0)%360.0
        val step=360.0/count
        val i=(angle/step).roundToInt()%count
        val delta=abs(((angle-i*step+540.0)%360.0)-180.0)
        return i.takeIf { delta<step/2-HALF_GAP }
    }
}
