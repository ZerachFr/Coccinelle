package fr.deckandroid.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews

internal object DriveWheelWidget {
    private data class Cell(val sector:DriveSector,val root:Int,val left:Int,val right:Int,val glyph:Int)
    private val cells=listOf(
        Cell(DriveSector.GPS,R.id.drive_gps,R.id.drive_gps_icon1,R.id.drive_gps_icon2,R.id.drive_gps_glyph),
        Cell(DriveSector.VEHICLES,R.id.drive_vehicles,R.id.drive_vehicles_icon1,R.id.drive_vehicles_icon2,R.id.drive_vehicles_glyph),
        Cell(DriveSector.PARKING,R.id.drive_parking,R.id.drive_parking_icon1,R.id.drive_parking_icon2,R.id.drive_parking_glyph),
        Cell(DriveSector.FIND,R.id.drive_find,R.id.drive_find_icon1,R.id.drive_find_icon2,R.id.drive_find_glyph),
        Cell(DriveSector.NETWORKS,R.id.drive_networks,R.id.drive_networks_icon1,R.id.drive_networks_icon2,R.id.drive_networks_glyph),
        Cell(DriveSector.SERVICES,R.id.drive_services,R.id.drive_services_icon1,R.id.drive_services_icon2,R.id.drive_services_glyph)
    )
    fun intent(context:Context,id:Int,sector:DriveSector?):Intent =
        Intent(context,DriveWheelActivity::class.java).setData(Uri.parse("coccinelle://drive-wheel/$id/${sector?.key ?: "home"}"))
            .putExtra(DriveWheelActivity.EXTRA_SECTOR,sector?.key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    private fun pending(context:Context,id:Int,sector:DriveSector?) =
        PendingIntent.getActivity(context,id,intent(context,id,sector),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun views(context:Context,id:Int):RemoteViews {
        val apps=DriveWheelApps(context)
        return RemoteViews(context.packageName,R.layout.drive_wheel_widget).apply {
            for(cell in cells){
                setContentDescription(cell.root,"Ouvrir ${cell.sector.label}")
                setOnClickPendingIntent(cell.root,pending(context,id,cell.sector))
                val icons=apps.entries(cell.sector).asSequence().mapNotNull{apps.resolve(it)}.distinctBy{it.component}
                    .mapNotNull{apps.bitmap(it)}.take(2).toList()
                for((n,view) in listOf(cell.left,cell.right).withIndex()){
                    val bitmap=icons.getOrNull(n)
                    setViewVisibility(view,if(bitmap==null)View.GONE else View.VISIBLE)
                    if(bitmap!=null)setImageViewBitmap(view,bitmap)
                }
                setViewVisibility(cell.glyph,if(icons.isEmpty())View.VISIBLE else View.GONE)
                if(icons.isEmpty())setImageViewBitmap(cell.glyph,DriveSectorGlyph.bitmap(context,cell.sector))
            }
            setContentDescription(R.id.drive_widget_center,"Ouvrir la roue de mobilité Coccinelle")
            setOnClickPendingIntent(R.id.drive_widget_center,pending(context,id,null))
        }
    }
    fun refresh(context:Context) {
        val manager=AppWidgetManager.getInstance(context)
        val ids=manager.getAppWidgetIds(ComponentName(context,DriveWheelWidgetReceiver::class.java))
        ids.forEach{manager.updateAppWidget(it,views(context,it))}
    }
}

class DriveWheelWidgetReceiver:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        ids.forEach{manager.updateAppWidget(it,DriveWheelWidget.views(context,it))}
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,newOptions:Bundle){
        manager.updateAppWidget(id,DriveWheelWidget.views(context,id))
    }
    override fun onReceive(context:Context,intent:Intent){
        super.onReceive(context,intent)
        if(intent.action in setOf(Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_CONFIGURATION_CHANGED))DriveWheelWidget.refresh(context)
    }
}
