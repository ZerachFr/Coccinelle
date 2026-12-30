package fr.deckandroid.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Base64
import androidx.core.graphics.PathParser
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Page icons stay local. No Notion credential or task data is sent to any icon host. */
internal object TaskIcons {
    private const val SIZE=32
    private val colors=setOf("gray","lightgray","brown","yellow","orange","green","blue","purple","pink","red")
    fun emoji(icon:JSONObject?)=if(icon?.optString("type")=="emoji")icon.optString("emoji").takeIf{it.length in 1..40&&!it.any(Char::isISOControl)}.orEmpty() else ""
    fun url(icon:JSONObject?):String {
        if(icon==null)return ""
        val type=icon.optString("type")
        if(type=="icon"){
            val obj=icon.optJSONObject("icon")?:return ""
            val name=obj.optString("name");val color=obj.optString("color","gray")
            if(!name.matches(Regex("[a-z0-9_-]{1,100}"))||color !in colors)return ""
            return "https://www.notion.so/icons/${name}_${color}.svg"
        }
        if(type !in setOf("external","file","custom_emoji"))return ""
        return icon.optJSONObject(type)?.optString("url")?.takeIf(::allowed).orEmpty()
    }
    private fun native(u:URI)=u.host in setOf("www.notion.so","notion.so","www.notion.com","notion.com") &&
        u.path?.matches(Regex("/icons/[a-zA-Z0-9_-]{1,130}\\.svg"))==true && u.rawQuery==null
    fun allowed(raw:String):Boolean=runCatching {
        if(raw.length>4096)return false
        val u=URI(raw);val host=u.host?.lowercase()?:return false
        if(u.scheme!="https"||u.userInfo!=null||u.port !in setOf(-1,443)||u.fragment!=null||u.path.orEmpty().split("/").any{it==".."||it=="."})return false
        if(native(u))return true
        val domains=setOf("notion-static.com","notionusercontent.com")
        val own=domains.any{host==it||host.endsWith("."+it)}
        val s3=host.matches(Regex("(?:s3(?:[.-][a-z0-9-]+)?\\.amazonaws\\.com)")) &&
            (u.path.orEmpty().startsWith("/public.notion-static.com/")||u.path.orEmpty().startsWith("/secure.notion-static.com/"))
        val bucket=host.matches(Regex("(?:public|secure)\\.notion-static\\.com\\.s3(?:[.-][a-z0-9-]+)?\\.amazonaws\\.com"))
        own||s3||bucket
    }.getOrDefault(false)
    // Only the simple, first-party icon glyph SVG subset is rendered. No scripts, external references or XML entities.
    internal fun nativeBitmap(bytes:ByteArray):Bitmap?=runCatching {
        val svg=Jsoup.parse(String(bytes,Charsets.UTF_8),"",Parser.xmlParser()).selectFirst("svg")?:return null
        if(svg.select("script, image, use, foreignObject, style").isNotEmpty())return null
        val box=svg.attr("viewBox").ifBlank{svg.attr("viewbox")}.trim().split(Regex("[ ,]+")).mapNotNull{it.toFloatOrNull()}
        if(box.size!=4||box.any{!it.isFinite()||kotlin.math.abs(it)>4096}||box[2]<=0||box[3]<=0)return null
        val nodes=svg.select("path")
        if(nodes.isEmpty()||nodes.size>64)return null
        val b=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(b);val scale=SIZE/maxOf(box[2],box[3])
        canvas.translate((SIZE-box[2]*scale)/2,(SIZE-box[3]*scale)/2)
        canvas.scale(scale,scale);canvas.translate(-box[0],-box[1])
        fun attr(e:org.jsoup.nodes.Element,k:String):String {
            var n:org.jsoup.nodes.Element?=e
            while(n!=null){if(n.hasAttr(k))return n.attr(k);if(n==svg)break;n=n.parent()}
            return ""
        }
        fun color(v:String):Int=runCatching {
            val value=if(v.isBlank()||v=="currentColor")"#C5D0DF" else if(v.length==4&&v.startsWith("#"))"#"+v.substring(1).map{""+it+it}.joinToString("") else v
            val c=Color.parseColor(value)
            if(Color.red(c)<65&&Color.green(c)<65&&Color.blue(c)<65)0xffc5d0df.toInt() else c
        }.getOrDefault(0xffc5d0df.toInt())
        for(node in nodes){
            val data=node.attr("d");if(data.length !in 1..16000)return null
            val path=PathParser.createPathFromPathData(data)?:return null
            if(attr(node,"fill-rule")=="evenodd")path.fillType=Path.FillType.EVEN_ODD
            val fill=attr(node,"fill");val stroke=attr(node,"stroke")
            if(fill!="none")canvas.drawPath(path,Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color(fill)})
            if(stroke.isNotBlank()&&stroke!="none")canvas.drawPath(path,Paint(Paint.ANTI_ALIAS_FLAG).apply{
                this.color=color(stroke);style=Paint.Style.STROKE;strokeWidth=attr(node,"stroke-width").toFloatOrNull()?.coerceIn(0.1f,20f)?:1f
                strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND
            })
        }
        b
    }.getOrNull()
    private fun raster(bytes:ByteArray):Bitmap? {
        val info=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,info)
        if(info.outWidth !in 1..2048||info.outHeight !in 1..2048)return null
        var sample=1
        while(maxOf(info.outWidth,info.outHeight)/sample>SIZE*2)sample*=2
        val image=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})?:return null
        val scale=SIZE.toFloat()/maxOf(image.width,image.height)
        return Bitmap.createScaledBitmap(image,(image.width*scale).toInt().coerceAtLeast(1),(image.height*scale).toInt().coerceAtLeast(1),true)
    }
    private fun download(raw:String):String=runCatching {
        if(!allowed(raw))return ""
        val url=URL(raw);val c=url.openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects=false;c.connectTimeout=1800;c.readTimeout=1800
            c.setRequestProperty("Accept","image/*")
            if(c.responseCode !in 200..299||c.contentLength>200_000)return ""
            val bytes=c.inputStream.use{input->
                val out=ByteArrayOutputStream();val buffer=ByteArray(4096)
                while(true){val n=input.read(buffer);if(n<0)break;if(out.size()+n>200_000)return "";out.write(buffer,0,n)}
                out.toByteArray()
            }
            val image=if(native(URI(raw)))nativeBitmap(bytes) else raster(bytes)
            if(image==null)return ""
            val out=ByteArrayOutputStream();image.compress(Bitmap.CompressFormat.PNG,100,out)
            Base64.encodeToString(out.toByteArray(),Base64.NO_WRAP).takeIf{it.length<=8000}.orEmpty()
        }finally{c.disconnect()}
    }.getOrDefault("")
    // Bounded optional downloads: a failed icon must never prevent listing a task.
    fun enrich(rows:List<NotionTask>,stop:()->Boolean={false}):List<NotionTask>{
        val start=android.os.SystemClock.elapsedRealtime();val cache=mutableMapOf<String,String>()
        return rows.map{task->
            val url=task.iconUrl
            val image=if(url.isBlank()||stop())"" else cache[url]?:if(android.os.SystemClock.elapsedRealtime()-start<10000&&cache.size<30){
                download(url).also{cache[url]=it}
            }else ""
            task.copy(iconImage=image,iconUrl="")
        }
    }
    fun bitmap(task:NotionTask?):Bitmap? {
        if(task==null)return null
        if(task.emoji.isNotBlank()){
            val b=Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888)
            val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textSize=29f;color=Color.WHITE;textAlign=Paint.Align.CENTER}
            val measure=paint.measureText(task.emoji)
            if(measure>SIZE)paint.textSize*=SIZE/measure
            val metrics=paint.fontMetrics
            Canvas(b).drawText(task.emoji,SIZE/2f,SIZE/2f-(metrics.ascent+metrics.descent)/2,paint)
            return b
        }
        return runCatching {
            if(task.iconImage.isBlank()||task.iconImage.length>8000)return null
            val bytes=Base64.decode(task.iconImage,Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes,0,bytes.size)?.takeIf{it.width<=SIZE&&it.height<=SIZE}
        }.getOrNull()
    }
}
