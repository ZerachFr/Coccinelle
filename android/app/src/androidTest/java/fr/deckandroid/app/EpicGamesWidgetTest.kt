package fr.deckandroid.app

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.ListView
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
            assertEquals(4,info.targetCellWidth);assertEquals(3,info.targetCellHeight)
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
                assertTrue(fifth.findViewById<TextView>(R.id.epic_detail).text.toString().contains("Acquis (manuel)"))
                assertEquals("✓ Acquis",fifth.findViewById<TextView>(R.id.epic_owned).text.toString())
            }
            val density=c.resources.displayMetrics.density
            host.measure(View.MeasureSpec.makeMeasureSpec((280*density).toInt(),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec((190*density).toInt(),View.MeasureSpec.EXACTLY))
            host.layout(0,0,(280*density).toInt(),(190*density).toInt());assertTrue(list.height>0)
            assertTrue(host.findViewById<View>(R.id.epic_refresh).isClickable)
        }
    }
    @Test fun tapResolvesCachedIdentityAndIgnoresInjectedLink() {
        val game=EpicOffer("000000000000000000000001","PC","Game","https://store.epicgames.com/fr/p/test-game",5000)
        val state=EpicState(pc=EpicFeed(listOf(game),1000))
        val intent=Intent(EpicGamesWidget.OPEN,Uri.parse("coccinelle://epic/row/42")).putExtra(EpicGamesWidget.KEY,game.key).putExtra("url","https://evil.example")
        assertEquals(game.url,EpicGamesWidget.decode(intent,state,1000)?.url)
        assertNull(EpicGamesWidget.decode(intent,state,5000))
        intent.putExtra(EpicGamesWidget.OWN,true)
        assertTrue(EpicGamesWidget.decode(intent,state,1000)!!.manual)
        assertNull(EpicGamesWidget.decode(intent,state,1000)!!.url)
    }
}
