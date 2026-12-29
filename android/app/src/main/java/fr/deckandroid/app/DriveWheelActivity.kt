package fr.deckandroid.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.*

class DriveWheelActivity:ComponentActivity(){
    companion object { const val EXTRA_SECTOR="drive_wheel_sector" }
    private lateinit var apps:DriveWheelApps
    private lateinit var panel:LinearLayout
    private lateinit var wheel:FrameLayout
    private lateinit var header:TextView
    private lateinit var guidance:TextView
    private lateinit var controls:LinearLayout
    private var sector:DriveSector?=null
    private var page=0
    private val handler=Handler(Looper.getMainLooper())
    private var hold:Runnable?=null
    private var dwellIndex:Int?=null
    private var dwellStart=0L
    private var gestureRing:WheelRingView?=null
    private var heldView:View?=null
    private var oldW=0;private var oldH=0
    private fun dp(value:Float)=value*resources.displayMetrics.density
    private fun px(value:Float)=dp(value).roundToInt()
    private fun color(id:Int)=ContextCompat.getColor(this,id)
    private fun rounded(fill:Int,stroke:Int=color(R.color.media_outline),radius:Float=22f)=GradientDrawable().apply{
        setColor(fill);setStroke(px(1f).coerceAtLeast(1),stroke);cornerRadius=dp(radius)
    }
    private fun label(text:String,size:Float,bold:Boolean=false)=TextView(this).apply{
        this.text=text;textSize=size;setTextColor(color(R.color.media_text));gravity=Gravity.CENTER
        if(bold)setTypeface(null,android.graphics.Typeface.BOLD)
    }
    private fun compactButton(text:String,tagName:String,action:()->Unit)=TextView(this).apply{
        this.text=text;textSize=14f;gravity=Gravity.CENTER;setTextColor(color(R.color.media_text))
        minHeight=px(48f);setPadding(px(12f),0,px(12f),0);background=rounded(color(R.color.media_selected))
        tag=tagName;contentDescription=text;isFocusable=true;isClickable=true;setOnClickListener{action()}
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window,false)
        apps=DriveWheelApps(this)
        sector=DriveSector.fromKey(savedInstanceState?.getString("sector") ?: intent.getStringExtra(EXTRA_SECTOR))
        page=savedInstanceState?.getInt("page") ?: 0
        panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(color(R.color.media_surface));setPadding(px(10f),px(6f),px(10f),px(6f))}
        ViewCompat.setOnApplyWindowInsetsListener(panel){v,insets ->
            val bars=insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left+px(10f),bars.top+px(6f),bars.right+px(10f),bars.bottom+px(6f));insets
        }
        val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;orientation=LinearLayout.HORIZONTAL}
        top.addView(compactButton("‹ Retour","drive_back"){back()},LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,px(48f)))
        header=label("",19f,true)
        top.addView(header,LinearLayout.LayoutParams(0,px(48f),1f))
        panel.addView(top)
        panel.addView(label("À utiliser uniquement à l’arrêt",12f).apply{setTextColor(color(R.color.media_muted))})
        wheel=FrameLayout(this).apply{tag="drive_wheel_surface";clipChildren=true;clipToPadding=true}
        panel.addView(wheel,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        controls=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER;setPadding(0,px(3f),0,0)}
        panel.addView(controls,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))
        guidance=label("",12f).apply{setLines(2);ellipsize=android.text.TextUtils.TruncateAt.END;setTextColor(color(R.color.media_muted));setPadding(px(8f),px(6f),px(8f),px(4f))}
        panel.addView(guidance)
        wheel.addOnLayoutChangeListener{_,left,topEdge,right,bottom,_,_,_,_ ->
            val w=right-left;val h=bottom-topEdge
            if (w>0 && h>0 && (w!=oldW || h!=oldH)) {
                oldW=w;oldH=h
                // Rendering inside the layout pass can leave newly added children unmeasured.
                // Post until after this frame so the wheel is laid out and fully touchable.
                wheel.post { if(!isFinishing && !isDestroyed){cancelGesture();render()} }
            }
        }
        setContentView(panel)
        onBackPressedDispatcher.addCallback(this,object:OnBackPressedCallback(true){override fun handleOnBackPressed(){back()}})
        render()
    }
    override fun onResume(){super.onResume();if(::wheel.isInitialized){render();DriveWheelWidget.refresh(this)}}
    override fun onPause(){cancelGesture();super.onPause()}
    override fun onDestroy(){cancelGesture();super.onDestroy()}
    override fun onSaveInstanceState(outState:Bundle){outState.putString("sector",sector?.key);outState.putInt("page",page);super.onSaveInstanceState(outState)}
    private fun back(){cancelGesture();if(sector!=null){sector=null;page=0;render()}else finish()}
    private fun show(kind:DriveSector,index:Int=0){cancelGesture();sector=kind;page=index;render()}
    private fun refresh(){cancelGesture();render();DriveWheelWidget.refresh(this)}
    private fun render(){
        if(!::wheel.isInitialized)return
        header.text=sector?.label ?: "Roue de mobilité"
        controls.removeAllViews()
        val kind=sector
        if(kind==null){
            guidance.text="Effleure un secteur, ou pars du centre et maintiens 0,7 s."
            controls.addView(compactButton("Fermer","drive_close"){finish()})
        }else{
            val all=apps.entries(kind);val count=DriveWheelCatalog.pageCount(all);page=page.coerceIn(0,count-1)
            if(count>1){
                controls.addView(compactButton("‹","drive_prev"){page--;render()}.apply{isEnabled=page>0;alpha=if(isEnabled)1f else .35f})
                controls.addView(label("${page+1} / $count",13f),LinearLayout.LayoutParams(0,px(48f),1f))
                controls.addView(compactButton("›","drive_next"){page++;render()}.apply{isEnabled=page<count-1;alpha=if(isEnabled)1f else .35f})
            }
            controls.addView(compactButton("Gérer","drive_manage"){manage(kind)},LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,px(48f)).apply{leftMargin=px(5f)})
            guidance.text="Effleure une application, ou pars du centre et maintiens 0,7 s."
        }
        if(wheel.width<=0 || wheel.height<=0)return
        wheel.removeAllViews()
        if(kind==null){
            val kinds=DriveSector.entries
            val tiles=kinds.map{ k ->
                tile(k.shortLabel,k.glyph,emptyList(),true,k).apply{
                    tag="drive_sector_${k.key}";contentDescription=k.label;setOnClickListener{show(k)}
                }
            }
            renderRing(tiles,"◎","Glisser",false){index -> show(kinds[index])}
        }else{
            val entries=DriveWheelCatalog.page(apps.entries(kind),page)
            val tiles=entries.map{ e ->
                val target=apps.resolve(e)
                tile(e.label,e.label.take(1).uppercase(java.util.Locale.ROOT),listOfNotNull(target),target!=null).apply{
                    tag="drive_app_${e.id}";contentDescription=if(target==null)"${e.label} · non disponible" else e.label
                    setOnClickListener{choose(e)}
                }
            }
            if(tiles.isEmpty()){wheel.addView(label("Aucun raccourci. Utilise Gérer pour en ajouter.",15f),match())}
            else renderRing(tiles,kind.glyph,"Retour",true){index -> choose(entries[index])}
        }
        wheel.requestLayout();wheel.invalidate()
    }
    private fun match()=FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
    private fun renderRing(tiles:List<View>,glyph:String,title:String,hasBack:Boolean,action:(Int)->Unit){
        val geometry=DriveWheelGeometry.place(wheel.width.toFloat(),wheel.height.toFloat(),tiles.size,resources.displayMetrics.density)
        if(geometry==null){grid(tiles);return}
        val layer=WheelTouchLayer(this).apply{tag="drive_annulus"}
        val ring=WheelRingView(this,geometry,tiles.size)
        layer.addView(ring,match())
        // No floating backgrounds: icons and labels sit inside the contiguous sectors.
        tiles.forEach{it.background=null}
        addTiles(layer,tiles,geometry)
        center(layer,geometry,glyph,title,if(hasBack)({back()})else null)
        wheel.addView(layer,match())
        installGesture(layer,geometry,ring,tiles,hasBack,action)
    }
    private fun tile(text:String,glyph:String,targets:List<DriveLaunchTarget>,active:Boolean,kind:DriveSector?=null):LinearLayout {
        return LinearLayout(this).apply{
            orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;setPadding(px(4f),px(4f),px(4f),px(3f))
            background=rounded(color(R.color.media_panel),color(R.color.media_outline),23f)
            isClickable=true;isFocusable=true
            val icons=LinearLayout(context).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER}
            targets.forEach{target->apps.icon(target)?.let{icon ->
                icons.addView(ImageView(context).apply{setImageDrawable(icon);scaleType=ImageView.ScaleType.FIT_CENTER;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO},
                    LinearLayout.LayoutParams(px(28f),px(28f)).apply{leftMargin=px(1f);rightMargin=px(1f)})
            }}
            if(kind!=null)icons.addView(DriveSectorIcon(context,kind),LinearLayout.LayoutParams(px(32f),px(32f)))
            else if(icons.childCount==0)icons.addView(label(glyph,24f,true).apply{setTextColor(color(R.color.media_accent))})
            addView(icons,LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,px(30f)))
            addView(label(text,11.5f,true).apply{maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO})
            if(!active)alpha=.62f
        }
    }
    private fun addTiles(container:FrameLayout,tiles:List<View>,placement:WheelPlacement){
        tiles.zip(placement.rects).forEach{(tile,rect)->
            container.addView(tile,FrameLayout.LayoutParams(rect.width.roundToInt(),rect.height.roundToInt()).apply{leftMargin=rect.x.roundToInt();topMargin=rect.y.roundToInt()})
        }
    }
    private fun center(container:FrameLayout,placement:WheelPlacement,glyph:String,text:String,action:(()->Unit)?=null):View{
        val size=(placement.inner*1.72f).roundToInt()
        val view=label("$glyph\n$text",12f,true).apply{
            background=rounded(color(R.color.media_surface),color(R.color.media_outline),60f)
            tag="drive_center_handle"
            contentDescription=if(action!=null)"Retour ou glisser pour sélectionner" else "Glisser depuis le centre pour choisir une direction"
            if(action!=null){isClickable=true;isFocusable=true;setOnClickListener{action()}}
            else importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        container.addView(view,FrameLayout.LayoutParams(size,size).apply{leftMargin=(placement.center.x-size/2).roundToInt();topMargin=(placement.center.y-size/2).roundToInt()})
        return view
    }
    /** Small landscape/multi-window fallback has exactly the same accessible app choices. */
    private fun grid(tiles:List<View>){
        val scroll=ScrollView(this).apply{isFillViewport=true}
        val container=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER}
        tiles.chunked(2).forEach{pair->
            val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER}
            pair.forEach{tile->row.addView(tile,LinearLayout.LayoutParams(0,px(82f),1f).apply{setMargins(px(4f),px(4f),px(4f),px(4f))})}
            container.addView(row,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        scroll.addView(container,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT));wheel.addView(scroll,match())
    }
    private fun installGesture(layer:View,placement:WheelPlacement,ring:WheelRingView,tiles:List<View>,hasBack:Boolean,action:(Int)->Unit){
        var pointer=-1
        var centerOrigin=false
        var tapIndex:Int?=null
        var centerTap=false
        var moved=false
        var downX=0f;var downY=0f;var downTime=0L
        fun resetDwell(){
            hold?.let(handler::removeCallbacks);hold=null;dwellIndex=null
            ring.selected=-1;ring.progress=0f;ring.invalidate()
        }
        fun complete(index:Int){
            cancelGesture()
            layer.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            action(index)
        }
        layer.setOnTouchListener{v,event ->
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN->{
                    cancelGesture()
                    pointer=event.getPointerId(0);heldView=v;gestureRing=ring
                    downX=event.x;downY=event.y;downTime=SystemClock.uptimeMillis()
                    moved=false
                    centerOrigin=DriveWheelGeometry.isCenter(placement,event.x,event.y)
                    centerTap=centerOrigin && hasBack
                    tapIndex=DriveWheelGeometry.hit(placement,event.x,event.y)
                    ring.selected=tapIndex ?: -1;ring.progress=0f;ring.invalidate()
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE->{
                    if(heldView!=v || pointer!=event.getPointerId(0)||event.pointerCount!=1){cancelGesture();true}
                    else {
                        if(hypot(event.x-downX,event.y-downY)>dp(12f)){moved=true;centerTap=false}
                        val next=DriveWheelGeometry.hit(placement,event.x,event.y)
                        if(!centerOrigin){
                            if(next!=tapIndex||moved){tapIndex=null;ring.selected=-1;ring.invalidate()}
                        }else if(next!=dwellIndex){
                            resetDwell()
                            dwellIndex=next;dwellStart=SystemClock.uptimeMillis()
                            if(next!=null){
                                ring.selected=next;ring.invalidate()
                                guidance.text="Maintiens vers ${tiles[next].contentDescription} pour valider"
                                val tick=object:Runnable{
                                    override fun run(){
                                        if(heldView!=v || dwellIndex!=next)return
                                        ring.progress=((SystemClock.uptimeMillis()-dwellStart).toFloat()/DriveWheelGeometry.HOLD_MS).coerceIn(0f,1f)
                                        ring.invalidate()
                                        if(ring.progress>=1f)complete(next)
                                        else handler.postDelayed(this,16L)
                                    }
                                }
                                hold=tick;handler.post(tick)
                            }else guidance.text="Reviens au centre ou choisis un secteur."
                        }
                        true
                    }
                }
                MotionEvent.ACTION_UP->{
                    val valid=heldView==v && pointer==event.getPointerId(0)
                    val shortTap=valid && !moved && SystemClock.uptimeMillis()-downTime < DriveWheelGeometry.HOLD_MS
                    val choice=tapIndex?.takeIf{shortTap && DriveWheelGeometry.hit(placement,event.x,event.y)==it}
                    val goBack=shortTap && centerTap && DriveWheelGeometry.isCenter(placement,event.x,event.y)
                    cancelGesture();v.parent?.requestDisallowInterceptTouchEvent(false)
                    if(choice!=null)action(choice)
                    else if(goBack)back()
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL->{cancelGesture();v.parent?.requestDisallowInterceptTouchEvent(false);true}
                else->true
            }
        }
    }
    private fun cancelGesture(){
        hold?.let(handler::removeCallbacks);hold=null
        heldView?.parent?.requestDisallowInterceptTouchEvent(false);heldView=null
        gestureRing?.let{it.selected=-1;it.progress=0f;it.invalidate()};gestureRing=null;dwellIndex=null
        if(::guidance.isInitialized)guidance.text=if(sector==null)
            "Effleure un secteur, ou pars du centre et maintiens 0,7 s."
        else "Effleure une application, ou pars du centre et maintiens 0,7 s."
    }
    private fun choose(entry:DriveEntry){
        if(apps.launch(entry)){finish();return}
        AlertDialog.Builder(this).setTitle(entry.label).setMessage("Cette application n’est pas installée ou son raccourci a changé. Aucun lancement effectué.")
            .setPositiveButton("Associer une application"){_,_->picker(entry.sector,entry)}.setNegativeButton("Annuler",null).show()
    }
    private fun manage(kind:DriveSector){
        val entries=apps.entries(kind)
        val labels=entries.map{e->"${e.label} · ${apps.resolve(e)?.label ?: "non disponible"}"}+listOf("+ Ajouter une application")
        AlertDialog.Builder(this).setTitle("Gérer ${kind.label}").setItems(labels.toTypedArray()){_,which ->
            if(which==entries.size)picker(kind,null) else {
                val entry=entries[which]
                val actions=if(entry.custom)arrayOf("Associer une autre application","Retirer ce raccourci") else arrayOf("Associer une autre application","Rétablir l’application officielle")
                AlertDialog.Builder(this).setTitle(entry.label).setItems(actions){_,choice ->
                    if(choice==0)picker(kind,entry) else {runCatching{if(entry.custom)apps.remove(entry)else apps.reset(entry)}.onFailure{errorToast()};refresh()}
                }.setNegativeButton("Annuler",null).show()
            }
        }.setNegativeButton("Fermer",null).show()
    }
    private fun picker(kind:DriveSector,entry:DriveEntry?){
        // A deliberate local choice; never launch a similarly named app automatically.
        val options=apps.choices()
        if(options.isEmpty()){Toast.makeText(this,"Aucune application accessible sur cet appareil",Toast.LENGTH_LONG).show();return}
        val input=EditText(this).apply{hint="Rechercher une application";setSingleLine(true)}
        val list=ListView(this)
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(px(14f),px(4f),px(14f),0)}
        box.addView(input);box.addView(list,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,px(320f)))
        var shown=options
        fun update(q:String){shown=options.filter{it.label.contains(q,true)||it.component.packageName.contains(q,true)}
            list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,shown.map{"${it.label}\n${it.component.packageName}"})}
        val dialog=AlertDialog.Builder(this).setTitle("Choisir une application installée").setView(box).setNegativeButton("Annuler",null).create()
        input.addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){update(s?.toString().orEmpty())}
            override fun afterTextChanged(s:android.text.Editable?){}
        })
        update("")
        list.setOnItemClickListener{_,_,position,_->
            val target=shown.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            AlertDialog.Builder(this).setTitle("Confirmer cette application").setMessage("${target.label}\n${target.component.packageName}\n\nL’association ne lance pas l’application.")
                .setPositiveButton("Associer"){_,_->
                    runCatching{if(entry!=null)apps.setOverride(entry,target) else if(!apps.add(kind,target))Toast.makeText(this,"Application déjà présente ou limite atteinte.",Toast.LENGTH_LONG).show()}.onFailure{errorToast()}
                    refresh()
                }.setNegativeButton("Annuler",null).show()
        }
        dialog.show()
    }
    private fun errorToast(){Toast.makeText(this,"Impossible d’enregistrer ce raccourci.",Toast.LENGTH_LONG).show()}
}

