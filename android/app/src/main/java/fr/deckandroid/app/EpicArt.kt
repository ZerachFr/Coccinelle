package fr.deckandroid.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Only public offer artwork. Small cached JPEGs; the widget never performs network IO on a tap. */
internal object EpicArt {
    private const val WIDTH=256
    private const val HEIGHT=96
    private const val MAX_IMAGES=8
    private const val LIMIT=5*1024*1024
    private const val BLOCK_MS=6*60*60*1000L
    private fun directory(c:Context)=File(c.cacheDir,"epic-art-v1")
    private fun file(c:Context,url:String)=File(directory(c),MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(32)+".jpg")
    private fun chosen(rows:List<EpicOffer>):List<String> {
        val pc=rows.filter{it.platform=="PC"}
        val mobile=rows.filter{it.platform=="Android"}
        return (0 until maxOf(pc.size,mobile.size)).flatMap{listOfNotNull(pc.getOrNull(it),mobile.getOrNull(it))}
            .mapNotNull{EpicCatalog.safeArt(it.art)}.distinct().take(MAX_IMAGES)
    }
    fun get(c:Context,offer:EpicOffer):Bitmap?=runCatching {
        val url=EpicCatalog.safeArt(offer.art) ?: return null
        val f=file(c,url)
        if(!f.isFile||f.length()>128*1024)return null
        val options=BitmapFactory.Options().apply { inPreferredConfig=Bitmap.Config.RGB_565 }
        BitmapFactory.decodeFile(f.path,options)?.takeIf{it.width==WIDTH&&it.height==HEIGHT}
    }.getOrNull()
    internal fun thumbnail(bytes:ByteArray):Bitmap? {
        if(bytes.isEmpty()||bytes.size>LIMIT)return null
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if(bounds.outWidth !in 1..8192||bounds.outHeight !in 1..8192||bounds.outWidth.toLong()*bounds.outHeight>35_000_000L)return null
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1024)sample*=2
        val source=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})?:return null
        try {
            val result=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.RGB_565)
            val cropW=minOf(source.width,(source.height.toLong()*WIDTH/HEIGHT).toInt()).coerceAtLeast(1)
            val cropH=minOf(source.height,(source.width.toLong()*HEIGHT/WIDTH).toInt()).coerceAtLeast(1)
            val left=(source.width-cropW)/2;val top=(source.height-cropH)/2
            val canvas=Canvas(result);canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(source,Rect(left,top,left+cropW,top+cropH),Rect(0,0,WIDTH,HEIGHT),Paint(Paint.FILTER_BITMAP_FLAG))
            return result
        }finally{source.recycle()}
    }
    fun update(c:Context,rows:List<EpicOffer>,stop:()->Boolean) {
        val urls=chosen(rows)
        val dir=directory(c);if(!dir.exists()&&!dir.mkdirs())return
        val active=urls.map{file(c,it).name}.toSet()
        dir.listFiles()?.filter{it.isFile&&it.name.endsWith(".jpg")&&it.name !in active}?.forEach{it.delete()}
        val limits=c.getSharedPreferences("epic_art_limits",Context.MODE_PRIVATE)
        val now=System.currentTimeMillis()
        if(now<limits.getLong("blockedUntil",0))return
        for(url in urls){
            if(stop())return
            val target=file(c,url)
            if(target.isFile&&target.length() in 1L..128L*1024L)continue
            var connection:HttpURLConnection?=null
            try {
                connection=(URL(url).openConnection() as HttpURLConnection).apply{
                    connectTimeout=5000;readTimeout=6000;instanceFollowRedirects=false;useCaches=false
                    setRequestProperty("Accept","image/png,image/jpeg,image/webp")
                    setRequestProperty("User-Agent","Coccinelle/0.3 (public Epic offers widget)")
                    setRequestProperty("Cookie","")
                }
                val status=connection.responseCode
                if(status==403||status==429){
                    val retry=connection.getHeaderField("Retry-After")
                    val time=retry?.toLongOrNull()?.takeIf{it>=0}?.let{runCatching{Instant.ofEpochMilli(now).plusSeconds(it).toEpochMilli()}.getOrNull()}
                        ?:retry?.let{runCatching{ZonedDateTime.parse(it,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()}.getOrNull()}
                    limits.edit().putLong("blockedUntil",maxOf(now+BLOCK_MS,time?:0)).apply()
                    return
                }
                val mime=connection.contentType.orEmpty().substringBefore(';').trim().lowercase(java.util.Locale.ROOT)
                if(status!=200||connection.contentLengthLong>LIMIT||mime !in setOf("image/png","image/jpeg","image/webp"))continue
                val bytes=connection.inputStream.use{input->
                    val out=ByteArrayOutputStream();val buffer=ByteArray(8192);var count=0
                    while(true){if(stop())return;val n=input.read(buffer);if(n<0)break;count+=n
                        if(count>LIMIT)throw IllegalStateException("oversize artwork");out.write(buffer,0,n)}
                    out.toByteArray()
                }
                val bitmap=thumbnail(bytes)?:continue
                try {
                    val atomic=AtomicFile(target);val out=atomic.startWrite()
                    try{check(bitmap.compress(Bitmap.CompressFormat.JPEG,82,out));atomic.finishWrite(out)}
                    catch(e:Exception){atomic.failWrite(out)}
                }finally{bitmap.recycle()}
            }catch(_:Exception){/* Optional artwork must never block the game offers. */}
            finally{connection?.disconnect()}
        }
    }
}
