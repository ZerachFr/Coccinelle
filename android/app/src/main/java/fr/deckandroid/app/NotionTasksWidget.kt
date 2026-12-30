package fr.deckandroid.app

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.Toast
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

class NotionTasksWidgetReceiver:AppWidgetProvider(){
    override fun onEnabled(c:Context){NotionTasksWidget.update(c);NotionTasksWidget.schedule(c)}
    override fun onUpdate(c:Context,m:AppWidgetManager,ids:IntArray){NotionTasksWidget.update(c);NotionTasksWidget.schedule(c)}
    override fun onAppWidgetOptionsChanged(c:Context,m:AppWidgetManager,id:Int,options:Bundle){NotionTasksWidget.update(c)}
    override fun onDisabled(c:Context){NotionTasksWidget.stop(c)}
    override fun onReceive(c:Context,i:Intent){
        if(i.action==NotionTasksWidget.REFRESH){
            if(TaskVault.connection(c)==null)Toast.makeText(c,"Ouvre la loupe pour connecter Notion.",Toast.LENGTH_SHORT).show()
            else {NotionTasksWidget.request(c);Toast.makeText(c,"Actualisation demandée.",Toast.LENGTH_SHORT).show()}
            return
        }
        super.onReceive(c,i)
        if(i.action==Intent.ACTION_MY_PACKAGE_REPLACED){NotionTasksWidget.update(c);NotionTasksWidget.schedule(c)}
    }
}
internal object NotionTasksWidget {
    const val REFRESH="fr.deckandroid.app.NOTION_TASKS_REFRESH"
    const val OPEN="fr.deckandroid.app.NOTION_TASK_OPEN"
    private const val PERIOD="coccinelle.notion.tasks.periodic"
    private const val ONCE="coccinelle.notion.tasks.once"
    private fun ids(c:Context)=AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,NotionTasksWidgetReceiver::class.java))
    fun hasWidgets(c:Context)=ids(c).isNotEmpty()
    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun schedule(c:Context){
        if(!hasWidgets(c)||TaskVault.connection(c)==null)return
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(PERIOD,ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(NotionTasksWorker::class.java,30,TimeUnit.MINUTES).setConstraints(constraints()).build())
        if(System.currentTimeMillis()-TaskVault.snapshot(c).checked>30*60*1000)request(c)
    }
    fun request(c:Context){
        if(!hasWidgets(c)||TaskVault.connection(c)==null)return
        WorkManager.getInstance(c).enqueueUniqueWork(ONCE,ExistingWorkPolicy.KEEP,OneTimeWorkRequest.Builder(NotionTasksWorker::class.java).setConstraints(constraints()).build())
    }
    fun stop(c:Context){WorkManager.getInstance(c).cancelUniqueWork(PERIOD);WorkManager.getInstance(c).cancelUniqueWork(ONCE)}
    fun row(c:Context,t:NotionTask)=RemoteViews(c.packageName,R.layout.notion_tasks_row).apply{
        setTextViewText(R.id.notion_task_title,t.title)
        setContentDescription(R.id.notion_task_title,t.title+". Ouvrir dans Notion.")
        setOnClickFillInIntent(R.id.notion_task_title,Intent().putExtra("task_id",t.id))
    }
    fun header(s:TaskSnapshot,connected:Boolean,now:Long=System.currentTimeMillis()):String=when{
        !connected->"Tâches · Notion"
        s.checked==0L->"Tâches · en attente"
        s.error.isNotEmpty()||now-s.checked>60*60*1000->"Tâches · "+s.count+" · à actualiser"
        else->"Tâches · "+(if(s.limited) "≥" else "")+s.count+(if(s.direct)" · ToDo" else "")
    }
    fun views(c:Context,id:Int,s:TaskSnapshot=TaskVault.snapshot(c),connected:Boolean=TaskVault.connection(c)!=null):RemoteViews{
        val v=RemoteViews(c.packageName,R.layout.notion_tasks_widget)
        val rows=if(connected)s.rows else emptyList()
        val stale=s.error.isNotEmpty()||(s.checked>0&&System.currentTimeMillis()-s.checked>60*60*1000)
        val count=when{
            !connected->"Tâches Notion"
            s.checked==0L->"Tâches Notion"
            stale->"Tâches · à actualiser"
            else->(if(s.limited)"≥ " else "")+s.count+(if(s.count==1)" tâche à faire" else " tâches à faire")
        }
        v.setTextViewText(R.id.notion_tasks_header,count)
        val open=PendingIntent.getActivity(c,id,Intent(c,NotionTasksActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .setData(Uri.parse("coccinelle://notion/tasks/"+id)),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val create=PendingIntent.getActivity(c,id,Intent(c,NotionTasksActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .setData(Uri.parse("coccinelle://notion/new/"+id)).putExtra("mode","new"),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        v.setOnClickPendingIntent(R.id.notion_tasks_add,create)
        v.setOnClickPendingIntent(R.id.notion_tasks_card,open)
        v.setOnClickPendingIntent(R.id.notion_tasks_icon,open)
        v.setOnClickPendingIntent(R.id.notion_tasks_static,open)
        v.setOnClickPendingIntent(R.id.notion_tasks_header,open)
        v.removeAllViews(R.id.notion_tasks_flipper)
        if(rows.size>1){
            v.setViewVisibility(R.id.notion_tasks_static_card,android.view.View.GONE)
            v.setViewVisibility(R.id.notion_tasks_flipper,android.view.View.VISIBLE)
            rows.forEach{task->
                val slide=RemoteViews(c.packageName,R.layout.notion_tasks_slide)
                slide.setTextViewText(R.id.notion_task_slide_title,task.title)
                slide.setTextViewText(R.id.notion_task_slide_header,count)
                TaskIcons.bitmap(task)?.let{slide.setImageViewBitmap(R.id.notion_task_slide_icon,it)}
                slide.setOnClickPendingIntent(R.id.notion_task_slide_icon,open)
                slide.setOnClickPendingIntent(R.id.notion_task_slide_card,open)
                slide.setOnClickPendingIntent(R.id.notion_task_slide_header,open)
                slide.setOnClickPendingIntent(R.id.notion_task_slide_title,open)
                slide.setContentDescription(R.id.notion_task_slide_title,task.title+". Voir toutes les tâches.")
                v.addView(R.id.notion_tasks_flipper,slide)
            }
            v.setDisplayedChild(R.id.notion_tasks_flipper,0)
        }else{
            v.setViewVisibility(R.id.notion_tasks_flipper,android.view.View.GONE)
            v.setViewVisibility(R.id.notion_tasks_static_card,android.view.View.VISIBLE)
            v.setOnClickPendingIntent(R.id.notion_tasks_static_card,open)
            TaskIcons.bitmap(rows.firstOrNull())?.let{v.setImageViewBitmap(R.id.notion_tasks_icon,it)}
            v.setTextViewText(R.id.notion_tasks_static,rows.firstOrNull()?.title?:when{
                !connected->"Connecter Notion"
                s.error.isNotEmpty()->"Actualisation impossible"
                s.checked==0L->"Actualisation en cours"
                else->"Rien à faire pour l’instant"
            })
        }
        return v
    }
    fun update(c:Context){
        val m=AppWidgetManager.getInstance(c);val s=TaskVault.snapshot(c);val connected=TaskVault.connection(c)!=null
        ids(c).forEach{id->runCatching{m.updateAppWidget(id,views(c,id,s,connected))}}
    }
    fun open(c:Context,t:NotionTask){
        runCatching{c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(t.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))}
            .onFailure{Toast.makeText(c,"Impossible d’ouvrir Notion.",Toast.LENGTH_SHORT).show()}
    }
}
class NotionTasksRowsService:RemoteViewsService(){
    override fun onGetViewFactory(intent:Intent)=object:RemoteViewsFactory{
        private var items=emptyList<NotionTask>()
        override fun onCreate(){onDataSetChanged()}
        override fun onDataSetChanged(){items=if(TaskVault.connection(applicationContext)!=null)TaskVault.snapshot(applicationContext).rows else emptyList()}
        override fun onDestroy(){items=emptyList()}
        override fun getCount()=items.size
        override fun getViewAt(position:Int)=items.getOrNull(position)?.let{NotionTasksWidget.row(applicationContext,it)}
        override fun getLoadingView():RemoteViews?=null
        override fun getViewTypeCount()=1
        override fun getItemId(position:Int)=items.getOrNull(position)?.id?.hashCode()?.toLong()?:position.toLong()
        override fun hasStableIds()=true
    }
}
class NotionTaskOpenActivity:Activity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        if(intent.action==NotionTasksWidget.OPEN&&TaskVault.connection(this)!=null){
            val id=intent.getStringExtra("task_id")
            TaskVault.snapshot(this).rows.firstOrNull{it.id==id}?.let{NotionTasksWidget.open(this,it)}
        }
        finish()
    }
}
class NotionTasksWorker(c:Context,p:WorkerParameters):Worker(c,p){
    override fun doWork():Result{
        val c=applicationContext
        if(!NotionTasksWidget.hasWidgets(c))return Result.success()
        val connection=TaskVault.connection(c)?:return Result.success()
        val previous=TaskVault.snapshot(c)
        try{
            val next=TaskApi(connection).today{isStopped||!NotionTasksWidget.hasWidgets(c)||TaskVault.connection(c)?.revision!=connection.revision}
            if(!isStopped)TaskVault.update(c,connection.revision,next)
        }catch(e:Exception){
            if(!isStopped)TaskVault.update(c,connection.revision,previous.copy(error=TaskApi.message(e)))
        }
        NotionTasksWidget.update(c)
        return Result.success()
    }
}
