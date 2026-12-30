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
    private fun pageSize(entries:List<DriveEntry>) = if(entries.firstOrNull()?.sector==DriveSector.NETWORKS)13 else 5
    fun page(entries: List<DriveEntry>, index: Int): List<DriveEntry> = entries.drop(index.coerceAtLeast(0)*pageSize(entries)).take(pageSize(entries))
    fun pageCount(entries: List<DriveEntry>) = max(1,(entries.size+pageSize(entries)-1)/pageSize(entries))
}

internal data class WheelPoint(val x:Float,val y:Float)
internal data class WheelRect(val x:Float,val y:Float,val width:Float,val height:Float)
internal data class WheelWedge(val index:Int,val inner:Float,val outer:Float,val start:Float,val span:Float,val rect:WheelRect,val priority:Boolean=false,val dense:Boolean=false)
internal data class WheelPlacement(val center:WheelPoint,val outer:Float,val inner:Float,val wedges:List<WheelWedge>){
    val rects get()=wedges.map{it.rect}
}

/** Same geometry drives every pixel and touch, including both concentric rings.
 * Only visible wedge interiors are eligible; radial separators and neutral center cancel. */
internal object DriveWheelGeometry {
    const val HOLD_MS=300L
    const val HALF_GAP=1.45f
    fun place(width:Float,height:Float,count:Int,density:Float,recharge:Boolean=false,prioritizeFirst:Boolean=recharge):WheelPlacement? {
        if(count !in 1..13 || density<=0f)return null
        val outer=min(width,height)/2f-4f*density
        if(outer<105f*density)return null
        val center=WheelPoint(width/2f,height/2f)
        val dense=recharge && count>6
        if(count>6&&!dense)return null
        if(dense && outer<136f*density)return null
        val inner=if(dense)max(28f*density,outer*.185f)else max(38f*density,outer*.33f)
        val wedges=mutableListOf<WheelWedge>()
        fun add(index:Int,inside:Float,outside:Float,mid:Float,angle:Float,priority:Boolean=false){
            val r=(inside+outside)/2f
            val theta=Math.toRadians(mid.toDouble())
            val chord=2*r*sin(Math.toRadians(min(angle,180f).toDouble()/2)).toFloat()
            val tileW=min(if(dense)72f*density else 98f*density,chord*(if(dense).88f else .85f))
            val tileH=min(if(dense)58f*density else 65f*density,(outside-inside)*.90f)
            val rect=WheelRect(center.x+(r*cos(theta)).toFloat()-tileW/2f,center.y+(r*sin(theta)).toFloat()-tileH/2f,tileW,tileH)
            wedges+=WheelWedge(index,inside,outside,mid-angle/2+HALF_GAP,angle-2*HALF_GAP,rect,priority,dense)
        }
        if(dense){
            // Four inner choices, Electra first with a larger sector; remaining nine outside.
            // No app order is changed. The actual preceding list determines each index.
            val innerCount=min(4,count-4)
            val midRadius=outer*.59f
            val ringGap=2f*density
            val primaryAngle=if(innerCount==1)360f else if(prioritizeFirst)132f else 360f/innerCount
            val otherAngle=if(innerCount>1)(360f-primaryAngle)/(innerCount-1)else 0f
            add(0,inner,midRadius-ringGap/2,-90f,primaryAngle,prioritizeFirst)
            for(i in 1 until innerCount){
                add(i,inner,midRadius-ringGap/2,-90f+primaryAngle/2+otherAngle*(i-.5f),otherAngle)
            }
            val outerCount=count-innerCount
            val step=360f/outerCount
            for(i in 0 until outerCount)add(innerCount+i,midRadius+ringGap/2,outer,-90f+i*step,step)
        }else{
            val step=360f/count
            for(i in 0 until count)add(i,inner,outer,-90f+i*step,step)
        }
        if(wedges.any{it.rect.width<36f*density||it.rect.height<35f*density})return null
        return WheelPlacement(center,outer,inner,wedges)
    }
    fun isCenter(p:WheelPlacement,x:Float,y:Float)=hypot(x-p.center.x,y-p.center.y)<p.inner
    fun hit(p:WheelPlacement,x:Float,y:Float):Int?{
        val dx=x-p.center.x;val dy=y-p.center.y
        val radius=hypot(dx,dy)
        val angle=Math.toDegrees(atan2(dy.toDouble(),dx.toDouble())).toFloat()
        return p.wedges.filter{w->
            val offset=((angle-w.start)%360f+360f)%360f
            radius>=w.inner&&radius<=w.outer&&offset<w.span
        }.singleOrNull()?.index
    }
}
