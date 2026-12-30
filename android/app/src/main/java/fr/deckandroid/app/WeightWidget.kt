package fr.deckandroid.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

class WeightWidgetReceiver:AppWidgetProvider(){
    override fun onEnabled(c:Context){WeightWidget.update(c);WeightWidget.schedule(c)}
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray){WeightWidget.update(c);WeightWidget.schedule(c)}
    override fun onAppWidgetOptionsChanged(c:Context,m:AppWidgetManager,id:Int,options:Bundle){WeightWidget.update(c)}
    override fun onDisabled(c:Context){WeightWidget.stop(c)}
    override fun onReceive(c:Context,i:Intent){
        super.onReceive(c,i)
        if(i.action==Intent.ACTION_MY_PACKAGE_REPLACED){WeightWidget.update(c);WeightWidget.schedule(c)}
    }
}
internal object WeightWidget{
    private const val PERIOD="coccinelle.notion.weight.periodic"
    private const val ONCE="coccinelle.notion.weight.once"
    private fun ids(c:Context)=AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,WeightWidgetReceiver::class.java))
    fun hasWidgets(c:Context)=ids(c).isNotEmpty()
    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun schedule(c:Context){
        if(!hasWidgets(c)||WeightVault.connection(c)==null)return
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(PERIOD,ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(WeightWorker::class.java,30,TimeUnit.MINUTES).setConstraints(constraints()).build())
        if(System.currentTimeMillis()-WeightVault.snapshot(c).checked>30*60*1000)request(c)
    }
    fun request(c:Context){
        if(!hasWidgets(c)||WeightVault.connection(c)==null)return
        WorkManager.getInstance(c).enqueueUniqueWork(ONCE,ExistingWorkPolicy.KEEP,OneTimeWorkRequest.Builder(WeightWorker::class.java).setConstraints(constraints()).build())
    }
    fun stop(c:Context){WorkManager.getInstance(c).cancelUniqueWork(PERIOD);WorkManager.getInstance(c).cancelUniqueWork(ONCE)}
    fun views(c:Context,id:Int,s:WeightSnapshot=WeightVault.snapshot(c),connected:Boolean=WeightVault.connection(c)!=null):RemoteViews{
        val v=RemoteViews(c.packageName,R.layout.weight_widget)
        val latest=if(connected)s.latest else null
        v.setTextViewText(R.id.weight_value,latest?.let{WeightFormat.display(it.tenths)+" kg"}?:if(connected)"— kg" else "Connecter Notion")
        v.setTextViewText(R.id.weight_header,when{
            !connected->"SUIVI DU POIDS"
            s.pending->"Vérifier dans Notion"
            s.error.isNotBlank()->"Dernière mesure · à actualiser"
            latest!=null->"Poids · "+WeightFormat.dateLabel(latest.date)
            s.checked>0->"Aucune mesure"
            else->"Actualisation…"
        })
        val open=PendingIntent.getActivity(c,id,Intent(c,WeightActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .setData(Uri.parse("coccinelle://notion/weight/"+id)),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        for(view in listOf(R.id.weight_card,R.id.weight_plus,R.id.weight_value,R.id.weight_header,R.id.weight_icon))v.setOnClickPendingIntent(view,open)
        return v
    }
    fun update(c:Context){
        val m=AppWidgetManager.getInstance(c);val snapshot=WeightVault.snapshot(c);val connected=WeightVault.connection(c)!=null
        ids(c).forEach{id->runCatching{m.updateAppWidget(id,views(c,id,snapshot,connected))}}
    }
}
class WeightWorker(c:Context,p:WorkerParameters):Worker(c,p){
    override fun doWork():Result{
        val c=applicationContext
        if(!WeightWidget.hasWidgets(c))return Result.success()
        val conn=WeightVault.connection(c)?:return Result.success()
        val before=WeightVault.snapshot(c);if(before.pending)return Result.success()
        val started=System.currentTimeMillis()
        try{
            val result=WeightApi(conn).latest()
            if(!isStopped)WeightVault.refresh(c,conn.revision,WeightSnapshot(result,started))
        }catch(e:Exception){
            if(!isStopped)WeightVault.refresh(c,conn.revision,before.copy(error=WeightApi.message(e)))
        }
        WeightWidget.update(c)
        return Result.success()
    }
}