/** Touches use the exact annular geometry rather than rectangular icon bounds.
 * Child labels remain accessible and individually actionable through accessibility services. */
private class WheelTouchLayer(context:Context):FrameLayout(context){
    override fun onInterceptTouchEvent(ev:MotionEvent)=true
}

/** A continuous translucent annulus with thin radial separators. */
private class WheelRingView(context:Context,private val placement:WheelPlacement,private val count:Int):View(context){
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    var selected=-1
    var progress=0f
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(canvas:Canvas){
        super.onDraw(canvas)
        val cx=placement.center.x;val cy=placement.center.y
        val density=resources.displayMetrics.density
        val outer=placement.outer;val inner=placement.inner
        val outerRect=RectF(cx-outer,cy-outer,cx+outer,cy+outer)
        val innerRect=RectF(cx-inner,cy-inner,cx+inner,cy+inner)
        val step=360f/count.coerceAtLeast(1);val gap=DriveWheelGeometry.HALF_GAP
        repeat(count){i ->
            val start=-90f+i*step-step/2+gap;val span=step-2*gap
            val path=Path().apply{arcTo(outerRect,start,span,true);arcTo(innerRect,start+span,-span);close()}
            paint.style=Paint.Style.FILL;paint.color=ContextCompat.getColor(context,if(i==selected)R.color.media_accent else R.color.media_selected)
            paint.alpha=if(i==selected)130 else 185;canvas.drawPath(path,paint)
            if(i==selected&&progress>0f){
                val r=inner+(outer-inner)*progress
                val fill=RectF(cx-r,cy-r,cx+r,cy+r)
                val segment=Path().apply{arcTo(fill,start,span,true);arcTo(innerRect,start+span,-span);close()}
                paint.alpha=210;canvas.drawPath(segment,paint)
                // Radial arrow travels outward as the sector validates.
                canvas.save();canvas.rotate(-90f+i*step,cx,cy)
                val arrowX=cx+r-7*density
                val arrow=Path().apply{moveTo(arrowX,cy);lineTo(arrowX-10*density,cy-7*density);lineTo(arrowX-10*density,cy+7*density);close()}
                paint.color=ContextCompat.getColor(context,R.color.media_text);paint.alpha=255;canvas.drawPath(arrow,paint);canvas.restore()
            }
            paint.style=Paint.Style.STROKE;paint.color=ContextCompat.getColor(context,if(i==selected)R.color.media_accent else R.color.media_outline)
            paint.alpha=if(i==selected)255 else 150;paint.strokeWidth=.75f*density;canvas.drawPath(path,paint)
        }
    }
}

