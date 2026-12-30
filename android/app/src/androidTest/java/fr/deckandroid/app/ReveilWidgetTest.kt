package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference
import android.appwidget.AppWidgetHostView
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.ListView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class ReveilWidgetTest {
    private val day=LocalDate.of(2026,12,29)
    private val fixture=ReveilEdition(day,REVEIL_URL+"/2026-12-29",(1..6).map {
        ReveilHeadline("Titre fictif du sommaire de test numéro "+it,REVEIL_URL+"/2026-12-29#"+it)
    })

    @Test fun fourthWidgetRegistersFourByThreeWithoutRemovingExistingProviders() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val providers=AppWidgetManager.getInstance(c).getInstalledProvidersForPackage(c.packageName,android.os.Process.myUserHandle())
        val names=providers.map { it.provider.className }
        assertTrue(names.contains(DeckWidgetReceiver::class.java.name))
        assertTrue(names.contains(NavWidgetReceiver::class.java.name))
        assertTrue(names.contains(MediaNowWidgetReceiver::class.java.name))
        val reveil=providers.first { it.provider.className==ReveilWidgetReceiver::class.java.name }
        assertEquals(4,reveil.targetCellWidth);assertEquals(3,reveil.targetCellHeight)
        assertEquals(R.layout.reveil_widget,reveil.initialLayout)
    }
    @Test fun rowsScrollAndDatesAreExplicitWithoutNetwork() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        inst.runOnMainSync {
            val info=AppWidgetManager.getInstance(c).getInstalledProvidersForPackage(c.packageName,android.os.Process.myUserHandle())
                .first { it.provider.className==ReveilWidgetReceiver::class.java.name }
            // Actual launcher host view, without binding a widget id or scheduling any live network request.
            fun host(state:ReveilStored,today:LocalDate):AppWidgetHostView = AppWidgetHostView(c).apply {
                setAppWidget(42,info)
                updateAppWidget(ReveilWidget.views(c,42,state,today))
            }
            val state=ReveilStored(edition=fixture,status=ReveilStatus.OK)
            for(today in listOf(day, day.plusDays(1))) {
                val root=host(state,today)
                val label=root.findViewById<TextView>(R.id.reveil_date).text.toString()
                assertTrue(label.contains("29 décembre 2026"))
                assertEquals(today!=day,label.startsWith("Dernière connue"))
                val list=root.findViewById<ListView>(R.id.reveil_list)
                assertNotNull(list)
                if(Build.VERSION.SDK_INT>=31) {
                    assertNotNull("Native collection adapter must attach inside the AppWidgetHostView",list.adapter)
                    assertEquals(6,list.adapter.count)
                    val row=list.adapter.getView(0,null,list)
                    assertEquals("01",row.findViewById<TextView>(R.id.reveil_index).text.toString())
                    assertEquals(fixture.headlines[0].title,row.findViewById<TextView>(R.id.reveil_headline).text.toString())
                    assertEquals(fixture.headlines[5].title,list.adapter.getView(5,null,list).findViewById<TextView>(R.id.reveil_headline).text.toString())
                }
                val density=c.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((280*density).toInt(),View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((190*density).toInt(),View.MeasureSpec.EXACTLY))
                root.layout(0,0,(280*density).toInt(),(190*density).toInt())
                assertTrue(list.height>0)
                assertTrue(root.findViewById<View>(R.id.reveil_header).isClickable)
                assertTrue(root.findViewById<View>(R.id.reveil_refresh).isClickable)
            }
            val empty=host(ReveilStored(),day)
            assertEquals("Date non vérifiée",empty.findViewById<TextView>(R.id.reveil_date).text.toString())
            assertTrue(empty.findViewById<View>(R.id.reveil_empty).isClickable)
        }
    }
    @Test fun thumbnailCodecNeverStoresOriginalAndVisitedRowIsLegible() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val large=Bitmap.createBitmap(640,360,Bitmap.Config.ARGB_8888)
        large.eraseColor(Color.rgb(64,100,175))
        val jpeg=ByteArrayOutputStream().also { large.compress(Bitmap.CompressFormat.JPEG,90,it) }.toByteArray()
        large.recycle()
        val tiny=ReveilThumbnail.fetch("https://images.courrierinternational.com/fictitious.jpg") {
            ReveilThumbnail.Reply(200,"image/jpeg",jpeg)
        }.tiny!!
        val decoded=android.graphics.BitmapFactory.decodeByteArray(tiny,0,tiny.size)
        assertTrue(decoded.width<=ReveilThumbnail.MAX_EDGE && decoded.height<=ReveilThumbnail.MAX_EDGE)
        assertTrue(tiny.size<64_000)
        decoded.recycle()
        assertNull(ReveilThumbnail.shrink(ByteArray(20){0}))
        inst.runOnMainSync {
            val row=ReveilWidget.row(c,0,fixture.headlines.first(),day,day,setOf(fixture.headlines.first().key(day)))
                .apply(c,android.widget.FrameLayout(c))
            assertEquals("✓",row.findViewById<TextView>(R.id.reveil_index).text.toString())
            assertEquals("Consulté",row.findViewById<TextView>(R.id.reveil_row_detail).text.toString())
            assertEquals(c.getColor(R.color.media_muted),row.findViewById<TextView>(R.id.reveil_headline).currentTextColor)
            assertEquals(View.GONE,row.findViewById<View>(R.id.reveil_thumbnail).visibility)
            val fallback=ReveilWidget.row(c,0,ReveilHeadline("Titre fictif sans fragment",REVEIL_URL),day,day)
                .apply(c,android.widget.FrameLayout(c))
            assertEquals("Ouvrir l’édition ↗",fallback.findViewById<TextView>(R.id.reveil_row_detail).text.toString())
        }
    }

    /** Actual RemoteViews collection click, through the private Activity and cache update.
     * Browser launch dependency is replaced in the emulator so no real URL is ever requested. */
    @Test fun widgetRowClickOpensExactUrlAndMarksOnlyThatTitle() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val c=inst.targetContext
        val before=ReveilStore.read(c)
        val oldNav=ReveilWidget.navigation
        val opened=AtomicReference<String?>()
        try {
            ReveilWidget.navigation={_,url -> opened.set(url);true}
            assertTrue(ReveilStore.write(c,ReveilStored(edition=fixture,status=ReveilStatus.OK)))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val info=AppWidgetManager.getInstance(activity).getInstalledProvidersForPackage(activity.packageName,android.os.Process.myUserHandle())
                        .first { it.provider.className==ReveilWidgetReceiver::class.java.name }
                    val host=AppWidgetHostView(activity).apply {
                        setAppWidget(42,info)
                        updateAppWidget(ReveilWidget.views(activity,42,ReveilStore.read(c),day))
                    }
                    // MainActivity stays visible as the PendingIntent sender. The native
                    // AppWidgetHostView is measured directly; do not replace the Compose root.
                    val density=activity.resources.displayMetrics.density
                    val width=(280*density).toInt()
                    val height=(320*density).toInt()
                    host.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                    host.layout(0,0,width,height)
                    val list=host.findViewById<ListView>(R.id.reveil_list)
                    assertNotNull(list)
                    assertTrue(list.adapter.count>=2)
                    // An adapter.getView() result is detached and Android correctly refuses
                    // its PendingIntent. Exercise a real child attached to the ListView.
                    assertTrue(list.childCount>=2)
                    val item=list.getChildAt(1)
                    assertSame(list,item.parent)
                    assertTrue(list.performItemClick(item,1,list.adapter.getItemId(1)))
                }
                val end=SystemClock.elapsedRealtime()+5000
                val key=fixture.headlines[1].key(day)
                while(key !in ReveilStore.read(c).consulted && SystemClock.elapsedRealtime()<end) Thread.sleep(30)
                assertEquals(fixture.headlines[1].url,opened.get())
                assertEquals(setOf(key),ReveilStore.read(c).consulted)
            }
        } finally {
            ReveilWidget.navigation=oldNav
            ReveilStore.write(c,before)
        }
    }

    @Test fun browserIntentPreservesExactFragmentWithoutStartingActivity() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val url=fixture.headlines[2].url
        val intent=ReveilWidget.browserIntent(c,url) ?: return // emulator image may not contain a browser
        val web=if(intent.action==Intent.ACTION_CHOOSER) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        } else intent
        assertNotNull(web)
        assertEquals(Intent.ACTION_VIEW,web!!.action)
        assertEquals(url,web.dataString)
        assertTrue(web.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNotNull(web.`package`)
    }

    @Test fun privateTrampolineRejectsForeignTargetsAndHeaderAlwaysOpensSource() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val header=ReveilWidget.openIntent(c,42,false)
        assertEquals(REVEIL_URL,ReveilWidget.decode(header.putExtra(ReveilWidget.EXTRA_URL,"https://unrelated.invalid/"))?.url)
        val row=ReveilWidget.openIntent(c,42,true)
        val state=ReveilStored(edition=fixture)
        val key=fixture.headlines[0].key(day)
        val target=ReveilWidget.decode(row.putExtra(ReveilWidget.EXTRA_KEY,key),state,day)!!
        assertEquals(fixture.headlines[0].url,target.url)
        assertEquals(key,target.rowKey)
        assertFalse(target.fallback)
        assertEquals(fixture.headlines[0].url,ReveilWidget.decode(row.putExtra(ReveilWidget.EXTRA_URL,"https://unrelated.invalid/"),state,day)?.url)
        assertEquals(REVEIL_URL,ReveilWidget.decode(row.putExtra(ReveilWidget.EXTRA_KEY,"stale"),state,day)?.url)
        assertTrue(ReveilWidget.decode(row,state,day)!!.fallback)
        assertNull(ReveilWidget.decode(Intent(row).setData(Uri.parse("https://unrelated.invalid/"))))
    }
}
