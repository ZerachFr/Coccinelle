package fr.deckandroid.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.core.app.ActivityScenario
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class WeightWidgetTest{
    val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    val source="11111111-2222-3333-4444-555555555555"
    val template="aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    val row="11111111-aaaa-4444-aaaa-666666666666"
    private val connection=WeightConnection("ntn_fake-test-token",source,template)
    private fun children(v:View):List<View> = if(v !is ViewGroup)listOf(v) else listOf(v)+(0 until v.childCount).flatMap{children(v.getChildAt(it))}
    @Test fun exactDecimalAndRange(){
        assertEquals(702,WeightFormat.parse("70,2"))
        assertEquals(702,WeightFormat.parse("70.2"))
        assertEquals(700,WeightFormat.parse("70"))
        assertNull(WeightFormat.parse("70.25"));assertNull(WeightFormat.parse("-2"));assertNull(WeightFormat.parse("NaN"));assertNull(WeightFormat.parse("0"))
        assertEquals("70,2",WeightFormat.display(702))
        assertEquals(682,WeightFormat.fromSlider(702,0));assertEquals(702,WeightFormat.fromSlider(702,20));assertEquals(722,WeightFormat.fromSlider(702,40))
        assertEquals(703,WeightFormat.fromSlider(702,21))
    }
    @Test fun payloadTargetsOnlyExactMeasurementTemplate(){
        val payload=WeightFormat.createBody(connection,702,LocalDate.parse("2026-12-30"))
        assertEquals(source,payload.getJSONObject("parent").getString("data_source_id"))
        assertEquals("template_id",payload.getJSONObject("template").getString("type"))
        assertEquals(template,payload.getJSONObject("template").getString("template_id"))
        assertEquals(70.2,payload.getJSONObject("properties").getJSONObject("Dosage (mg)").getDouble("number"),0.00001)
        assertEquals("2026-12-30",payload.getJSONObject("properties").getJSONObject("Date").getJSONObject("date").getString("start"))
        assertFalse(payload.has("children"))
        assertEquals(4,payload.getJSONObject("properties").length())
        val query=WeightFormat.queryBody()
        assertTrue(query.getJSONObject("filter").toString().contains("Mesure du poids"))
        assertEquals("descending",query.getJSONArray("sorts").getJSONObject(0).getString("direction"))
        assertEquals("created_time",query.getJSONArray("sorts").getJSONObject(1).getString("timestamp"))
        assertEquals(1,query.getInt("page_size"))
    }
    @Test fun scopeAndNumericParsing(){
        val page=JSONObject("""{"id":"$row","parent":{"data_source_id":"$source"},"properties":{"Nom":{"title":[{"plain_text":"Mesure du poids"}]},"Type":{"select":{"name":"⛑️ Santé"}},"Date":{"date":{"start":"2026-12-30"}},"Dosage (mg)":{"number":70.2}}}""")
        assertEquals(WeightMeasure(row,702,"2026-12-30"),WeightFormat.parsePage(page,source))
        assertNull(WeightFormat.parsePage(page,template))
        page.getJSONObject("properties").getJSONObject("Type").getJSONObject("select").put("name","Médicaments")
        assertNull(WeightFormat.parsePage(page,source))
    }
    @Test fun widgetShowsLastMeasureAndPlus(){
        InstrumentationRegistry.getInstrumentation().runOnMainSync{
            val parent=android.widget.FrameLayout(c)
            val root=WeightWidget.views(c,42,WeightSnapshot(WeightMeasure(row,702,"2026-12-30"),1),true).apply(c,parent)
            assertEquals("70,2 kg",root.findViewById<TextView>(R.id.weight_value).text.toString())
            assertTrue(root.findViewById<TextView>(R.id.weight_header).text.toString().contains("30/12/2026"))
            assertEquals("+",root.findViewById<TextView>(R.id.weight_plus).text.toString())
            val empty=WeightWidget.views(c,42,WeightSnapshot(),true).apply(c,parent)
            assertEquals("— kg",empty.findViewById<TextView>(R.id.weight_value).text.toString())
            val disconnected=WeightWidget.views(c,42,WeightSnapshot(WeightMeasure(row,702,"2026-12-30"),1),false).apply(c,parent)
            assertEquals("Connecter Notion",disconnected.findViewById<TextView>(R.id.weight_value).text.toString())
        }
    }
    @Test fun actualInputSliderAndManualEntryWithoutNetwork(){
        WeightVault.clear(c)
        try{
            ActivityScenario.launch(WeightActivity::class.java).use{scenario->
                scenario.onActivity{activity->
                    val state=WeightSnapshot(WeightMeasure(row,702,"2026-12-30"),1)
                    activity.render(connection,state,true)
                    var views=children(activity.findViewById(android.R.id.content))
                    val value=views.filterIsInstance<EditText>().single()
                    val seek=views.filterIsInstance<SeekBar>().single()
                    assertEquals(40,seek.max);assertEquals(20,seek.progress)
                    assertEquals("70,2",value.text.toString())
                    views.filterIsInstance<Button>().first{it.text.toString()=="+ 0,1"}.performClick()
                    assertEquals("70,3",value.text.toString());assertEquals(21,seek.progress)
                    value.setText("75,5")
                    assertEquals("75,5",value.text.toString());assertEquals(40,seek.progress)
                    assertTrue(views.filterIsInstance<Button>().first{it.text.toString()=="Enregistrer dans Notion"}.isEnabled)
                    value.setText("");assertFalse(views.filterIsInstance<Button>().first{it.text.toString()=="Enregistrer dans Notion"}.isEnabled)
                    activity.render(connection,WeightSnapshot(checked=1),true)
                    views=children(activity.findViewById(android.R.id.content))
                    assertFalse(views.filterIsInstance<SeekBar>().single().isEnabled)
                    assertFalse(views.filterIsInstance<Button>().first{it.text.toString()=="Enregistrer dans Notion"}.isEnabled)
                }
            }
        }finally{WeightVault.clear(c)}
    }
    @Test fun pendingCreateGuardsAndEncryptedStorage(){
        WeightVault.clear(c)
        try{
            val state=WeightSnapshot(WeightMeasure(row,702,"2026-12-30"),1)
            WeightVault.save(c,connection,state)
            assertEquals(state,WeightVault.snapshot(c))
            assertFalse(java.io.File(c.noBackupFilesDir,"notion-weight.enc").readBytes().toString(Charsets.UTF_8).contains("ntn_fake-test-token"))
            assertTrue(WeightVault.begin(c,connection.revision));assertFalse(WeightVault.begin(c,connection.revision))
            WeightVault.refresh(c,connection.revision,WeightSnapshot(checked=2))
            assertTrue(WeightVault.snapshot(c).pending)
            WeightVault.finish(c,connection.revision,WeightMeasure(template,703,"2026-12-30"))
            assertFalse(WeightVault.snapshot(c).pending);assertEquals(703,WeightVault.snapshot(c).latest!!.tenths)
            WeightVault.refresh(c,connection.revision,state)
            assertEquals(703,WeightVault.snapshot(c).latest!!.tenths)
        }finally{WeightVault.clear(c)}
    }
}