/** Consistent 24-unit rounded line glyphs rather than a mixture of text and vendor logos. */
private class DriveSectorIcon(context:Context,private val sector:DriveSector):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeWidth=1.75f;style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
    init{importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO}
    override fun onDraw(canvas:Canvas){
        val scale=min(width,height)/24f
        canvas.save();canvas.translate((width-24*scale)/2,(height-24*scale)/2);canvas.scale(scale,scale)
        p.color=ContextCompat.getColor(context,R.color.media_accent)
        fun path(vararg xy:Float){val q=Path();q.moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)q.lineTo(xy[i],xy[i+1]);canvas.drawPath(q,p)}
        fun circle(x:Float,y:Float,r:Float)=canvas.drawCircle(x,y,r,p)
        when(sector){
            DriveSector.GPS->{path(4f,11f,21f,3f,13f,20f,11f,13f,4f,11f)}
            DriveSector.VEHICLES->{path(3f,16f,3f,11f,6f,6f,18f,6f,21f,11f,21f,16f,3f,16f);path(3f,11f,21f,11f);circle(7f,17f,2f);circle(17f,17f,2f)}
            DriveSector.PARKING->{canvas.drawRoundRect(3f,3f,21f,21f,4f,4f,p);path(9f,17f,9f,7f,13f,7f,16f,9f,16f,11f,13f,13f,9f,13f)}
            DriveSector.FIND->{circle(10f,9f,6f);path(14f,14f,21f,21f);path(11f,4f,7f,10f,11f,10f,9f,14f)}
            DriveSector.NETWORKS->{path(13f,2f,5f,13f,11f,13f,10f,22f,19f,10f,13f,10f,13f,2f)}
            DriveSector.SERVICES->{circle(12f,12f,9f);path(7f,12f,17f,12f);path(12f,7f,12f,17f)}
        };canvas.restore()
    }
}
