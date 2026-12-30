package fr.deckandroid.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.widget.RemoteViews
import kotlin.math.min
import kotlin.math.roundToInt

/** Home-screen radial menu. RemoteViews cannot intercept arbitrary touch coordinates,
 * so the seven accessible, non-overlapping tap targets sit over the matching sectors.
 * The actual gesture-controlled wheel remains in DriveWheelActivity. */
internal object DriveWheelWidget {
    private data class Cell(val sector:DriveSector,val root:Int,val glyph:Int,val label:Int)
    private val cells=listOf(
        Cell(DriveSector.GPS,R.id.drive_gps,R.id.drive_gps_glyph,R.id.drive_gps_label),
        Cell(DriveSector.VEHICLES,R.id.drive_vehicles,R.id.drive_vehicles_glyph,R.id.drive_vehicles_label),
        Cell(DriveSector.PARKING,R.id.drive_parking,R.id.drive_parking_glyph,R.id.drive_parking_label),
        Cell(DriveSector.FIND,R.id.drive_find,R.id.drive_find_glyph,R.id.drive_find_label),
        Cell(DriveSector.NETWORKS,R.id.drive_networks,R.id.drive_networks_glyph,R.id.drive_networks_label),
        Cell(DriveSector.SERVICES,R.id.drive_services,R.id.drive_services_glyph,R.id.drive_services_label)
    )
    fun intent(context:Context,id:Int,sector:DriveSector?):Intent =
        Intent(context,DriveWheelActivity::class.java).setData(Uri.parse("coccinelle://drive-wheel/$id/${sector?.key ?: "home"}"))
            .putExtra(DriveWheelActivity.EXTRA_SECTOR,sector?.key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    private fun pending(context:Context,id:Int,sector:DriveSector?) =
        PendingIntent.getActivity(context,id,intent(context,id,sector),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    internal fun diameter(width:Float,height:Float):Float {
        if(!width.isFinite()||!height.isFinite()||min(width,height)<=0f)return 156f
        return (min(width,height)-4f).coerceIn(48f,420f)
    }
    private fun sizeFromOptions(context:Context,options:Bundle):SizeF {
        val portrait=context.resources.configuration.orientation!=Configuration.ORIENTATION_LANDSCAPE
        val w=options.getInt(if(portrait)AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,160)
        val h=options.getInt(if(portrait)AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,160)
        return SizeF(w.takeIf{it>0}?.toFloat()?:160f,h.takeIf{it>0}?.toFloat()?:160f)
    }
    internal fun viewsForSize(context:Context,id:Int,width:Float,height:Float):RemoteViews {
        val size=diameter(width,height)
        val icon=(size*.118f).coerceIn(16f,38f)
        val text=(size*.058f).coerceIn(8f,16f)
        val density=context.resources.displayMetrics.density
        val halfPad=(size*.04f*density).roundToInt()
        return RemoteViews(context.packageName,R.layout.drive_wheel_widget).apply {
            if(Build.VERSION.SDK_INT>=31){
                setViewLayoutWidth(R.id.drive_widget_disc,size,TypedValue.COMPLEX_UNIT_DIP)
                setViewLayoutHeight(R.id.drive_widget_disc,size,TypedValue.COMPLEX_UNIT_DIP)
                val mascot=(size*.155f).coerceIn(20f,50f)
                setViewLayoutWidth(R.id.drive_widget_mascot,mascot,TypedValue.COMPLEX_UNIT_DIP)
                setViewLayoutHeight(R.id.drive_widget_mascot,mascot,TypedValue.COMPLEX_UNIT_DIP)
                setTextViewTextSize(R.id.drive_widget_center_label,TypedValue.COMPLEX_UNIT_SP,(text*.89f).coerceAtLeast(8f))
            }
            for(cell in cells){
                setContentDescription(cell.root,"Ouvrir ${cell.sector.label}")
                setOnClickPendingIntent(cell.root,pending(context,id,cell.sector))
                if(Build.VERSION.SDK_INT>=31){
                    setViewLayoutWidth(cell.glyph,icon,TypedValue.COMPLEX_UNIT_DIP)
                    setViewLayoutHeight(cell.glyph,icon,TypedValue.COMPLEX_UNIT_DIP)
                    setTextViewTextSize(cell.label,TypedValue.COMPLEX_UNIT_SP,text)
                    if(cell.sector==DriveSector.NETWORKS||cell.sector==DriveSector.SERVICES)setViewPadding(cell.root,halfPad,0,0,0)
                    if(cell.sector==DriveSector.VEHICLES||cell.sector==DriveSector.PARKING)setViewPadding(cell.root,0,0,halfPad,0)
                }
            }
            setContentDescription(R.id.drive_widget_center,"Ouvrir la roue de mobilité Coccinelle")
            setOnClickPendingIntent(R.id.drive_widget_center,pending(context,id,null))
        }
    }
    fun views(context:Context,id:Int,options:Bundle=AppWidgetManager.getInstance(context).getAppWidgetOptions(id)):RemoteViews {
        if(Build.VERSION.SDK_INT>=31){
            @Suppress("DEPRECATION")
            val sizes=options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty()
                .filter{it.width.isFinite()&&it.height.isFinite()&&it.width>0&&it.height>0}.distinct().take(12)
            if(sizes.isNotEmpty()){
                val layouts=sizes.associateWith{viewsForSize(context,id,it.width,it.height)}
                return RemoteViews(layouts)
            }
        }
        val size=sizeFromOptions(context,options)
        return viewsForSize(context,id,size.width,size.height)
    }
    fun refresh(context:Context) {
        val manager=AppWidgetManager.getInstance(context)
        val ids=manager.getAppWidgetIds(ComponentName(context,DriveWheelWidgetReceiver::class.java))
        ids.forEach{manager.updateAppWidget(it,views(context,it,manager.getAppWidgetOptions(it)))}
    }
}
class DriveWheelWidgetReceiver:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        ids.forEach{manager.updateAppWidget(it,DriveWheelWidget.views(context,it,manager.getAppWidgetOptions(it)))}
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,newOptions:Bundle){
        manager.updateAppWidget(id,DriveWheelWidget.views(context,id,newOptions))
    }
    override fun onReceive(context:Context,intent:Intent){
        super.onReceive(context,intent)
        if(intent.action in setOf(Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_CONFIGURATION_CHANGED))DriveWheelWidget.refresh(context)
    }
}
