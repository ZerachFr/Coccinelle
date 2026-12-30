package fr.deckandroid.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

class NotionTasksActivity:Activity(){
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var root:LinearLayout
    private var generation=0
    private var busy=false
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        show()
    }
    private fun label(text:String,size:Float=15f)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(0xffe6edf7.toInt());setPadding(0,dp(8),0,dp(8))
    }
    private fun button(text:String,action:()->Unit)=Button(this).apply{this.text=text;setOnClickListener{action()}}
    private fun input(hintText:String,secret:Boolean=false)=EditText(this).apply{
        hint=hintText;setSingleLine(true);setTextColor(0xfff5f7fb.toInt());setHintTextColor(0xffaeb9ca.toInt())
        inputType=InputType.TYPE_CLASS_TEXT or (if(secret)InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI) or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(true)
    }
    private fun reset(title:String){
        generation++;busy=false
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(16));setBackgroundColor(0xff18202c.toInt())}
        val scroll=ScrollView(this).apply{addView(root);setBackgroundColor(0xff18202c.toInt())}
        setContentView(scroll)
        root.addView(button("‹ Fermer"){finish()});root.addView(label(title,24f))
    }
    private fun addTask(container:LinearLayout,task:NotionTask){
        val card=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(13),dp(10),dp(13),dp(10))
            background=android.graphics.drawable.GradientDrawable().apply{setColor(0xff263746.toInt());cornerRadius=dp(12).toFloat()}
            isClickable=true;isFocusable=true
            setOnClickListener{NotionTasksWidget.open(this@NotionTasksActivity,task)}
        }
        card.addView(label(task.title,18f).apply{setPadding(0,0,0,dp(3));setTypeface(typeface,android.graphics.Typeface.BOLD)})
        val detail=listOf(task.status,task.date).filter{it.isNotBlank()}.joinToString(" · ")
        if(detail.isNotEmpty())card.addView(label(detail,13f).apply{setPadding(0,0,0,0);setTextColor(0xff9ed5cd.toInt())})
        container.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
    }
    private fun show(mode:String="today"){
        val connection=TaskVault.connection(this)
        if(connection==null){settings();return}
        reset("Mes tâches")
        // The connection form remains protected; only task content may be captured.
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val tabs=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        listOf("today" to "À faire","active" to "En cours","search" to "Chercher").forEach{(key,title)->
            tabs.addView(button(if(key==mode)"✓ "+title else title){show(key)}.apply{
                textSize=12f;isAllCaps=false
            },LinearLayout.LayoutParams(0,-2,1f))
        }
        root.addView(tabs)
        root.addView(button("Paramètres de connexion"){settings()}.apply{isAllCaps=false;textSize=12f})
        if(mode=="today"){
            val snapshot=TaskVault.snapshot(this)
            val info=label((if(snapshot.direct)"ToDo" else "Vue Notion")+" · "+snapshot.count+" tâches",16f)
            root.addView(info)
            if(snapshot.error.isNotBlank())root.addView(label(snapshot.error))
            if(snapshot.limited)root.addView(label("Résultats limités : jusqu’à 100 tâches affichées."))
            root.addView(button("↻ Actualiser"){
                if(busy)return@button
                busy=true;val g=generation;info.text="Actualisation…"
                worker.execute{
                    val result=runCatching{TaskApi(connection).today{Thread.currentThread().isInterrupted}}
                    runOnUiThread{
                        if(isFinishing||generation!=g)return@runOnUiThread
                        busy=false
                        if(TaskVault.connection(this)?.revision!=connection.revision){show();return@runOnUiThread}
                        result.onSuccess{TaskVault.update(this,connection.revision,it);NotionTasksWidget.update(this);show()}
                            .onFailure{info.text=TaskApi.message(it)}
                    }
                }
            }.apply{isAllCaps=false})
            if(snapshot.rows.isEmpty())root.addView(label(if(snapshot.checked==0L)"En attente de la première actualisation." else "Rien à faire pour l’instant."))
            snapshot.rows.forEach{addTask(root,it)}
            return
        }
        val search=if(mode=="search")input("Nom de la tâche") else null
        if(search!=null){
            root.addView(label("Recherche dans toute la base, y compris les tâches terminées."))
            root.addView(search)
        }else root.addView(label("Toutes les tâches à faire ou en cours, même au-delà de la vue du jour."))
        val info=label("");val results=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        fun request(query:String,cursor:String?=null){
            if(busy||(mode=="search"&&query.isBlank()))return
            busy=true;val g=generation
            if(cursor==null)results.removeAllViews()
            info.text=if(mode=="search")"Recherche…" else "Chargement…"
            worker.execute{
                val found=runCatching{
                    val api=TaskApi(connection)
                    if(mode=="active")api.active(cursor) else api.search(query.take(150),cursor)
                }
                runOnUiThread{
                    if(isFinishing||generation!=g)return@runOnUiThread
                    busy=false
                    if(TaskVault.connection(this)?.revision!=connection.revision){show();return@runOnUiThread}
                    found.onSuccess{(rows,next)->
                        info.text=if(rows.isEmpty()&&cursor==null)"Aucun résultat" else "Résultats Notion"+if(next!=null)" · suite disponible" else ""
                        rows.forEach{addTask(results,it)}
                        if(next!=null){
                            val more=Button(this).apply{text="Afficher les résultats suivants";isAllCaps=false}
                            more.setOnClickListener{results.removeView(more);request(query,next)}
                            results.addView(more)
                        }
                    }.onFailure{info.text=TaskApi.message(it)}
                }
            }
        }
        root.addView(button(if(mode=="search")"Rechercher" else "↻ Actualiser"){request(search?.text?.toString()?.trim().orEmpty())}.apply{isAllCaps=false})
        root.addView(info);root.addView(results)
        if(mode=="active")request("")
    }
    private fun settings(){
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        reset("Connexion Notion")
        val existing=TaskVault.connection(this)
        root.addView(label("Crée une connexion interne Notion en lecture seule et autorise uniquement la base de tâches et sa vue. Connexion directe à Notion, sans serveur intermédiaire. Jeton et cache chiffrés sur ce téléphone."))
        root.addView(label("1. Jeton interne Notion"))
        val token=input("Colle le jeton ici",true);token.importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO;root.addView(token)
        root.addView(label("2. Identifiant de la source de données"))
        val source=input("UUID (32 caractères)").apply{setText(existing?.source.orEmpty())};root.addView(source)
        val nativeView=CheckBox(this).apply{
            text="Utiliser une vue Notion enregistrée";setTextColor(0xffe6edf7.toInt());isChecked=existing?.view?.isNotEmpty()==true
        };root.addView(nativeView)
        val view=input("Identifiant ou lien de la vue").apply{setText(existing?.view.orEmpty())};root.addView(view)
        val explanation=label("Mode ToDo direct : les règles définies le 30 décembre 2026 sont appliquées à la source, sans vue.")
        root.addView(explanation)
        fun syncMode(){view.visibility=if(nativeView.isChecked)View.VISIBLE else View.GONE;explanation.visibility=if(nativeView.isChecked)View.GONE else View.VISIBLE}
        nativeView.setOnCheckedChangeListener{_,_->syncMode()};syncMode()
        val info=label("");root.addView(info)
        val save=button("Vérifier et connecter"){
            if(busy)return@button
            token.error=null;source.error=null;view.error=null
            val validation=TaskInput.validate(token.text.toString(),source.text.toString(),view.text.toString(),nativeView.isChecked,existing?.token.orEmpty())
            val config=validation.connection
            if(config==null){
                info.text=validation.message
                val field=when(validation.field){"token"->token;"source"->source;else->view}
                field.error=validation.message;field.requestFocus()
                return@button
            }
            val g=generation
            busy=true;info.text=if(config.view.isEmpty())"Champs valides. Connexion à la base…" else "Champs valides. Connexion à la vue et à la base…"
            worker.execute{
                val result=runCatching{
                    val api=TaskApi(config)
                    api.validateSource()
                    api.today{Thread.currentThread().isInterrupted}
                }
                runOnUiThread{
                    if(isFinishing||generation!=g)return@runOnUiThread
                    busy=false
                    result.onSuccess{snapshot->
                        runCatching{TaskVault.save(this,config,snapshot)}.onSuccess{
                            token.text.clear();NotionTasksWidget.update(this);NotionTasksWidget.schedule(this);show()
                        }.onFailure{info.text="Impossible de protéger la connexion sur ce téléphone."}
                    }.onFailure{info.text=TaskApi.message(it)}
                }
            }
        }
        root.addView(save)
        if(existing!=null){
            root.addView(button("Retour aux tâches"){show()})
            root.addView(button("Déconnecter et effacer le cache"){
                AlertDialog.Builder(this).setMessage("Effacer la connexion et les tâches de ce téléphone ? Notion ne sera pas modifié.")
                    .setNegativeButton("Annuler",null).setPositiveButton("Déconnecter"){_,_->
                        generation++;NotionTasksWidget.stop(this);TaskVault.clear(this);NotionTasksWidget.update(this);settings()
                    }.show()
            })
        }
    }
    override fun onDestroy(){generation++;worker.shutdownNow();super.onDestroy()}
}
