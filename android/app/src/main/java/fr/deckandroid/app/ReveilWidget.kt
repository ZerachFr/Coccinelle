package fr.deckandroid.app

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.work.workDataOf
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Optional, independent native widget. Network is only scheduled while one is placed. */
class ReveilWidgetReceiver : AppWidgetProvider() {
    override fun onEnabled(context: Context) {
        ReveilWidget.refresh(context)
        ReveilWidget.schedule(context)
    }
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ReveilWidget.refresh(context)
        ReveilWidget.schedule(context)
    }
    override fun onAppWidgetOptionsChanged(context:Context,manager:AppWidgetManager,id:Int,options:Bundle) {
        ReveilWidget.refresh(context)
    }
    override fun onDisabled(context:Context) {
        if (!ReveilWidget.hasWidgets(context)) {
            ReveilWidget.stop(context)
            ReveilStore.clear(context)
        }
    }
    override fun onReceive(context:Context,intent:Intent) {
        if (intent.action==ReveilWidget.ACTION_REFRESH) {
            ReveilWidget.requestManual(context)
            return
        }
        super.onReceive(context,intent)
        if(intent.action==Intent.ACTION_CONFIGURATION_CHANGED || intent.action==Intent.ACTION_MY_PACKAGE_REPLACED) {
            ReveilWidget.refresh(context)
            ReveilWidget.schedule(context)
        }
    }
}

internal object ReveilWidget {
    internal const val ACTION_REFRESH="fr.deckandroid.app.REVEIL_REFRESH"
    internal const val ACTION_OPEN="fr.deckandroid.app.REVEIL_OPEN"
    internal const val EXTRA_URL="reveilPublicUrl"
    internal const val EXTRA_KEY="reveilRowKey"
    private const val DAILY="coccinelle.reveil.daily"
    private const val MANUAL="coccinelle.reveil.manual"

