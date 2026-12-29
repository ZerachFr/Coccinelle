package fr.deckandroid.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetHostView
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
    @Test fun privateTrampolineRejectsForeignTargetsAndHeaderAlwaysOpensSource() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val header=ReveilWidget.openIntent(c,42,false)
        assertEquals(REVEIL_URL,ReveilWidget.decode(header.putExtra(ReveilWidget.EXTRA_URL,"https://unrelated.invalid/")))
        val row=ReveilWidget.openIntent(c,42,true)
        assertEquals(fixture.headlines[0].url,ReveilWidget.decode(row.putExtra(ReveilWidget.EXTRA_URL,fixture.headlines[0].url)))
        assertEquals(REVEIL_URL,ReveilWidget.decode(row.putExtra(ReveilWidget.EXTRA_URL,"https://unrelated.invalid/")))
        assertNull(ReveilWidget.decode(Intent(row).setData(Uri.parse("https://unrelated.invalid/"))))
    }
}
