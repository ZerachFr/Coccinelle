package fr.deckandroid.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.time.LocalDate
import java.util.concurrent.Executors

class WeightActivity:Activity(){
    private val worker=Executors.newSingleThreadExecutor()
    private lateinit var root:LinearLayout
    private var busy=false
    private val bg=0xff162322.toInt()
    private val accent=0xff91e5c4.toInt()
    private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowCompat.getInsetsController(window,window.decorView).apply{isAppearanceLightStatusBars=false;isAppearanceLightNavigationBars=false}
        val conn=WeightVault.connection(this)
        if(conn==null)settings() else load(conn)
    }
    private fun shape(color:Int,corner:Int=14)=GradientDrawable().apply{setColor(color);cornerRadius=dp(corner).toFloat()}
    private fun reset(title:String){
        val scroll=ScrollView(this).apply{isFillViewport=true;setBackgroundColor(bg)}
        root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(10),dp(20),dp(14))}
        scroll.addView(root,android.widget.FrameLayout.LayoutParams(-1,-2))
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll){v,insets->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime=insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom));insets
        }
        ViewCompat.requestApplyInsets(scroll)
        val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL}
        top.addView(label(title,22f).apply{setTypeface(typeface,Typeface.BOLD)},LinearLayout.LayoutParams(0,-2,1f))
        val close=button("✕"){if(!busy)finish()};close.contentDescription="Fermer";top.addView(close,LinearLayout.LayoutParams(dp(54),dp(46)))
        root.addView(top)
    }
    private fun label(text:String,size:Float=15f)=TextView(this).apply{this.text=text;textSize=size;setTextColor(0xffecf7f3.toInt());setPadding(0,dp(9),0,dp(9))}
    private fun button(text:String,primary:Boolean=false,onClick:()->Unit)=Button(this).apply{
        this.text=text;isAllCaps=false;textSize=14f;minHeight=dp(46);setPadding(dp(12),0,dp(12),0)
        setTextColor(if(primary)0xff102b22.toInt() else 0xffe6f4ee.toInt())
        background=RippleDrawable(ColorStateList.valueOf(0x337ce5ca),shape(if(primary)accent else 0xff2b4540.toInt()),null)
        setOnClickListener{onClick()}
    }
    private fun addButton(text:String,primary:Boolean=false,onClick:()->Unit):Button{
        val b=button(text,primary,onClick);root.addView(b,LinearLayout.LayoutParams(-1,dp(48)).apply{topMargin=dp(9)});return b
    }
    private fun field(hint:String,value:String="",type:Int=InputType.TYPE_CLASS_TEXT)=EditText(this).apply{
        this.hint=hint;inputType=type;setSingleLine(true);setText(value)
        setTextColor(Color.WHITE);setHintTextColor(0xffa4bbb2.toInt());background=shape(0xff29413c.toInt());setPadding(dp(14),dp(12),dp(14),dp(12))
        root.addView(this,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6);bottomMargin=dp(6)})
    }
    private fun settings(){
        if(busy)return
        val old=WeightVault.connection(this);val taskToken=TaskVault.connection(this)?.token
        reset("Connexion du suivi")
        root.addView(label("Accès direct à Notion. Les identifiants et la dernière mesure restent sur ce téléphone. Le widget affichera la mesure sur l’écran d’accueil."))
        val source=field("Identifiant de source",old?.source.orEmpty())
        val template=field("Identifiant du modèle Mesure du poids",old?.template.orEmpty())
        val token=field(if(old!=null||taskToken!=null)"Jeton (laisser vide pour réutiliser)" else "Jeton Notion",type=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        if(old!=null||taskToken!=null)root.addView(label(if(old!=null)"Jeton du suivi déjà enregistré." else "Tu peux réutiliser le jeton des tâches Notion si la base de suivi lui est accessible.",13f))
        val msg=label("",13f);root.addView(msg)
        addButton("Vérifier et connecter",true){
            if(busy)return@addButton
            val sid=WeightFormat.id(source.text.toString())
            val tid=WeightFormat.id(template.text.toString())
            val secret=TaskFormat.cleanPaste(token.text.toString()).ifBlank{old?.token?:taskToken.orEmpty()}
            if(sid==null){source.error="Identifiant de source incorrect";return@addButton}
            if(tid==null){template.error="Identifiant du modèle incorrect";return@addButton}
            if(secret.length !in 10..512||secret.any{it.code !in 33..126}){token.error="Jeton requis ou invalide";return@addButton}
            if(old!=null&&WeightVault.snapshot(this).pending){msg.text="Une création précédente reste à vérifier dans Notion.";return@addButton}
            busy=true;msg.text="Vérification de la base et du modèle…"
            val conn=WeightConnection(secret,sid,tid)
            worker.execute{
                val result=runCatching{
                    val api=WeightApi(conn);api.validateTemplate()
                    val state=WeightSnapshot(api.latest(),System.currentTimeMillis())
                    WeightVault.save(applicationContext,conn,state);state
                }
                runOnUiThread{
                    busy=false;if(isDestroyed||isFinishing)return@runOnUiThread
                    result.onSuccess{state->
                        token.text.clear();WeightWidget.update(this);WeightWidget.schedule(this);render(conn,state,true)
                    }.onFailure{msg.text=WeightApi.message(it)}
                }
            }
        }
        if(old!=null){
            addButton("Retour"){load(old)}
            addButton("Déconnecter ce widget"){
                if(busy)return@addButton
                AlertDialog.Builder(this).setTitle("Déconnecter le suivi ?").setMessage("Efface seulement les réglages et le cache de ce widget, pas les pages Notion.")
                    .setNegativeButton("Annuler",null).setPositiveButton("Déconnecter"){_,_->
                        WeightWidget.stop(this);WeightVault.clear(this);WeightWidget.update(this);settings()
                    }.show()
            }
        }
    }
    private fun load(conn:WeightConnection){
        if(busy)return
        val cached=WeightVault.snapshot(this)
        if(cached.pending){render(conn,cached,false);return}
        busy=true
        render(conn,cached,false)
        val started=System.currentTimeMillis()
        worker.execute{
            val result=runCatching{WeightApi(conn).latest()}
            runOnUiThread{
                busy=false;if(isDestroyed||isFinishing)return@runOnUiThread
                if(WeightVault.connection(this)?.revision!=conn.revision)return@runOnUiThread
                result.onSuccess{
                    val state=WeightSnapshot(it,started)
                    WeightVault.refresh(this,conn.revision,state);WeightWidget.update(this)
                    render(conn,WeightVault.snapshot(this),true)
                }.onFailure{
                    WeightVault.refresh(this,conn.revision,cached.copy(error=WeightApi.message(it)))
                    WeightWidget.update(this);render(conn,WeightVault.snapshot(this),false)
                }
            }
        }
    }
    internal fun render(conn:WeightConnection,state:WeightSnapshot,ready:Boolean,initial:Int?=null,notice:String=""){
        reset("Nouvelle mesure")
        val today=LocalDate.now()
        if(state.pending){
            root.addView(label("Enregistrement à vérifier",21f))
            root.addView(label("Une création a été lancée sans confirmation certaine. Vérifie ta base Notion avant d’enregistrer une autre mesure, pour éviter un doublon."))
            state.latest?.let{measure->addButton("Ouvrir la dernière mesure connue"){open(measure.id)}}
            addButton("J’ai vérifié dans Notion"){
                if(busy)return@addButton
                AlertDialog.Builder(this).setTitle("Reprendre la saisie ?").setMessage("Lève le blocage local sans créer ni supprimer de page.")
                    .setNegativeButton("Annuler",null).setPositiveButton("Reprendre"){_,_->WeightVault.reject(this,conn.revision);load(conn)}.show()
            }
            return
        }
        val latest=state.latest
        val summary=label(if(latest!=null)"Dernière mesure · "+WeightFormat.dateLabel(latest.date) else "Aucune mesure connue",13f)
        summary.setTextColor(accent);root.addView(summary)
        root.addView(label(latest?.let{WeightFormat.display(it.tenths)+" kg"}?:"— kg",34f).apply{setTypeface(typeface,Typeface.BOLD)})
        root.addView(label("Aujourd’hui · "+WeightFormat.dateLabel(today.toString()),13f))
        val msg=label(if(notice.isNotEmpty())notice else if(busy)"Actualisation de la dernière mesure…" else state.error,13f)
        if(!ready){root.addView(msg);if(!busy){addButton("Réessayer",true){load(conn)};addButton("Paramètres de connexion"){settings()}};return}
        root.addView(label("Valeur à enregistrer",18f))
        val value=field("Ex. 70,0", "",InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        value.keyListener=android.text.method.DigitsKeyListener.getInstance("0123456789,.")
        value.setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        value.setText((initial?:latest?.tenths)?.let(WeightFormat::display).orEmpty())
        value.textSize=30f;value.gravity=Gravity.CENTER
        val rangeLabel=label(if(latest==null)"Première mesure : saisis la valeur à la main." else "Ajuster de −2 à +2 kg · pas de 0,1",13f)
        root.addView(rangeLabel)
        val seek=SeekBar(this).apply{max=40;progress=20;isEnabled=latest!=null;progressTintList=ColorStateList.valueOf(accent);thumbTintList=ColorStateList.valueOf(accent);contentDescription="Ajustement de la mesure"}
        root.addView(seek,LinearLayout.LayoutParams(-1,dp(48)))
        if(latest!=null){
            val bounds=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
            bounds.addView(label("−2,0"),LinearLayout.LayoutParams(0,-2,1f))
            bounds.addView(label("0").apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(0,-2,1f))
            bounds.addView(label("+2,0").apply{gravity=Gravity.END},LinearLayout.LayoutParams(0,-2,1f))
            root.addView(bounds)
            val steps=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            fun step(delta:Int){
                val current=WeightFormat.parse(value.text.toString())?:latest.tenths
                val next=(current+delta).coerceIn(1,10000);value.setText(WeightFormat.display(next));value.setSelection(value.length())
            }
            steps.addView(button("− 0,1"){step(-1)},LinearLayout.LayoutParams(0,dp(44),1f).apply{marginEnd=dp(5)})
            steps.addView(button("+ 0,1"){step(1)},LinearLayout.LayoutParams(0,dp(44),1f).apply{marginStart=dp(5)})
            root.addView(steps)
        }
        root.addView(msg)
        val save=addButton("Enregistrer dans Notion",true){
            if(busy)return@addButton
            val n=WeightFormat.parse(value.text.toString())
            if(n==null){value.error="Valeur positive, avec au plus une décimale";return@addButton}
            if(latest?.date==today.toString()){
                AlertDialog.Builder(this).setTitle("Une mesure existe déjà aujourd’hui")
                    .setMessage("Une nouvelle page sera ajoutée. Le graphique Notion peut additionner plusieurs mesures d’une même journée. Continuer ?")
                    .setNegativeButton("Annuler",null).setPositiveButton("Ajouter"){_,_->save(conn,n,today,latest?.id)}.show()
            }else save(conn,n,today,latest?.id)
        }
        fun sync(){
            val n=WeightFormat.parse(value.text.toString());save.isEnabled=n!=null&&!busy
            if(latest!=null&&n!=null){
                seek.progress=(20+n-latest.tenths).coerceIn(0,40)
                rangeLabel.text=if(kotlin.math.abs(n-latest.tenths)>20)"Saisie manuelle hors plage du curseur" else "Ajuster de −2 à +2 kg · pas de 0,1"
            }
        }
        value.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){sync()}
            override fun afterTextChanged(s:Editable?){}
        })
        seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onStartTrackingTouch(bar:SeekBar){}
            override fun onStopTrackingTouch(bar:SeekBar){}
            override fun onProgressChanged(bar:SeekBar,progress:Int,fromUser:Boolean){
                if(fromUser&&latest!=null){value.setText(WeightFormat.display(WeightFormat.fromSlider(latest.tenths,progress)));value.setSelection(value.length())}
            }
        })
        sync()
        addButton("Actualiser"){if(!busy)load(conn)}
        addButton("Paramètres"){if(!busy)settings()}
    }
    private fun save(conn:WeightConnection,value:Int,date:LocalDate,knownId:String?){
        if(busy)return
        busy=true;reset("Enregistrement…")
        root.addView(label(WeightFormat.display(value)+" kg",34f));root.addView(label("Une nouvelle page sera ajoutée dans Notion."))
        worker.execute{
            val api=WeightApi(conn)
            var submitted=false
            val result=runCatching{
                // Read before issuing the write to avoid using a stale baseline or silently adding a duplicate.
                val fresh=api.latest()
                if(fresh?.id!=knownId){
                    WeightVault.refresh(applicationContext,conn.revision,WeightSnapshot(fresh,System.currentTimeMillis()))
                    return@runCatching null
                }
                if(!WeightVault.begin(applicationContext,conn.revision))throw IllegalStateException()
                submitted=true
                val measure=api.create(value,date)
                WeightVault.finish(applicationContext,conn.revision,measure)
                measure
            }
            if(result.isFailure&&submitted&&WeightApi.definiteRejection(result.exceptionOrNull()!!))WeightVault.reject(applicationContext,conn.revision)
            WeightWidget.update(applicationContext)
            runOnUiThread{
                busy=false;if(isDestroyed||isFinishing)return@runOnUiThread
                result.onSuccess{m->
                    if(m==null){render(conn,WeightVault.snapshot(this),true,value,"Une mesure a changé dans Notion. Vérifie la dernière valeur avant de confirmer.");return@onSuccess}
                    reset("Enregistré")
                    root.addView(label(WeightFormat.display(m.tenths)+" kg",38f).apply{setTypeface(typeface,Typeface.BOLD)})
                    root.addView(label("Nouvelle page créée le "+WeightFormat.dateLabel(m.date)+". Notion complète le modèle en arrière-plan."))
                    addButton("Fermer",true){finish()}
                    addButton("Ouvrir dans Notion"){open(m.id)}
                }.onFailure{e->
                    val state=WeightVault.snapshot(this)
                    if(state.pending)render(conn,state,false)
                    else render(conn,state,true,value,WeightApi.message(e))
                }
            }
        }
    }
    private fun open(id:String){runCatching{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.notion.so/"+id.replace("-",""))))}}
    override fun onDestroy(){worker.shutdown();super.onDestroy()}
}
