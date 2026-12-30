package fr.deckandroid.app

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextWatcher
import android.text.Editable
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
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
    private val uiHandler=Handler(Looper.getMainLooper())
    private var writing=false
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false}
        if(intent.getStringExtra("mode")=="new")newTask() else show()
    }
    private fun label(text:String,size:Float=15f)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(0xffe6edf7.toInt());setPadding(0,dp(8),0,dp(8))
    }
    private fun background(color:Int,corner:Int=12)=GradientDrawable().apply{setColor(color);cornerRadius=dp(corner).toFloat()}
    private fun button(text:String,action:()->Unit)=Button(this).apply{
        this.text=text;isAllCaps=false;textSize=14f;setTextColor(0xffe6edf7.toInt())
        background=RippleDrawable(ColorStateList.valueOf(0x337ce5ca),background(0xff283a48.toInt()),null)
        minHeight=dp(42);minimumHeight=dp(42);minWidth=0;minimumWidth=0
        setPadding(dp(12),dp(4),dp(12),dp(4))
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)}
        setOnClickListener{action()}
    }
    private fun accent(b:Button){b.background=RippleDrawable(ColorStateList.valueOf(0x33ffffff),background(0xff276359.toInt()),null);b.setTextColor(0xffe0fff4.toInt())}
    private fun input(hintText:String,secret:Boolean=false)=EditText(this).apply{
        hint=hintText;setSingleLine(true);setTextColor(0xfff5f7fb.toInt());setHintTextColor(0xffaeb9ca.toInt())
        inputType=InputType.TYPE_CLASS_TEXT or (if(secret)InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI) or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(true);background=this@NotionTasksActivity.background(0xff273746.toInt());setPadding(dp(12),dp(10),dp(12),dp(10))
        layoutParams=LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)}
    }
    private fun reset(title:String){
        generation++;busy=false;uiHandler.removeCallbacksAndMessages(null)
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(18),dp(10),dp(18),dp(16));setBackgroundColor(0xff18202c.toInt())}
        val scroll=ScrollView(this).apply{addView(root);setBackgroundColor(0xff18202c.toInt());clipToPadding=true}
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll){v,insets->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime=insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom));insets
        }
        ViewCompat.requestApplyInsets(scroll)
        val top=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL}
        top.addView(button("‹"){if(!writing)finish()}.apply{contentDescription="Fermer";textSize=23f},LinearLayout.LayoutParams(dp(42),dp(42)))
        top.addView(label(title,23f).apply{setTypeface(typeface,android.graphics.Typeface.BOLD);setPadding(dp(10),0,0,0)},LinearLayout.LayoutParams(0,-2,1f))
        root.addView(top,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(14)})
    }
    private fun addTask(container:LinearLayout,task:NotionTask){
        val card=LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;setPadding(dp(13),dp(10),dp(13),dp(10))
            background=android.graphics.drawable.GradientDrawable().apply{setColor(0xff263746.toInt());cornerRadius=dp(12).toFloat()}
            isClickable=true;isFocusable=true
            setOnClickListener{NotionTasksWidget.open(this@NotionTasksActivity,task)}
        }
        val titleRow=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL}
        TaskIcons.bitmap(task)?.let{image->
            titleRow.addView(android.widget.ImageView(this).apply{setImageBitmap(image);scaleType=android.widget.ImageView.ScaleType.FIT_CENTER},
                LinearLayout.LayoutParams(dp(26),dp(26)).apply{marginEnd=dp(8)})
        }
        titleRow.addView(label(task.title,18f).apply{setPadding(0,0,0,dp(3));setTypeface(typeface,android.graphics.Typeface.BOLD)},LinearLayout.LayoutParams(0,-2,1f))
        card.addView(titleRow)
        val detail=listOf(task.status,task.date.let{date->runCatching{LocalDate.parse(date).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))}.getOrDefault(date)}).filter{it.isNotBlank()}.joinToString(" · ")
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
            tabs.addView(button(title){show(key)}.apply{
                textSize=13f;if(key==mode)accent(this)
            },LinearLayout.LayoutParams(0,dp(42),1f).apply{marginEnd=dp(4)})
        }
        root.addView(tabs)
        val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(button("+ Ajouter"){newTask()}.apply{accent(this)},LinearLayout.LayoutParams(0,dp(42),1f).apply{marginEnd=dp(6)})
        actions.addView(button("Paramètres de connexion"){settings()}.apply{textSize=11f},LinearLayout.LayoutParams(0,dp(42),1f))
        root.addView(actions,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(12)})
        if(mode=="today"){
            val snapshot=TaskVault.snapshot(this)
            val info=label((if(snapshot.direct)"ToDo" else "Vue Notion")+" · "+snapshot.count+(if(snapshot.count==1)" tâche" else " tâches"),16f)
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
    private fun newTask(initial:String=""){
        val connection=TaskVault.connection(this)?:run{settings();return}
        reset("Nouvelle tâche")
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root.addView(label("1 · Recherche ou nom",16f))
        val name=input("Nom de la tâche").apply{setText(initial)}
        root.addView(name)
        val info=label("Saisis quelques lettres pour vérifier si elle existe déjà.",13f);root.addView(info)
        val matches=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};root.addView(matches)
        val create=button("Continuer · Choisir la date"){dateStep(name.text.toString().trim())}.apply{isEnabled=false;accent(this)}
        var sequence=0
        fun lookup(){
            val query=name.text.toString().trim()
            val seq=++sequence;val g=generation
            uiHandler.removeCallbacksAndMessages(null)
            create.isEnabled=false;matches.removeAllViews()
            if(query.isBlank()){info.text="Saisis le nom de la tâche.";return}
            info.text="Recherche…"
            uiHandler.postDelayed({
                worker.execute{
                    val found=runCatching{TaskApi(connection).search(query.take(150))}
                    runOnUiThread{
                        if(isFinishing||generation!=g||seq!=sequence)return@runOnUiThread
                        found.onSuccess{(rows,next)->
                            val exact=rows.any{it.title.equals(query,ignoreCase=true)}
                            info.text=when{exact->"Cette tâche existe déjà.";rows.isEmpty()->"Aucune tâche correspondante.";else->"Tâches correspondantes"+if(next!=null)" · recherche à affiner" else ""}
                            rows.take(20).forEach{addTask(matches,it)}
                            create.isEnabled=!exact&&query.length<=250
                        }.onFailure{info.text=TaskApi.message(it)+" · Impossible de vérifier les doublons."}
                    }
                }
            },450)
        }
        name.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){lookup()}
            override fun afterTextChanged(s:Editable?){}
        })
        root.addView(create)
        root.addView(button("Demander à ChatGPT"){assistantStep(name.text.toString().trim())})
        root.addView(button("Retour aux tâches"){show()})
        if(initial.isNotBlank())lookup()
    }
    private fun dateStep(title:String){
        if(title.isBlank()||title.length>250){newTask(title);return}
        reset("Nouvelle tâche")
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root.addView(label("2 · Date",16f));root.addView(label(title,20f))
        var date:LocalDate?=LocalDate.now()
        val chosen=label("Date : "+date!!.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));root.addView(chosen)
        root.addView(button("Choisir une date"){
            val d=date?:LocalDate.now()
            DatePickerDialog(this,{_,y,m,day->date=LocalDate.of(y,m+1,day);chosen.text="Date : "+date!!.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))},d.year,d.monthValue-1,d.dayOfMonth).show()
        })
        root.addView(button("Ne pas saisir de date"){date=null;chosen.text="Date : valeur du modèle par défaut"})
        root.addView(button("Continuer"){confirmTask(title,date?.toString())}.apply{accent(this)})
        root.addView(button("Retour"){newTask(title)})
    }
    private fun confirmTask(title:String,date:String?){
        val connection=TaskVault.connection(this)?:run{settings();return}
        reset("Confirmer")
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root.addView(label("3 · Vérifier avant création",16f));root.addView(label(title,22f))
        root.addView(label(if(date==null)"Date : valeur du modèle" else "Date : "+LocalDate.parse(date).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))))
        root.addView(label("Le modèle par défaut de ta base Notion sera appliqué. Les autres champs et le contenu du modèle restent inchangés.",14f))
        val info=label("");root.addView(info)
        val confirm=button("Créer dans Notion"){
            if(writing)return@button
            writing=true;val g=generation;info.text="Vérification et création…"
            worker.execute{
                val result=runCatching{TaskApi(connection).createTask(title,date)}
                runOnUiThread{
                    writing=false
                    if(isFinishing||generation!=g)return@runOnUiThread
                    result.onSuccess{outcome->
                        if(!outcome.existed)NotionTasksWidget.request(this)
                        reset(if(outcome.existed)"Tâche existante" else "Tâche créée")
                        root.addView(label(outcome.task.title,22f))
                        root.addView(label(if(outcome.existed)"Cette tâche existe déjà : aucun doublon créé." else "Notion applique le modèle par défaut en arrière-plan."))
                        root.addView(button("Ouvrir dans Notion"){NotionTasksWidget.open(this,outcome.task)}.apply{accent(this)})
                        root.addView(button("Mes tâches"){show()})
                    }.onFailure{
                        info.text=TaskApi.message(it)+" Vérifie dans Notion avant de retenter une création."
                    }
                }
            }
        }
        accent(confirm);root.addView(confirm);root.addView(button("Retour"){if(!writing)dateStep(title)})
    }
    private fun assistantStep(title:String){
        val connection=TaskVault.connection(this)?:run{settings();return}
        reset("Avec ChatGPT")
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        root.addView(label("Donne quelques informations : le résultat attendu, une date, un contexte…",15f))
        val notes=EditText(this).apply{
            hint="Ex. préparer le cours, avant vendredi…";setText(title);setTextColor(0xfff5f7fb.toInt())
            setHintTextColor(0xffaeb9ca.toInt());background=this@NotionTasksActivity.background(0xff273747.toInt());setPadding(dp(12),dp(10),dp(12),dp(10))
            minLines=4;gravity=android.view.Gravity.TOP
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        root.addView(notes,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
        root.addView(label("Coccinelle prépare ta demande, sans transmettre automatiquement tes tâches existantes ni ton jeton. Envoie-la dans ta conversation avec ChatGPT.",13f))
        fun prompt()=notes.text.toString().trim().take(4000).let{n->
            if(n.isBlank())"" else "Aide-moi à créer une tâche dans ma base Notion de suivi (celle de Coccinelle). Vérifie les doublons, reprends le modèle de tâche par défaut et complète le nom, la date et les champs utiles à partir des informations ci-dessous. Si une information essentielle manque, demande-la-moi avant de créer.\n\n"+n
        }
        root.addView(button("Partager la demande"){val msg=prompt();if(msg.isBlank()){notes.error="Ajoute quelques informations.";return@button}
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,msg),"Envoyer à ChatGPT"))
        }.apply{accent(this)})
        root.addView(button("Copier la demande"){val msg=prompt();if(msg.isBlank()){notes.error="Ajoute quelques informations.";return@button}
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Demande de tâche",msg))
            Toast.makeText(this,"Demande copiée. Colle-la dans notre conversation ChatGPT.",Toast.LENGTH_LONG).show()
        })
        root.addView(button("Retour"){newTask(title)})
    }
    private fun settings(){
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        reset("Connexion Notion")
        val existing=TaskVault.connection(this)
        root.addView(label("Autorise uniquement la base de tâches et sa vue. Lecture pour consulter ; insertion pour créer une tâche à ta demande. Connexion directe à Notion, sans serveur intermédiaire. Jeton et cache chiffrés sur ce téléphone."))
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
    @Deprecated("Activity back callback") override fun onBackPressed(){if(writing)Toast.makeText(this,"Création en cours…",Toast.LENGTH_SHORT).show() else super.onBackPressed()}
    override fun onDestroy(){generation++;uiHandler.removeCallbacksAndMessages(null);worker.shutdownNow();super.onDestroy()}
}
