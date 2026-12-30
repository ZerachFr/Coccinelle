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
import android.view.View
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
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

/** An independent widget, with no network work if none is placed. */
class EpicGamesWidgetReceiver:AppWidgetProvider() {
    override fun onEnabled(context:Context){ EpicGamesWidget.update(context);EpicGamesWidget.schedule(context) }
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){ EpicGamesWidget.update(context);EpicGamesWidget.schedule(context) }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle){ EpicGamesWidget.update(context) }
    override fun onDisabled(context:Context){ if(!EpicGamesWidget.hasWidgets(context)) EpicGamesWidget.stop(context) }
    override fun onReceive(context:Context,intent:Intent){
        if(intent.action==EpicGamesWidget.REFRESH){EpicGamesWidget.request(context,true);return}
        if(intent.action==EpicGamesWidget.ROW){EpicGamesWidget.handle(context,intent);return}
        super.onReceive(context,intent)
        if(intent.action==Intent.ACTION_MY_PACKAGE_REPLACED){EpicGamesWidget.update(context);EpicGamesWidget.schedule(context);EpicGamesWidget.request(context,false)}
    }
}
internal object EpicGamesWidget {
    internal const val REFRESH="fr.deckandroid.app.EPIC_REFRESH"
    internal const val OPEN="fr.deckandroid.app.EPIC_OPEN"
    internal const val ROW="fr.deckandroid.app.EPIC_ROW"
    internal const val KEY="epicOfferKey"
    internal const val OWN="epicManualOwned"
    private const val PERIODIC="coccinelle.epic.periodic"
    private const val ONCE="coccinelle.epic.refresh"
    private fun ids(c:Context)=AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c,EpicGamesWidgetReceiver::class.java))
    fun hasWidgets(c:Context)=ids(c).isNotEmpty()
    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun schedule(c:Context) {
        if(!hasWidgets(c))return
        runCatching {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(PERIODIC,ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequest.Builder(EpicGamesWorker::class.java,2,TimeUnit.HOURS).setConstraints(constraints()).build())
        }
        // On first placement, or after a long period without a widget, request immediately.
        val state=EpicStore.read(c)
        if(state.attempt==0L||System.currentTimeMillis()-state.attempt>=2*60*60*1000L) request(c,false)
    }
    fun stop(c:Context){runCatching { WorkManager.getInstance(c).cancelUniqueWork(PERIODIC);WorkManager.getInstance(c).cancelUniqueWork(ONCE) }}
    fun request(c:Context,manual:Boolean){
        if(!hasWidgets(c))return
        val now=System.currentTimeMillis();val state=EpicStore.read(c)
        if(state.attempt!=0L&&now>=state.attempt&&now-state.attempt<5*60*1000L){
            if(manual)Toast.makeText(c,"Actualisation récente. Patiente quelques minutes.",Toast.LENGTH_SHORT).show()
            return
        }
        if(now<state.pc.blockedUntil&&now<state.mobile.blockedUntil){
            if(manual)Toast.makeText(c,"Epic limite actuellement les consultations.",Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { WorkManager.getInstance(c).enqueueUniqueWork(ONCE,ExistingWorkPolicy.KEEP,OneTimeWorkRequest.Builder(EpicGamesWorker::class.java).setConstraints(constraints()).build()) }
        if(manual)Toast.makeText(c,"Actualisation demandée.",Toast.LENGTH_SHORT).show()
    }

    private fun adapter(c:Context,id:Int)=Intent(c,EpicGamesRowsService::class.java).apply {
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
        data=Uri.parse("coccinelle://epic/collection/$id")
    }
    private fun pending(c:Context,id:Int,kind:String)=PendingIntent.getActivity(c,id,
        Intent(c,EpicGamesOpenActivity::class.java).setAction(OPEN).setData(Uri.parse("coccinelle://epic/$kind/$id")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    // Collection taps dispatch a broadcast. Ownership never starts an activity.
    internal fun rowPending(c:Context,id:Int):PendingIntent=PendingIntent.getBroadcast(c,id,
        Intent(c,EpicGamesWidgetReceiver::class.java).setAction(ROW).setData(Uri.parse("coccinelle://epic/row/$id")).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    private fun rowId(key:String)=key.take(15).toLongOrNull(16)?:0L
    private fun deadline(until:Long):String=runCatching {
        Instant.ofEpochMilli(until).atZone(ZoneId.of("Europe/Paris")).format(DateTimeFormatter.ofPattern("d MMM · HH:mm",Locale.FRENCH))
    }.getOrDefault("date inconnue")
    internal fun row(c:Context,state:EpicState,offer:EpicOffer):RemoteViews {
        val owned=EpicCatalog.ownershipKey(offer)?.let{it in state.owned}==true
        val seen=offer.key in state.seen
        val muted=owned||seen
        val art=EpicArt.get(c,offer)
        return RemoteViews(c.packageName,R.layout.epic_games_row).apply {
            setViewVisibility(R.id.epic_art,if(art==null) View.GONE else View.VISIBLE)
            if(art!=null){setImageViewBitmap(R.id.epic_art,art);setInt(R.id.epic_art,"setImageAlpha",if(muted) 190 else 240)}
            setTextViewText(R.id.epic_platform,offer.platform.uppercase(Locale.ROOT))
            setTextViewText(R.id.epic_title,offer.title)
            setTextColor(R.id.epic_title,if(muted) 0xffc7cbd4.toInt() else 0xfff9fafb.toInt())
            setTextViewText(R.id.epic_detail,listOfNotNull(deadline(offer.until),if(owned) "Acquis" else if(seen) "Consulté" else null,if(offer.url==null) "Lien non vérifié" else null).joinToString(" · "))
            setTextViewText(R.id.epic_owned,if(owned) "✓ Acquis" else "+ Acquis")
            setViewVisibility(R.id.epic_owned,if(EpicCatalog.ownershipKey(offer)!=null) View.VISIBLE else View.GONE)
            setTextColor(R.id.epic_owned,if(owned) 0xffb3e8cb.toInt() else 0xfff9fafb.toInt())
            setContentDescription(R.id.epic_open,offer.platform+". "+offer.title+(if(owned) ". Acquis selon ton indication." else if(seen) ". Consulté." else "")+". Ouvrir la fiche Epic.")
            setContentDescription(R.id.epic_owned,if(owned) "Retirer le statut déjà acquis : "+offer.title else "Marquer déjà acquis : "+offer.title)
            setOnClickFillInIntent(R.id.epic_open,Intent().putExtra(KEY,offer.key).putExtra(OWN,false))
            setOnClickFillInIntent(R.id.epic_owned,Intent().putExtra(KEY,offer.key).putExtra(OWN,true))
        }
    }

    private fun populate(c:Context,v:RemoteViews,id:Int,state:EpicState,now:Long){
        v.setPendingIntentTemplate(R.id.epic_list,rowPending(c,id))
        if(Build.VERSION.SDK_INT>=31){
            val rows=RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
            state.rows(now).forEach { rows.addItem(rowId(it.key),row(c,state,it)) }
            v.setRemoteAdapter(R.id.epic_list,rows.build())
        }else v.setRemoteAdapter(R.id.epic_list,adapter(c,id))
    }
    internal fun status(feed:EpicFeed,label:String,now:Long):String{
        val count=feed.active(now).size
        return when {
            now<feed.blockedUntil -> "$label : accès limité"+if(count>0) " ($count offres précédentes)" else ""
            feed.failure -> "$label : non actualisé"+if(count>0) " ($count)" else ""
            feed.checked==0L -> "$label : en attente"
            count==0 -> "$label : aucune offre active vérifiée"
            else -> "$label : $count"
        }
    }
    internal fun views(c:Context,id:Int,state:EpicState=EpicStore.read(c),now:Long=System.currentTimeMillis()):RemoteViews {
        val v=RemoteViews(c.packageName,R.layout.epic_games_widget)
        v.setTextViewText(R.id.epic_status,status(state.pc,"PC",now)+" · "+status(state.mobile,"Android",now))
        v.setViewVisibility(R.id.epic_status,if(listOf(state.pc,state.mobile).all{!it.failure&&it.checked>0&&it.active(now).isNotEmpty()&&now>=it.blockedUntil}) View.GONE else View.VISIBLE)
        v.setTextViewText(R.id.epic_empty,if(state.pc.checked==0L&&state.mobile.checked==0L) "En attente des offres d’Epic." else "Aucune offre active affichable. Vérifie la boutique.")
        v.setOnClickPendingIntent(R.id.epic_pc,pending(c,id,"pc"))
        v.setOnClickPendingIntent(R.id.epic_mobile,pending(c,id,"mobile"))
        val intent=Intent(c,EpicGamesWidgetReceiver::class.java).setAction(REFRESH).setData(Uri.parse("coccinelle://epic/refresh/$id"))
        v.setOnClickPendingIntent(R.id.epic_refresh,PendingIntent.getBroadcast(c,id,intent,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        v.setEmptyView(R.id.epic_list,R.id.epic_empty);populate(c,v,id,state,now);return v
    }
    fun update(c:Context) {
        val manager=AppWidgetManager.getInstance(c);val state=EpicStore.read(c)
        ids(c).forEach { id -> runCatching {
            manager.updateAppWidget(id,views(c,id,state))
            if(Build.VERSION.SDK_INT<31)manager.notifyAppWidgetViewDataChanged(id,R.id.epic_list)
        }}
    }
    fun updateRows(c:Context) {
        val manager=AppWidgetManager.getInstance(c);val state=EpicStore.read(c)
        ids(c).forEach { id -> runCatching {
            if(Build.VERSION.SDK_INT>=31){
                // Full update releases the previous artwork bitmap allocations.
                manager.updateAppWidget(id,views(c,id,state))
            }else manager.notifyAppWidgetViewDataChanged(id,R.id.epic_list)
        }}
    }

    internal data class Target(val url:String?,val key:String?=null,val manual:Boolean=false,val fallback:Boolean=false)
    internal fun decode(intent:Intent,state:EpicState,now:Long):Target?{
        val uri=intent.data?:return null
        if(intent.action !in setOf(OPEN,ROW)||uri.scheme!="coccinelle"||uri.authority!="epic")return null
        val p=uri.pathSegments
        if(p.size!=2||p[1].toIntOrNull()==null|| (intent.action==ROW&&p[0]!="row"))return null
        return when(p[0]){
            "pc"->Target(EpicCatalog.PC_HOME)
            "mobile"->Target(EpicCatalog.MOBILE_HOME)
            "row"->{
                val key=intent.getStringExtra(KEY)
                val offer=state.rows(now).firstOrNull{it.key==key}?:return null
                if(intent.getBooleanExtra(OWN,false)) {
                    if(EpicCatalog.ownershipKey(offer)==null)return null
                    Target(null,offer.key,true)
                } else {
                    val url=EpicCatalog.safeLink(offer.url)
                    if(url==null)Target(EpicCatalog.fallback(offer.platform),fallback=true)
                    else Target(url,offer.key)
                }
            }
            else->null
        }
    }
    /** A local explicit widget broadcast, never launches anything for Acquis. */
    internal fun handle(c:Context,intent:Intent){
        val now=System.currentTimeMillis()
        val target=decode(intent,EpicStore.read(c),now)
        if(target==null)Toast.makeText(c,"Cette offre a expiré ou a changé.",Toast.LENGTH_SHORT).show()
        else if(target.manual && target.key!=null){
            if(EpicStore.toggleOwned(c,target.key,now))updateRows(c)
        }else if(target.url!=null){
            if(target.fallback)Toast.makeText(c,"Lien précis non vérifié : ouverture de la boutique.",Toast.LENGTH_SHORT).show()
            if(navigate(c,target.url)){
                if(target.key!=null && EpicStore.visit(c,target.key,now))updateRows(c)
            }else Toast.makeText(c,"Impossible d’ouvrir Epic.",Toast.LENGTH_SHORT).show()
        }
    }
    @Volatile internal var navigate:(Context,String)->Boolean={c,url->
        val safe=EpicCatalog.safeLink(url)
        if(safe==null)false else runCatching {
            c.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true
        }.getOrDefault(false)
    }
}

/** Legacy direct activity (store header, and pre-update launchers). */
class EpicGamesOpenActivity:Activity() {
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        EpicGamesWidget.handle(this,intent)
        finish()
    }
}
class EpicGamesRowsService:RemoteViewsService(){
    override fun onGetViewFactory(intent:Intent)=object:RemoteViewsFactory {
        private var state=EpicState();private var current=emptyList<EpicOffer>()
        override fun onCreate(){onDataSetChanged()}
        override fun onDataSetChanged(){state=EpicStore.read(applicationContext);current=state.rows(System.currentTimeMillis())}
        override fun onDestroy(){current=emptyList();state=EpicState()}
        override fun getCount()=current.size
        override fun getViewAt(position:Int):RemoteViews?=current.getOrNull(position)?.let { EpicGamesWidget.row(applicationContext,state,it) }
        override fun getLoadingView():RemoteViews?=null
        override fun getViewTypeCount()=1
        override fun getItemId(position:Int)=current.getOrNull(position)?.key?.take(15)?.toLongOrNull(16)?:position.toLong()
        override fun hasStableIds()=true
    }
}
class EpicGamesWorker(c:Context,params:WorkerParameters):Worker(c,params){
    override fun doWork():Result{
        val c=applicationContext
        if(!EpicGamesWidget.hasWidgets(c))return Result.success()
        val now=Instant.now();val claim=EpicStore.claim(c,now.toEpochMilli())?:return Result.success()
        val pc=EpicFetch.load(claim.pc,now,"PC")
        if(isStopped||!EpicGamesWidget.hasWidgets(c))return Result.success()
        val mobile=EpicFetch.load(claim.mobile,now,"Android")
        if(!isStopped){
            EpicStore.finish(c,claim.attempt,pc,mobile);EpicGamesWidget.update(c)
            runCatching { EpicArt.update(c,pc.active(now.toEpochMilli())+mobile.active(now.toEpochMilli())) { isStopped||!EpicGamesWidget.hasWidgets(c) } }
            if(!isStopped&&EpicGamesWidget.hasWidgets(c))EpicGamesWidget.update(c)
        }
        return Result.success()
    }
}
