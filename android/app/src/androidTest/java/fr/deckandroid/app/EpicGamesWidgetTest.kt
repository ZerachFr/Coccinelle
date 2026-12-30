package fr.deckandroid.app

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.ListView
import android.widget.ImageView
import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EpicGamesWidgetTest {
    @Test fun registeredAndScrollableWithoutAccountOrNetwork() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val now=1000L
        val pc=(1..4).map { EpicOffer("00000000000000000000000"+it,"PC","PC game "+it,"https://store.epicgames.com/fr/p/test-$it",5000) }
        val mobile=(5..7).map { EpicOffer("00000000000000000000000"+it,"Android","Mobile game "+it,"https://store.epicgames.com/fr/p/test-android-$it",5000) }
        val owned=EpicCatalog.ownershipKey(mobile[0])!!
        val state=EpicState(EpicFeed(pc,now),EpicFeed(mobile,now),setOf(pc[0].key),0,setOf(owned))
        inst.runOnMainSync{
            val providers=AppWidgetManager.getInstance(c).getInstalledProvidersForPackage(c.packageName,android.os.Process.myUserHandle())
            val info=providers.first { it.provider.className==EpicGamesWidgetReceiver::class.java.name }
            assertEquals(4,info.targetCellWidth);assertEquals(2,info.targetCellHeight)
            assertTrue(providers.any{it.provider.className==DeckWidgetReceiver::class.java.name})
            val host=AppWidgetHostView(c).apply{setAppWidget(42,info);updateAppWidget(EpicGamesWidget.views(c,42,state,now))}
            val list=host.findViewById<ListView>(R.id.epic_list)
            assertNotNull(list)
            if(Build.VERSION.SDK_INT>=31){
                assertNotNull(list.adapter);assertEquals(7,list.adapter.count)
                val first=list.adapter.getView(0,null,list)
                assertEquals("PC game 1",first.findViewById<TextView>(R.id.epic_title).text.toString())
                assertTrue(first.findViewById<TextView>(R.id.epic_detail).text.toString().contains("Consulté"))
                val fifth=list.adapter.getView(4,null,list)
                assertTrue(fifth.findViewById<TextView>(R.id.epic_detail).text.toString().contains("Acquis"))
                assertEquals("✓ Acquis",fifth.findViewById<TextView>(R.id.epic_owned).text.toString())
            }
            val density=c.resources.displayMetrics.density
            host.measure(View.MeasureSpec.makeMeasureSpec((280*density).toInt(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec((145*density).toInt(),View.MeasureSpec.EXACTLY))
            host.layout(0,0,(280*density).toInt(),(145*density).toInt());assertTrue(list.height>0)
            assertTrue(host.findViewById<View>(R.id.epic_refresh).isClickable)
            if(Build.VERSION.SDK_INT>=31)assertTrue(EpicGamesWidget.rowPending(c,42).isBroadcast)
        }
    }
    @Test fun tapResolvesCachedIdentityAndIgnoresInjectedLink() {
        val game=EpicOffer("000000000000000000000001","PC","Game","https://store.epicgames.com/fr/p/test-game",5000)
        val state=EpicState(pc=EpicFeed(listOf(game),1000))
        val intent=Intent(EpicGamesWidget.ROW,Uri.parse("coccinelle://epic/row/42")).putExtra(EpicGamesWidget.KEY,game.key).putExtra("url","https://evil.example")
        assertEquals(game.url,EpicGamesWidget.decode(intent,state,1000)?.url)
        assertNull(EpicGamesWidget.decode(intent,state,5000))
        intent.putExtra(EpicGamesWidget.OWN,true)
        assertTrue(EpicGamesWidget.decode(intent,state,1000)!!.manual)
        assertNull(EpicGamesWidget.decode(intent,state,1000)!!.url)
    }
    @Test fun ownershipBroadcastChangesOnlyLocalState() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val file=File(c.noBackupFilesDir,"epic_offers.json")
        val backup=if(file.exists())file.readBytes()else null
        val now=System.currentTimeMillis()
        val game=EpicOffer("000000000000000000000002","PC","Game","https://store.epicgames.com/fr/p/owned-game",now+60_000)
        val state=EpicState(pc=EpicFeed(listOf(game),now))
        val old=EpicGamesWidget.navigate
        try{
            file.writeText(state.json().toString())
            var launches=0
            EpicGamesWidget.navigate={_,_->launches++;true}
            val intent=Intent(EpicGamesWidget.ROW,Uri.parse("coccinelle://epic/row/42")).putExtra(EpicGamesWidget.KEY,game.key).putExtra(EpicGamesWidget.OWN,true)
            inst.runOnMainSync{ EpicGamesWidgetReceiver().onReceive(c,intent) }
            assertTrue(EpicCatalog.ownershipKey(game)!! in EpicStore.read(c).owned)
            assertEquals(0,launches)
            inst.runOnMainSync{ EpicGamesWidgetReceiver().onReceive(c,intent) }
            assertFalse(EpicCatalog.ownershipKey(game)!! in EpicStore.read(c).owned)
            assertEquals(0,launches)
            intent.putExtra(EpicGamesWidget.OWN,false)
            inst.runOnMainSync{ EpicGamesWidgetReceiver().onReceive(c,intent) }
            assertEquals(1,launches)
            assertTrue(game.key in EpicStore.read(c).seen)
        }finally{
            EpicGamesWidget.navigate=old
            if(backup==null)file.delete() else file.writeBytes(backup)
        }
    }
    @Test fun artworkRenderedAndDimmedAfterConsultation() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val url="https://cdn1.epicgames.com/offer/test/fixture.jpg"
        val game=EpicOffer("000000000000000000000003","Android","Illustration","https://store.epicgames.com/fr/p/illustration",5000,url)
        val bitmap=Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
        val encoded=ByteArrayOutputStream().apply{bitmap.compress(Bitmap.CompressFormat.PNG,100,this)}.toByteArray()
        bitmap.recycle()
        val thumb=EpicArt.thumbnail(encoded)!!
        assertEquals(256,thumb.width);assertEquals(96,thumb.height)
        assertNull(EpicArt.thumbnail(byteArrayOf(1,2,3)))
        val dir=File(c.cacheDir,"epic-art-v1").apply{mkdirs()}
        val name=MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString(""){"%02x".format(it.toInt() and 0xff)}.take(32)+".jpg"
        val f=File(dir,name)
        try {
            f.outputStream().use{thumb.compress(Bitmap.CompressFormat.JPEG,82,it)}
            inst.runOnMainSync{
                val parent=android.widget.FrameLayout(c)
                val normal=EpicGamesWidget.row(c,EpicState(),game).apply(c,parent)
                val art=normal.findViewById<ImageView>(R.id.epic_art)
                assertEquals(View.VISIBLE,art.visibility);assertEquals(240,art.imageAlpha)
                val muted=EpicGamesWidget.row(c,EpicState(seen=setOf(game.key)),game).apply(c,parent)
                assertEquals(190,muted.findViewById<ImageView>(R.id.epic_art).imageAlpha)
                val noImage=EpicGamesWidget.row(c,EpicState(),game.copy(art=null)).apply(c,parent)
                assertEquals(View.GONE,noImage.findViewById<ImageView>(R.id.epic_art).visibility)
            }
        }finally{thumb.recycle();f.delete()}
    }
}