    private fun ids(context:Context)=AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context,ReveilWidgetReceiver::class.java))
    fun hasWidgets(context:Context)=ids(context).isNotEmpty()

    private fun constraints()=Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    fun schedule(context:Context) {
        if(!hasWidgets(context)) return
        // Android controls execution time. Check eligibility at most every 4 h, but the
        // daily date gate permits only one scheduled consultation after 06:00 Paris.
        val w=PeriodicWorkRequest.Builder(ReveilWorker::class.java,4,TimeUnit.HOURS)
            .setConstraints(constraints())
            .setInitialDelay(ReveilSchedulePolicy.initialDelay(Instant.now()),TimeUnit.MILLISECONDS).build()
        runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY,ExistingPeriodicWorkPolicy.KEEP,w) }
    }
    fun stop(context:Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(DAILY); WorkManager.getInstance(context).cancelUniqueWork(MANUAL) }
    }
    fun requestManual(context:Context) {
        if(!hasWidgets(context)) return
        val state=ReveilStore.read(context)
        if(!ReveilSchedulePolicy.eligible(state,Instant.now(),true)) {
            Toast.makeText(context,
                if(Instant.now().toEpochMilli()<state.blockedUntil) "Le site limite les consultations. Ouvre la source."
                else "Actualisation récente. Patiente quelques minutes.",Toast.LENGTH_SHORT).show()
            return
        }
        val w=OneTimeWorkRequest.Builder(ReveilWorker::class.java).setConstraints(constraints())
            .setInputData(workDataOf("manual" to true)).build()
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(MANUAL,ExistingWorkPolicy.KEEP,w)
            Toast.makeText(context,"Actualisation demandée (réseau requis).",Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(context,"Actualisation indisponible.",Toast.LENGTH_SHORT).show() }
    }

    fun refresh(context:Context) {
        val manager=AppWidgetManager.getInstance(context)
        val state=ReveilStore.read(context)
        ids(context).forEach { id ->
            runCatching {
                manager.updateAppWidget(id,views(context,id,state))
                if(Build.VERSION.SDK_INT<31) manager.notifyAppWidgetViewDataChanged(id,R.id.reveil_list)
            }
        }
    }

    internal fun openIntent(context:Context,id:Int,row:Boolean):Intent =
        Intent(context,ReveilArticleActivity::class.java).apply {
            action=ACTION_OPEN
            data=Uri.parse("coccinelle://reveil/" + if(row) "row/" + id else "header/" + id)
            if(!row) putExtra(EXTRA_URL,REVEIL_URL)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun openPending(context:Context,id:Int,row:Boolean):PendingIntent =
        PendingIntent.getActivity(context,id,openIntent(context,id,row),PendingIntent.FLAG_UPDATE_CURRENT or
            if(row) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)

    internal data class OpenTarget(val url:String,val rowKey:String?=null,val fallback:Boolean=false)

    internal fun decode(intent:Intent,state:ReveilStored=ReveilStored(),today:LocalDate=parisDate()):OpenTarget? {
        val uri=intent.data ?: return null
        if(intent.action!=ACTION_OPEN || uri.scheme!="coccinelle" || uri.authority!="reveil") return null
        val parts=uri.pathSegments
        if(parts.size!=2 || parts[1].toIntOrNull()==null) return null
        return when(parts[0]) {
            "header" -> OpenTarget(REVEIL_URL)
            "row" -> {
                // Resolve the tapped identity from the actual current cache. Older widgets
                // or forged fill-in URLs never silently target a different article.
                val edition=state.edition
                val rowKey=intent.getStringExtra(EXTRA_KEY)
                val row=edition?.let { e -> e.headlines.firstOrNull { it.key(e.date)==rowKey } }
                if(edition==null || row==null) OpenTarget(REVEIL_URL,fallback=true)
                else {
                    val url=ReveilLinks.target(row,edition.date,today)
                    OpenTarget(url,row.key(edition.date),!ReveilLinks.isDeepLink(url))
                }
            }
            else -> null
        }
    }

    internal fun adapterIntent(context:Context,id:Int)=Intent(context,ReveilRowsService::class.java).apply {
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id)
        data=Uri.parse("coccinelle://reveil/collection/" + id)
    }

    internal fun titleDate(state:ReveilStored,today:LocalDate):String {
        val date=state.edition?.date ?: return "Date non vérifiée"
        return (if(date!=today) "Dernière connue · " else "Édition du ") + formatEditionDate(date)
    }
    private fun statusText(state:ReveilStored):String = when(state.status) {
        ReveilStatus.CHECKING -> if(Instant.now().toEpochMilli()-state.lastAttempt<120_000L) "Actualisation en cours…" else "Actualisation interrompue"
        ReveilStatus.LIMITED -> "Accès limité par le site · ouvrir la source"
        ReveilStatus.UNCONFIRMED -> "Sommaire non vérifié · ouvrir la source"
        ReveilStatus.UNAVAILABLE -> "Source temporairement indisponible"
        ReveilStatus.OK -> ""
        ReveilStatus.EMPTY -> "En attente de l’édition"
    }

    /** Row links use exact publisher URLs only. Clicked titles remain readable but quieter. */
    internal fun row(context:Context,index:Int,headline:ReveilHeadline,date:LocalDate,today:LocalDate,consulted:Set<String> = emptySet()):RemoteViews =
        RemoteViews(context.packageName,R.layout.reveil_widget_row).apply {
            val key=headline.key(date)
            val seen=key in consulted
            setTextViewText(R.id.reveil_index,if(seen) "✓" else (index+1).toString().padStart(2,'0'))
            setTextViewText(R.id.reveil_headline,headline.title)
            setTextColor(R.id.reveil_headline,context.getColor(if(seen) R.color.media_muted else R.color.media_text))
            val fallback=!ReveilLinks.isDeepLink(ReveilLinks.target(headline,date,today))
            val detail=listOfNotNull(if(seen) "Consulté" else null,if(fallback) "Ouvrir l’édition ↗" else null).joinToString(" · ")
            setTextViewText(R.id.reveil_row_detail,detail)
            setViewVisibility(R.id.reveil_row_detail,if(detail.isBlank()) View.GONE else View.VISIBLE)
            val thumbnail=ReveilStore.thumbnail(context,headline,date)
            if(thumbnail!=null) {
                setImageViewBitmap(R.id.reveil_thumbnail,thumbnail)
                setViewVisibility(R.id.reveil_thumbnail,View.VISIBLE)
            } else setViewVisibility(R.id.reveil_thumbnail,View.GONE)
            setContentDescription(R.id.reveil_item,headline.title+(if(seen) ". Consulté." else "")+
                (if(fallback) " Ouvrir l’édition." else " Ouvrir l’article."))
            setOnClickFillInIntent(R.id.reveil_item,Intent().putExtra(EXTRA_KEY,key))
        }

    private fun populate(context:Context,v:RemoteViews,id:Int,state:ReveilStored,today:LocalDate) {
        v.setPendingIntentTemplate(R.id.reveil_list,openPending(context,id,true))
        if(Build.VERSION.SDK_INT>=31) {
            val builder=RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
            state.edition?.let { edition ->
                edition.headlines.forEachIndexed { index,headline ->
                    builder.addItem(headline.key(edition.date).take(15).toLong(16),row(context,index,headline,edition.date,today,state.consulted))
                }
            }
            v.setRemoteAdapter(R.id.reveil_list,builder.build())
        } else {
            v.setRemoteAdapter(R.id.reveil_list,adapterIntent(context,id))
        }
    }

    /** Reapply only list rows on consultation/thumbnail change to preserve the widget scroll. */
    fun refreshRows(context:Context) {
        val manager=AppWidgetManager.getInstance(context)
        val state=ReveilStore.read(context)
        ids(context).forEach { id ->
            runCatching {
                if(Build.VERSION.SDK_INT>=31) {
                    val rows=RemoteViews(context.packageName,R.layout.reveil_widget)
                    populate(context,rows,id,state,parisDate())
                    manager.partiallyUpdateAppWidget(id,rows)
                } else manager.notifyAppWidgetViewDataChanged(id,R.id.reveil_list)
            }
        }
    }

    internal fun views(context:Context,id:Int,state:ReveilStored,today:LocalDate=parisDate()):RemoteViews {
        val v=RemoteViews(context.packageName,R.layout.reveil_widget)
        v.setTextViewText(R.id.reveil_date,titleDate(state,today))
        val status=statusText(state)
        v.setTextViewText(R.id.reveil_status,status)
        v.setViewVisibility(R.id.reveil_status,if(status.isBlank()) View.GONE else View.VISIBLE)
        val header=openPending(context,id,false)
        v.setOnClickPendingIntent(R.id.reveil_header,header)
        v.setOnClickPendingIntent(R.id.reveil_empty,header)
        val refresh=Intent(context,ReveilWidgetReceiver::class.java).apply {
            action=ACTION_REFRESH
            data=Uri.parse("coccinelle://reveil/refresh/" + id)
        }
        v.setOnClickPendingIntent(R.id.reveil_refresh,PendingIntent.getBroadcast(context,id,refresh,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        v.setEmptyView(R.id.reveil_list,R.id.reveil_empty)
        populate(context,v,id,state,today)
        return v
    }

    /** Resolve a generic HTTPS handler without making a network request. This prevents a
     * verified native app link from dropping the real article or fragment and opening its home. */
    internal fun browserIntent(context:Context,url:String):Intent? {
        val safe=ReveilLinks.safeOpen(url) ?: REVEIL_URL
        val pm=context.packageManager
        val generic=Intent(Intent.ACTION_VIEW,Uri.parse("https://example.invalid/")).addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers=pm.queryIntentActivities(generic,PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo.packageName }
            .filter { it!=context.packageName }.distinct()
        val preferred=pm.resolveActivity(generic,PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.takeIf { it in browsers }
        fun web(pack:String)=Intent(Intent.ACTION_VIEW,Uri.parse(safe)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pack).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return when {
            preferred!=null -> web(preferred)
            browsers.size==1 -> web(browsers.single())
            browsers.isNotEmpty() -> Intent.createChooser(web(browsers.first()),"Ouvrir dans le navigateur").apply {
                putExtra(Intent.EXTRA_INITIAL_INTENTS,browsers.drop(1).map(::web).toTypedArray())
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            else -> null
        }
    }

    // Single navigation dependency, injectable by instrumented tests so synthetic URLs
    // never leave the emulator. Production always uses the browser resolver below.
    @Volatile internal var navigation:(Context,String)->Boolean = ::launchThroughBrowser

    fun openSource(context:Context,url:String=REVEIL_URL):Boolean = navigation(context,ReveilLinks.safeOpen(url) ?: REVEIL_URL)

    private fun launchThroughBrowser(context:Context,url:String):Boolean {
        val browser=runCatching { browserIntent(context,url) }.getOrNull()
        if(browser==null) {
            Toast.makeText(context,"Aucun navigateur disponible.",Toast.LENGTH_SHORT).show()
            return false
        }
        return runCatching { context.startActivity(browser);true }
            .getOrElse { Toast.makeText(context,"Ouverture du navigateur indisponible.",Toast.LENGTH_SHORT).show();false }
    }
}

/** Private trampoline, never navigates to a different host even if fill-in extras are forged. */
class ReveilArticleActivity:Activity() {
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        ReveilWidget.decode(intent,ReveilStore.read(this))?.let { target ->
            if(target.fallback) Toast.makeText(this,"Lien d’article non vérifié : ouverture de l’édition.",Toast.LENGTH_SHORT).show()
            if(ReveilWidget.openSource(this,target.url) && target.rowKey!=null && ReveilStore.consult(this,target.rowKey))
                ReveilWidget.refreshRows(this)
        }
        finish()
    }
}

/** Compatibility adapter on Android 8–11. Reads the same local-only cache, never networks. */
class ReveilRowsService:RemoteViewsService() {
    override fun onGetViewFactory(intent:Intent)=object : RemoteViewsFactory {
        private var state=ReveilStored()
        override fun onCreate() { state=ReveilStore.read(applicationContext) }
        override fun onDataSetChanged() { state=ReveilStore.read(applicationContext) }
        override fun onDestroy() { state=ReveilStored() }
        override fun getCount()=state.edition?.headlines?.size ?: 0
        override fun getViewAt(position:Int):RemoteViews? {
            val current=state.edition ?: return null
            val row=current.headlines.getOrNull(position) ?: return null
            return ReveilWidget.row(applicationContext,position,row,current.date,parisDate(),state.consulted)
        }
        override fun getLoadingView():RemoteViews?=null
        override fun getViewTypeCount()=1
        override fun getItemId(position:Int):Long = state.edition?.let { e -> e.headlines.getOrNull(position)?.key(e.date)?.take(15)?.toLongOrNull(16) } ?: position.toLong()
        override fun hasStableIds()=true
    }
}

/** Only worker performs a network request. Claim persisted before fetching to prevent
 * overlapping manual/periodic requests; failure preserves last verified edition. */
class ReveilWorker(context:Context,params:WorkerParameters):Worker(context,params) {
    override fun doWork():Result {
        val context=applicationContext
        if(!ReveilWidget.hasWidgets(context)) return Result.success()
        val now=Instant.now()
        val state=ReveilStore.claim(context,now,inputData.getBoolean("manual",false))
        ReveilWidget.refresh(context)
        if(state==null) return Result.success()
        if(!ReveilWidget.hasWidgets(context)) return Result.success()
        val outcome=ReveilFetch.fetch(now)
        ReveilStore.complete(context,state.lastAttempt,outcome)
        ReveilWidget.refresh(context)
        // Titles are available immediately. Only then obtain at most six verified public
        // miniatures, sequentially with the documented minimum interval; no other page.
        val edition=outcome.edition ?: return Result.success()
        var changed=false
        for(row in edition.headlines.filter { it.imageUrl!=null }.take(6)) {
            if(isStopped || !ReveilWidget.hasWidgets(context)) break
            val current=ReveilStore.read(context)
            if(current.lastAttempt!=state.lastAttempt || current.edition?.date!=edition.date) break
            if(ReveilStore.thumbnail(context,row,edition.date)!=null) continue
            if(runCatching { Thread.sleep(10_000) }.isFailure || isStopped || !ReveilWidget.hasWidgets(context)) break
            val photo=ReveilThumbnail.fetch(row.imageUrl ?: continue)
            if(photo.limited) {
                val nowPhoto=Instant.now()
                val tomorrow=nowPhoto.atZone(PARIS).toLocalDate().plusDays(1).atTime(6,0).atZone(PARIS).toInstant().toEpochMilli()
                ReveilStore.deferMedia(context,state.lastAttempt,maxOf(tomorrow,ReveilFetch.retryDeadline(photo.retryAfter,nowPhoto)))
                break
            }
            if(photo.tiny?.let { ReveilStore.saveThumbnail(context,state.lastAttempt,row,edition.date,it) }==true) changed=true
        }
        if(changed) ReveilWidget.refreshRows(context)
        return Result.success()
    }
}
