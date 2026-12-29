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
internal data class WheelRect(val x: Float,val y: Float,val width: Float,val height: Float) {
    fun contains(px: Float, py: Float) = px >= x && px < x+width && py >= y && py < y+height
}
internal data class WheelPlacement(val center: WheelPoint,val radius: Float,val rects: List<WheelRect>)

/** Pure geometry shared by wheel visuals and hit testing. Targets never overlap by design.
 * A centered, untouched, outside, or ambiguous release is a cancel, never an app launch. */
internal object DriveWheelGeometry {
    const val HOLD_MS = 2000L
    fun place(width: Float,height: Float,count: Int,tileWidth:Float,tileHeight:Float,maxRadius:Float,requestedX:Float=width/2,requestedY:Float=height/2): WheelPlacement? {
        if (count !in 1..6 || min(width,height)<=0 || tileWidth<=0 || tileHeight<=0) return null
        val radius = minOf(maxRadius,width/2-tileWidth/2-2,height/2-tileHeight/2-2)
        if (radius < maxOf(tileWidth,tileHeight)*0.82f) return null
        val marginX=radius+tileWidth/2+2;val marginY=radius+tileHeight/2+2
        val center=WheelPoint(requestedX.coerceIn(marginX,width-marginX),requestedY.coerceIn(marginY,height-marginY))
        val rects=(0 until count).map { i ->
            val theta=-Math.PI/2 + i*(2*Math.PI/count)
            WheelRect(center.x+(radius*cos(theta)).toFloat()-tileWidth/2,center.y+(radius*sin(theta)).toFloat()-tileHeight/2,tileWidth,tileHeight)
        }
        // At compact sizes rectangular labels may overlap. Fall back to the tappable menu.
        if (rects.indices.any { a -> ((a+1) until rects.size).any{ b ->
                val x=rects[a];val y=rects[b]; x.x < y.x+y.width && y.x < x.x+x.width && x.y < y.y+y.height && y.y < x.y+x.height
            } }) return null
        return WheelPlacement(center,radius,rects)
    }
    /** Direction is locked only while the pointer remains outside the center dead zone.
     * A narrow angular gap prevents accidental selection when crossing sector boundaries. */
    fun direction(placement:WheelPlacement,x:Float,y:Float,count:Int,dead:Float):Int? {
        val dx=x-placement.center.x; val dy=y-placement.center.y
        if(count<1 || hypot(dx,dy)<dead)return null
        val angle=(Math.toDegrees(atan2(dy.toDouble(),dx.toDouble()))+450.0)%360.0
        val step=360.0/count
        val index=(angle/step).roundToInt()%count
        val delta=abs(((angle-index*step+540.0)%360.0)-180.0)
        return if(delta<=step/2-3)index else null
    }
    fun hit(placement: WheelPlacement, x:Float,y:Float, moved:Boolean,deadRadius:Float): Int? {
        if (!moved || hypot(x-placement.center.x,y-placement.center.y) <= deadRadius) return null
        return placement.rects.indices.filter{placement.rects[it].contains(x,y)}.singleOrNull()
    }
}
