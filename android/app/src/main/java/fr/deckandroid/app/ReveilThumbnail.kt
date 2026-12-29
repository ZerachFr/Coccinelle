package fr.deckandroid.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.jsoup.Jsoup
import java.io.ByteArrayOutputStream
import java.net.CookieManager
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Only a publicly provided, first-party photo URL already associated with a verified title.
 * No generated rendition URL, tracking/credentials, redirect, articles, or original file retained. */
internal object ReveilThumbnail {
    private const val MAX_DOWNLOAD=384_000
    internal const val MAX_EDGE=128
    private const val USER_AGENT="Coccinelle/0.3 (personal Android home-screen widget; public headline miniatures)"
    internal data class Reply(val status:Int,val contentType:String?,val bytes:ByteArray?,val retryAfter:String?=null)
    internal data class Result(val tiny:ByteArray?,val limited:Boolean=false,val retryAfter:String?=null)

    private fun request(url:String):Reply {
        val response=Jsoup.connect(url).userAgent(USER_AGENT)
            .header("Accept","image/jpeg,image/png,image/webp")
            .cookieStore(CookieManager().cookieStore)
            .timeout(12_000).maxBodySize(MAX_DOWNLOAD)
            .ignoreHttpErrors(true).ignoreContentType(true).followRedirects(false).execute()
        val type=response.contentType()?.substringBefore(';')?.lowercase(Locale.ROOT)
        return Reply(response.statusCode(),type,if(response.statusCode()==200 && type in setOf("image/jpeg","image/png","image/webp")) response.bodyAsBytes() else null,response.header("Retry-After"))
    }

    /** Decode only bounded static raster images; output is a tiny JPEG, never the source file. */
    internal fun shrink(bytes:ByteArray):ByteArray? = runCatching {
        if(bytes.size !in 1 until MAX_DOWNLOAD) return null
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        val w=bounds.outWidth;val h=bounds.outHeight
        if(w !in 32..4096 || h !in 32..4096 || w.toLong()*h>12_000_000L) return null
        var sample=1
        while(max(w,h)/sample>MAX_EDGE*2) sample*=2
        val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample }) ?: return null
        try {
            val ratio=min(1f,MAX_EDGE.toFloat()/max(decoded.width,decoded.height))
            val tiny=Bitmap.createScaledBitmap(decoded,max(1,(decoded.width*ratio).toInt()),max(1,(decoded.height*ratio).toInt()),true)
            try {
                ByteArrayOutputStream().use { out ->
                    if(!tiny.compress(Bitmap.CompressFormat.JPEG,78,out)) return null
                    out.toByteArray().takeIf { it.size in 1..64_000 }
                }
            } finally { if(tiny!==decoded) tiny.recycle() }
        } finally { decoded.recycle() }
    }.getOrNull()

    fun fetch(raw:String,get:(String)->Reply=::request):Result {
        val url=ReveilLinks.image(raw) ?: return Result(null)
        val reply=runCatching { get(url) }.getOrNull() ?: return Result(null)
        if(reply.status in setOf(401,403,429,451) || reply.retryAfter!=null) return Result(null,true,reply.retryAfter)
        if(reply.status!=200 || reply.contentType?.substringBefore(';')?.lowercase(Locale.ROOT) !in setOf("image/jpeg","image/png","image/webp")) return Result(null)
        return Result(reply.bytes?.let(::shrink))
    }
}
