package fr.deckandroid.app

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.security.MessageDigest
import java.io.ByteArrayOutputStream

/** Only the public French storefront feeds, never account or checkout endpoints. */
internal object EpicCatalog {
    const val PC_FEED = "https://store-site-backend-static.ak.epicgames.com/freeGamesPromotions?locale=fr-FR&country=FR&allowCountries=FR"
    const val MOBILE_FEED = "https://egs-platform-service.store.epicgames.com/api/v2/public/discover/home?count=10&country=FR&locale=fr&platform=android&start=0&store=EGS"
    const val PC_HOME = "https://store.epicgames.com/fr/free-games"
    const val MOBILE_HOME = "https://store.epicgames.com/fr/mobile/android"
    private val slugPattern = Regex("[a-z0-9][a-z0-9-]{0,180}")
    private val idPattern = Regex("[a-zA-Z0-9_-]{1,100}")
    private fun slug(value:String):String? = value.takeIf { slugPattern.matches(it) && it !in setOf("home","free-games","mobile") }
    private fun page(value:String?):String? = value?.let { slug(it) }?.let { "https://store.epicgames.com/fr/p/$it" }
    private fun JSONArray.objects():List<JSONObject> = (0 until length().coerceAtMost(500)).mapNotNull { optJSONObject(it) }
    private fun objList(value:JSONArray?):List<JSONObject> = value?.objects().orEmpty()
    private fun date(value:String):Instant?=runCatching { Instant.parse(value) }.getOrNull()
    private fun text(obj:JSONObject,key:String):String = obj.optString(key,"").trim().take(180)
    private fun id(value:String):String?=value.takeIf { idPattern.matches(it) }
    private fun zero(obj:JSONObject?,key:String):Boolean = (obj?.opt(key) as? Number)?.toDouble()==0.0
    private fun key(platform:String,id:String,end:Instant):String = MessageDigest.getInstance("SHA-256")
        .digest("$platform|$id|$end".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }.take(24)
    private fun pcPage(obj:JSONObject):String? {
        val mappings=objList(obj.optJSONArray("offerMappings")) + objList(obj.optJSONObject("catalogNs")?.optJSONArray("mappings"))
        val urls=mappings.filter{ it.optString("pageType","").equals("productHome",true) }.mapNotNull { page(it.optString("pageSlug","")) }.distinct()
        return if(urls.size>1) null else urls.firstOrNull() ?: page(obj.optString("productSlug",""))
    }
    /** Only artwork explicitly associated with the offer by Epic, from its own CDN. */
    fun safeArt(value:String?):String? {
        if(value.isNullOrBlank()||value.length>500)return null
        return runCatching {
            val u=URI(value)
            if(u.scheme!="https" || u.host !in setOf("cdn1.epicgames.com","cdn2.epicgames.com","cdn.epicgames.com") ||
                u.port!=-1 || u.rawUserInfo!=null || u.rawQuery!=null || u.rawFragment!=null ||
                !Regex("/[a-zA-Z0-9_./-]{1,450}").matches(u.rawPath.orEmpty()) || u.rawPath.split('/').any{it==".."||it=="."}) null
            else u.toASCIIString()
        }.getOrNull()
    }
    private fun pcArt(e:JSONObject):String? {
        val images=objList(e.optJSONArray("keyImages"))
        return listOf("OfferImageWide","DieselStoreFrontWide","OfferImageTall").firstNotNullOfOrNull { type ->
            images.filter{it.optString("type")==type}.mapNotNull{safeArt(it.optString("url"))}.distinct().singleOrNull()
        }
    }
    private fun mobileArt(c:JSONObject):String? {
        val media=c.optJSONObject("media") ?: return null
        return listOf("card16x9","coverImage","card3x4").firstNotNullOfOrNull { safeArt(media.optJSONObject(it)?.optString("imageSrc")) }
    }
    fun pc(payload:String,now:Instant):List<EpicOffer> {
        val elements=JSONObject(payload).getJSONObject("data").getJSONObject("Catalog").getJSONObject("searchStore").getJSONArray("elements")
        return elements.objects().mapNotNull { e ->
            val title=text(e,"title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val offerId=id(e.optString("id")) ?: return@mapNotNull null
            val namespace=id(e.optString("namespace")) ?: return@mapNotNull null
            if(e.optString("status")!="ACTIVE" || !zero(e.optJSONObject("price")?.optJSONObject("totalPrice"),"discountPrice")) return@mapNotNull null
            val groups=objList(e.optJSONObject("promotions")?.optJSONArray("promotionalOffers"))
            val free=groups.flatMap { objList(it.optJSONArray("promotionalOffers")) }.mapNotNull { promo ->
                val start=date(promo.optString("startDate")) ?: return@mapNotNull null
                val end=date(promo.optString("endDate")) ?: return@mapNotNull null
                val discount=promo.optJSONObject("discountSetting")
                if(start<=now && now<end && discount?.optString("discountType")=="PERCENTAGE" && zero(discount,"discountPercentage")) end else null
            }.minOrNull() ?: return@mapNotNull null
            EpicOffer(key("PC","$namespace/$offerId",free),"PC",title,pcPage(e),free.toEpochMilli(),pcArt(e))
        }.distinctBy { it.key }.sortedBy { it.until }.take(20)
    }
    fun mobile(payload:String,now:Instant):List<EpicOffer> {
        val modules=JSONObject(payload).getJSONArray("data").objects()
        val free=modules.filter { it.optString("type")=="freeGame" && it.optString("topicId").contains("android") }
        require(free.isNotEmpty()) { "Mobile promotion module unavailable" }
        return free.flatMap { mod -> objList(mod.optJSONArray("offers")) }.mapNotNull { offer ->
            val content=offer.optJSONObject("content") ?: return@mapNotNull null
            val offerId=id(offer.optString("offerId")) ?: return@mapNotNull null
            val namespace=id(offer.optString("sandboxId")) ?: return@mapNotNull null
            val title=text(content,"title").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val active=objList(content.optJSONArray("purchase")).mapNotNull { purchase ->
                val start=date(purchase.optString("purchaseStateEffectiveDate")) ?: return@mapNotNull null
                val discount=purchase.optJSONObject("discount") ?: return@mapNotNull null
                val end=date(discount.optString("discountEndDate")) ?: return@mapNotNull null
                val target=purchase.optJSONObject("purchasePayload")
                if(purchase.optString("purchaseType")=="Claim" && purchase.optString("offerLifecycleState")=="Release" &&
                    zero(purchase.optJSONObject("price"),"decimalPrice") && start<=now && now<end &&
                    target?.optString("offerId")==offerId && target?.optString("sandboxId")==namespace) end else null
            }.minOrNull() ?: return@mapNotNull null
            val link=page(content.optJSONObject("mapping")?.optString("slug"))
            EpicOffer(key("Android","$namespace/$offerId",active),"Android",title,link,active.toEpochMilli(),mobileArt(content))
        }.distinctBy { it.key }.sortedBy { it.until }.take(20)
    }
    fun safeLink(url:String?):String? {
        if(url==PC_HOME||url==MOBILE_HOME)return url
        if(url==null||!url.startsWith("https://store.epicgames.com/fr/p/"))return null
        return page(url.removePrefix("https://store.epicgames.com/fr/p/"))
    }
    fun fallback(platform:String)=if(platform=="PC") PC_HOME else MOBILE_HOME
    fun ownershipKey(offer:EpicOffer):String? = offer.url?.let { safeLink(it) }?.takeIf { it.startsWith("https://store.epicgames.com/fr/p/") }?.let { key(offer.platform,it,Instant.EPOCH) }
}
internal data class EpicOffer(val key:String,val platform:String,val title:String,val url:String?,val until:Long,val art:String?=null) {
    fun json()=JSONObject().put("key",key).put("platform",platform).put("title",title).put("url",url ?: JSONObject.NULL).put("until",until).put("art",art ?: JSONObject.NULL)
    companion object {
        fun read(o:JSONObject):EpicOffer? {
            val key=o.optString("key")
            val platform=o.optString("platform")
            val title=o.optString("title").take(180)
            val until=o.optLong("until")
            if(!Regex("[0-9a-f]{24}").matches(key)||platform !in setOf("PC","Android")||title.isBlank()||until<=0)return null
            return EpicOffer(key,platform,title,EpicCatalog.safeLink(o.optString("url")),until,EpicCatalog.safeArt(o.optString("art")))
        }
    }
}
internal data class EpicFeed(val offers:List<EpicOffer> = emptyList(),val checked:Long=0,val failure:Boolean=false,val blockedUntil:Long=0) {
    fun active(now:Long)=offers.filter { now<it.until }
    fun json()=JSONObject().put("rows",JSONArray().apply { offers.forEach { put(it.json()) } }).put("checked",checked).put("failure",failure).put("blocked",blockedUntil)
    companion object {
        fun read(o:JSONObject?):EpicFeed {
            if(o==null)return EpicFeed()
            val rows=o.optJSONArray("rows") ?: JSONArray()
            return EpicFeed((0 until rows.length().coerceAtMost(20)).mapNotNull { rows.optJSONObject(it)?.let { obj -> EpicOffer.read(obj) } },o.optLong("checked"),o.optBoolean("failure"),o.optLong("blocked"))
        }
    }
}
internal data class EpicState(val pc:EpicFeed=EpicFeed(),val mobile:EpicFeed=EpicFeed(),val seen:Set<String> = emptySet(),val attempt:Long=0,val owned:Set<String> = emptySet()) {
    fun rows(now:Long)=pc.active(now)+mobile.active(now)
    fun json()=JSONObject().put("pc",pc.json()).put("mobile",mobile.json()).put("seen",JSONArray(seen.toList().takeLast(80))).put("attempt",attempt).put("owned",JSONArray(owned.toList().takeLast(1024)))
}
/** Local no-backup cache; no login/session/account data, only offers and clicked fingerprints. */
internal object EpicStore {
    private fun file(c:Context)=AtomicFile(java.io.File(c.noBackupFilesDir,"epic_offers.json"))
    @Synchronized fun read(c:Context):EpicState=runCatching {
        val raw=file(c).readFully()
        require(raw.size<=128*1024)
        val o=JSONObject(raw.toString(Charsets.UTF_8)); val seen=o.optJSONArray("seen") ?: JSONArray();val owned=o.optJSONArray("owned") ?: JSONArray()
        EpicState(EpicFeed.read(o.optJSONObject("pc")),EpicFeed.read(o.optJSONObject("mobile")),(0 until seen.length().coerceAtMost(80)).map { seen.optString(it) }.filter { Regex("[0-9a-f]{24}").matches(it) }.toSet(),o.optLong("attempt"),(0 until owned.length().coerceAtMost(1024)).map { owned.optString(it) }.filter { Regex("[0-9a-f]{24}").matches(it) }.toSet())
    }.getOrDefault(EpicState())
    private fun write(c:Context,s:EpicState) {
        val f=file(c); val out=f.startWrite()
        try { out.write(s.json().toString().toByteArray(Charsets.UTF_8));f.finishWrite(out) }
        catch(e:Exception){f.failWrite(out);throw e}
    }
    @Synchronized fun claim(c:Context,now:Long):EpicState? {
        val state=read(c)
        if(state.attempt!=0L && now-state.attempt<5*60*1000 && now>=state.attempt)return null
        val next=state.copy(attempt=now);return runCatching { write(c,next);next }.getOrNull()
    }
    @Synchronized fun finish(c:Context,attempt:Long,pc:EpicFeed,mobile:EpicFeed) {
        val now=read(c);if(now.attempt!=attempt)return
        runCatching { write(c,now.copy(pc=pc,mobile=mobile)) }
    }
    @Synchronized fun toggleOwned(c:Context,key:String,now:Long):Boolean {
        val s=read(c);val offer=s.rows(now).firstOrNull { it.key==key } ?: return false
        val owned=EpicCatalog.ownershipKey(offer) ?: return false
        val updated=if(owned in s.owned)s.owned-owned else s.owned+owned
        return runCatching { write(c,s.copy(owned=updated.toList().takeLast(1024).toSet()));true }.getOrDefault(false)
    }
    @Synchronized fun visit(c:Context,key:String,now:Long):Boolean {
        val s=read(c);if(s.rows(now).none { it.key==key && it.url!=null })return false
        return runCatching { write(c,s.copy(seen=(s.seen+key).toList().takeLast(80).toSet()));true }.getOrDefault(false)
    }
}
/** Fixed HTTPS requests; no cookies, credentials, redirects or retry loops. */
internal object EpicFetch {
    private const val LIMIT=2*1024*1024
    fun load(old:EpicFeed,now:Instant,platform:String):EpicFeed {
        val epoch=now.toEpochMilli()
        if(epoch<old.blockedUntil)return old
        var conn:HttpURLConnection?=null
        try {
            conn=(URL(if(platform=="PC") EpicCatalog.PC_FEED else EpicCatalog.MOBILE_FEED).openConnection() as HttpURLConnection).apply {
                connectTimeout=8000;readTimeout=10000;instanceFollowRedirects=false;useCaches=false
                setRequestProperty("Accept","application/json");setRequestProperty("User-Agent","Coccinelle/0.3 (public Epic offers widget)")
                setRequestProperty("Cookie","")
            }
            val status=conn.responseCode
            if(status==403||status==429){
                val retry=conn.getHeaderField("Retry-After")
                val seconds=retry?.toLongOrNull()?.takeIf{it>=0}?.let { runCatching { now.plusSeconds(it).toEpochMilli() }.getOrNull() }
                val date=retry?.let { runCatching { ZonedDateTime.parse(it,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() }
                return old.copy(failure=true,blockedUntil=maxOf(epoch+6*60*60*1000L,seconds?:date?:0L))
            }
            if(status!=200||conn.contentLengthLong>LIMIT||!conn.contentType.orEmpty().startsWith("application/json",true))return old.copy(failure=true)
            val payload=conn.inputStream.use { input -> val out=ByteArrayOutputStream(); val chunk=ByteArray(8192); var size=0
                while(true){val n=input.read(chunk);if(n<0)break;size+=n;if(size>LIMIT)throw IllegalStateException("oversize");out.write(chunk,0,n)};out.toString("UTF-8") }
            val rows=if(platform=="PC") EpicCatalog.pc(payload,now) else EpicCatalog.mobile(payload,now)
            return EpicFeed(rows,epoch,false,0)
        }catch(_:Exception){return old.copy(failure=true)}finally{conn?.disconnect()}
    }
}
