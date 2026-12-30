package fr.deckandroid.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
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
        inputType=InputType.TYPE_CLASS_TEXT or if(secret)InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    private fun reset(title:String){
        generation++;busy=false
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(16));setBackgroundColor(0xff18202c.toInt())}
        val scroll=ScrollView(this).apply{addView(root);setBackgroundColor(0xff18202c.toInt())}
        setContentView(scroll)
        root.addView(button("‹ Fermer"){finish()});root.addView(label(title,24f))
    }
    private fun show(){
        val connection=TaskVault.connection(this)
        if(connection==null){settings();return}
        reset("Rechercher une tâche")
        root.addView(label("Recherche dans la base Notion complète, tous statuts confondus."))
        val search=input("Nom de la tâche");root.addView(search)
        val info=label("");root.addView(info)
        val results=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        fun request(query:String,cursor:String?=null){
            if(busy||query.isBlank())return
            busy=true;val g=generation
            if(cursor==null)results.removeAllViews()
            info.text="Recherche…"
            worker.execute{
                val found=runCatching{TaskApi(connection).search(query.take(150),cursor)}
                runOnUiThread{
                    if(isFinishing||generation!=g)return@runOnUiThread
                    busy=false
                    if(TaskVault.connection(this)?.revision!=connection.revision){show();return@runOnUiThread}
                    found.onSuccess{(rows,next)->
                        info.text=if(rows.isEmpty()&&cursor==null)"Aucun résultat" else "Résultats Notion"+if(next!=null)" · suite disponible" else ""
                        rows.forEach{task->
                            results.addView(button(task.title+"\n"+listOf(task.status,task.date).filter{it.isNotBlank()}.joinToString(" · ")){NotionTasksWidget.open(this,task)})
                        }
                        if(next!=null){
                            val more=Button(this).apply{text="Afficher les résultats suivants"}
                            more.setOnClickListener{results.removeView(more);request(query,next)}
                            results.addView(more)
                        }
                    }.onFailure{info.text=TaskApi.message(it)}
                }
            }
        }
        root.addView(button("Rechercher"){request(search.text.toString().trim())})
        root.addView(button("Paramètres de connexion"){settings()})
        root.addView(results)
        val snapshot=TaskVault.snapshot(this)
        root.addView(label((if(snapshot.direct)"Règles ToDo directes" else "Vue du jour")+" · "+snapshot.count+" tâches"+if(snapshot.error.isNotBlank())" · "+snapshot.error else ""))
        if(snapshot.limited)root.addView(label("Résultats limités : jusqu’à 100 tâches affichées."))
        snapshot.rows.forEach{t->root.addView(button(t.title){NotionTasksWidget.open(this,t)})}
    }
    private fun settings(){
        reset("Connexion Notion")
        val existing=TaskVault.connection(this)
        root.addView(label("Crée une connexion interne Notion en lecture seule et autorise uniquement la base de tâches et sa vue. Connexion directe à Notion, sans serveur intermédiaire. Jeton et cache chiffrés sur ce téléphone."))
        val token=input("Jeton interne Notion",true);root.addView(token)
        root.addView(label("Pour utiliser les règles ToDo directement sur la base, laisse le champ Vue vide. Une vue renseignée utilise ses filtres Notion ; les règles directes restent celles définies le 30 décembre 2026."))
        val view=input("Vue (facultative : laisser vide pour ToDo)").apply{setText(existing?.view.orEmpty())};root.addView(view)
        val source=input("Identifiant de la source de données").apply{setText(existing?.source.orEmpty())};root.addView(source)
        val info=label("");root.addView(info)
        val save=button("Vérifier et connecter"){
            if(busy)return@button
            val secret=token.text.toString().trim().ifBlank{existing?.token.orEmpty()}
            val rawView=view.text.toString().trim();val v=if(rawView.isEmpty()) "" else TaskFormat.id(rawView);val s=TaskFormat.id(source.text.toString())
            if(secret.length !in 10..512||secret.any{it.isWhitespace()}||v==null||s==null){info.text="Jeton et identifiant de source requis ; vue facultative.";return@button}
            val config=TaskConnection(secret,v,s);val g=generation
            busy=true;info.text="Vérification de la vue et de la base…"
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
