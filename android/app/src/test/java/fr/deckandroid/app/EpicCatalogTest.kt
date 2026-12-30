package fr.deckandroid.app

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class EpicCatalogTest {
    private val now=Instant.parse("2026-12-29T18:00:00Z")
    private val start="2026-12-29T16:00:00Z"
    private val end="2026-12-30T16:00:00Z"
    private fun pcOffer(id:String,slug:String,title:String,start:String=this.start,end:String=this.end,amount:Int=0,discount:Int=0,upcoming:Boolean=false):JSONObject {
        val promo=JSONObject().put("startDate",start).put("endDate",end).put("discountSetting",JSONObject().put("discountType","PERCENTAGE").put("discountPercentage",discount))
        val groups=JSONArray().put(JSONObject().put("promotionalOffers",JSONArray().put(promo)))
        return JSONObject().put("id",id).put("namespace","example").put("title",title).put("status","ACTIVE").put("productSlug",slug)
            .put("price",JSONObject().put("totalPrice",JSONObject().put("discountPrice",amount)))
            .put("promotions",JSONObject().put("promotionalOffers",if(upcoming) JSONArray() else groups).put("upcomingPromotionalOffers",if(upcoming) groups else JSONArray()))
    }
    private fun pcPayload(vararg items:JSONObject)=JSONObject().put("data",JSONObject().put("Catalog",JSONObject().put("searchStore",JSONObject().put("elements",JSONArray(items.toList()))))).toString()
    private fun mobileOffer(id:String,slug:String,end:String?=this.end,amount:Double=0.0,kind:String="Claim"):JSONObject{
        val purchase=JSONObject().put("purchaseType",kind).put("offerLifecycleState","Release").put("price",JSONObject().put("decimalPrice",amount))
            .put("purchasePayload",JSONObject().put("offerId",id).put("sandboxId","sample"))
            .put("purchaseStateEffectiveDate",start)
        if(end!=null)purchase.put("discount",JSONObject().put("discountEndDate",end))
        val content=JSONObject().put("title","Game "+id).put("mapping",JSONObject().put("slug",slug)).put("purchase",JSONArray().put(purchase))
        return JSONObject().put("offerId",id).put("sandboxId","sample").put("content",content)
    }
    private fun module(type:String,topic:String,vararg offers:JSONObject)=JSONObject().put("type",type).put("topicId",topic).put("offers",JSONArray(offers.toList()))
    private fun mobilePayload(vararg modules:JSONObject)=JSONObject().put("data",JSONArray(modules.toList())).toString()
    @Test fun onlyActivePcPromotionsIncludingMultipleGames() {
        val a=pcOffer("a","game-a","Game A")
        val b=pcOffer("b","game-b","Game B")
        val rows=EpicCatalog.pc(pcPayload(a,b,a,pcOffer("c","future","Future","2026-12-30T16:00:00Z","2026-12-31T16:00:00Z"),pcOffer("d","paid","Paid",amount=100),pcOffer("e","discounted","Discount",discount=10),pcOffer("f","locked","Mystery",upcoming=true),pcOffer("g","expired","Expired",end=start)),now)
        assertEquals(listOf("Game A","Game B"),rows.map{it.title})
        assertEquals("https://store.epicgames.com/fr/p/game-a",rows.first().url)
    }
    @Test fun androidOnlyTimedClaimEntriesNotPermanentGames() {
        val a=mobileOffer("a","game-a-android")
        val payload=mobilePayload(module("featured","mobile-android-featured",mobileOffer("bad","permanent",null)),module("freeGame","mobile-android-free-game",a,mobileOffer("b","game-b-android"),a,mobileOffer("c","expired",start),mobileOffer("paid","paid",amount=2.0),mobileOffer("perm","permanent",null),mobileOffer("buy","buy",kind="Purchase")))
        val rows=EpicCatalog.mobile(payload,now)
        assertEquals(listOf("Game a","Game b"),rows.map{it.title})
        assertEquals("Android",rows.first().platform)
        assertEquals("https://store.epicgames.com/fr/p/game-a-android",rows.first().url)
    }
    @Test fun clickedPromotionIdAndManualOwnershipDistinct() {
        val a=EpicCatalog.pc(pcPayload(pcOffer("one","same-game","Game")),now).single()
        val b=EpicCatalog.pc(pcPayload(pcOffer("two","same-game","Game",end="2026-12-31T16:00:00Z")),now).single()
        val mobile=EpicCatalog.mobile(mobilePayload(module("freeGame","mobile-android-free-game",mobileOffer("one","same-game"))),now).single()
        assertNotEquals(a.key,b.key)
        assertEquals(EpicCatalog.ownershipKey(a),EpicCatalog.ownershipKey(b))
        assertNotEquals(EpicCatalog.ownershipKey(a),EpicCatalog.ownershipKey(mobile))
        val state=EpicState(pc=EpicFeed(listOf(a),now.toEpochMilli()),seen=setOf(a.key),owned=setOf(EpicCatalog.ownershipKey(a)!!))
        assertEquals(1,state.rows(now.toEpochMilli()).size)
        assertTrue(state.rows(a.until).isEmpty())
    }
    @Test fun unsafeOrAbsentProductLinksNeverBecomeNavigation() {
        val row=EpicCatalog.pc(pcPayload(pcOffer("a","evil.example/redirect","Game")),now).single()
        assertNull(row.url);assertNull(EpicCatalog.ownershipKey(row))
        assertNull(EpicCatalog.safeLink("https://store.epicgames.com.evil.example/fr/p/game-a"))
        assertNull(EpicCatalog.safeLink("https://store.epicgames.com/fr/p/game-a?redirect=evil"))
        assertEquals(EpicCatalog.PC_HOME,EpicCatalog.safeLink(EpicCatalog.PC_HOME))
    }
    @Test fun onlyOfferAssociatedEpicArtworkAndLegacyCache() {
        val wide="https://cdn1.epicgames.com/spt-assets/catalog/game-wide.jpg"
        val tall="https://cdn2.epicgames.com/offer/test/game-tall.png"
        val item=pcOffer("a","game-a","Game A").put("keyImages",JSONArray()
            .put(JSONObject().put("type","OfferImageTall").put("url",tall))
            .put(JSONObject().put("type","OfferImageWide").put("url",wide)))
        val offer=EpicCatalog.pc(pcPayload(item),now).single()
        assertEquals(wide,offer.art)
        assertEquals(wide,EpicOffer.read(offer.json())!!.art)
        val old=offer.json().apply{remove("art")}
        assertNull(EpicOffer.read(old)!!.art)
        val m=mobileOffer("a","game-android")
        m.getJSONObject("content").put("media",JSONObject().put("card16x9",JSONObject().put("imageSrc",wide)))
        assertEquals(wide,EpicCatalog.mobile(mobilePayload(module("freeGame","mobile-android-free-game",m)),now).single().art)
        listOf("http://cdn1.epicgames.com/a.png","https://cdn1.epicgames.com.evil.example/a.png","https://cdn1.epicgames.com@evil.example/a.png","https://cdn1.epicgames.com/../a.png","https://cdn1.epicgames.com/a.png?track=1").forEach { assertNull(EpicCatalog.safeArt(it)) }
    }
    @Test(expected=IllegalArgumentException::class) fun missingMobileModuleIsUnknownNotNoGames(){
        EpicCatalog.mobile(mobilePayload(module("featured","mobile-android",mobileOffer("one","game-a"))),now)
    }
}
