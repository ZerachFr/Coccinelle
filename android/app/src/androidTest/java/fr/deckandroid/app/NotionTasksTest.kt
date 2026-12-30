package fr.deckandroid.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotionTasksTest{
    val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val source="11111111-2222-3333-4444-555555555555"
    private val task="aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    @Test fun formUsesOnlyTwoFieldsByDefault(){
        val credential="ntn_fake-test-token"
        val validated=TaskInput.validate(" \u200B"+credential+"\n","\uFEFF"+source.replace("-","‐")+"\u200B","bad-view",false)
        assertEquals(credential,validated.connection?.token)
        assertEquals(source,validated.connection?.source)
        assertEquals("",validated.connection?.view)
        assertEquals("token",TaskInput.validate("",source,"",false).field)
        assertEquals("source",TaskInput.validate(credential,"oops","",false).field)
        assertEquals("view",TaskInput.validate(credential,source,"",true).field)
        assertEquals(source,TaskInput.validate(credential,"collection://"+source,"",false).connection?.source)
    }
    @Test fun actualFormDistinguishesTheFields(){
        TaskVault.clear(c)
        androidx.test.core.app.ActivityScenario.launch(NotionTasksActivity::class.java).use{scenario->
            scenario.onActivity{activity->
                fun flatten(v:android.view.View):List<android.view.View>{
                    if(v !is android.view.ViewGroup)return listOf(v)
                    return listOf(v)+(0 until v.childCount).flatMap{flatten(v.getChildAt(it))}
                }
                val views=flatten(activity.findViewById(android.R.id.content))
                val fields=views.filterIsInstance<android.widget.EditText>()
                assertEquals(3,fields.size)
                assertEquals(android.view.View.GONE,fields[2].visibility)
                val confirm=views.filterIsInstance<android.widget.Button>().first{it.text.toString()=="Vérifier et connecter"}
                fields[0].setText("ntn_fake-test-token")
                fields[1].setText("source-invalide")
                confirm.performClick()
                assertTrue(fields[1].error.toString().startsWith("Source invalide"))
                assertNull(fields[0].error)
                fields[1].setText(source)
                views.filterIsInstance<android.widget.CheckBox>().single().isChecked=true
                confirm.performClick()
                assertTrue(fields[2].error.toString().startsWith("Vue invalide"))
            }
        }
        TaskVault.clear(c)
    }
    @Test fun compactCardRotatesTitlesAndOneTaskStaysStatic(){
        val first=NotionTask(task,"Première tâche","Actif","2026-12-30",emoji="🐞")
        val second=NotionTask(source,"Deuxième tâche","Prévu","2026-12-31",emoji="🥦")
        val now=System.currentTimeMillis()
        InstrumentationRegistry.getInstrumentation().runOnMainSync{
            val parent=android.widget.FrameLayout(c)
            val state=TaskSnapshot(listOf(first,second),2,now)
            val root=NotionTasksWidget.views(c,42,state,true).apply(c,parent)
            val flip=root.findViewById<android.widget.ViewFlipper>(R.id.notion_tasks_flipper)
            assertEquals(2,flip.childCount)
            assertEquals(5500,flip.flipInterval)
            assertTrue(flip.isAutoStart)
            assertEquals("Première tâche",flip.currentView.findViewById<android.widget.TextView>(R.id.notion_task_slide_title).text.toString())
            val firstIcon=(flip.currentView.findViewById<android.widget.ImageView>(R.id.notion_task_slide_icon).drawable as android.graphics.drawable.BitmapDrawable).bitmap
            flip.showNext()
            assertEquals("Deuxième tâche",flip.currentView.findViewById<android.widget.TextView>(R.id.notion_task_slide_title).text.toString())
            val secondIcon=(flip.currentView.findViewById<android.widget.ImageView>(R.id.notion_task_slide_icon).drawable as android.graphics.drawable.BitmapDrawable).bitmap
            assertFalse(firstIcon.sameAs(secondIcon))
            val single=NotionTasksWidget.views(c,42,TaskSnapshot(listOf(first),1,now),true).apply(c,parent)
            assertEquals(android.view.View.GONE,single.findViewById<android.view.View>(R.id.notion_tasks_flipper).visibility)
            assertEquals("Première tâche",single.findViewById<android.widget.TextView>(R.id.notion_tasks_static).text.toString())
            assertTrue(firstIcon.sameAs((single.findViewById<android.widget.ImageView>(R.id.notion_tasks_icon).drawable as android.graphics.drawable.BitmapDrawable).bitmap))
        }
    }
    @Test fun screenshotsAllowedForTasksButNotCredentials(){
        TaskVault.clear(c)
        try{
            TaskVault.save(c,TaskConnection("ntn_fake-test-token","",source),TaskSnapshot(listOf(NotionTask(task,"Exemple","Actif","2026-12-30")),1,System.currentTimeMillis()))
            androidx.test.core.app.ActivityScenario.launch(NotionTasksActivity::class.java).use{scenario->
                scenario.onActivity{activity->
                    val secure=android.view.WindowManager.LayoutParams.FLAG_SECURE
                    assertEquals(0,activity.window.attributes.flags and secure)
                    fun flatten(v:android.view.View):List<android.view.View>{
                        if(v !is android.view.ViewGroup)return listOf(v)
                        return listOf(v)+(0 until v.childCount).flatMap{flatten(v.getChildAt(it))}
                    }
                    val views=flatten(activity.findViewById(android.R.id.content))
                    assertTrue(views.filterIsInstance<android.widget.TextView>().any{it.text.toString()=="Exemple"})
                    views.filterIsInstance<android.widget.Button>().first{it.text.toString()=="Paramètres de connexion"}.performClick()
                    assertEquals(secure,activity.window.attributes.flags and secure)
                }
            }
        }finally{TaskVault.clear(c)}
    }
    @Test fun createUsesDefaultTemplateAndOnlyExplicitFields(){
        val api=TaskApi(TaskConnection("ntn_fake-test-token","",source))
        val body=api.createBody("Préparer un cours","2027-01-03")
        assertEquals(source,body.getJSONObject("parent").getString("data_source_id"))
        assertEquals("default",body.getJSONObject("template").getString("type"))
        assertEquals("Préparer un cours",body.getJSONObject("properties").getJSONObject("Nom").getJSONArray("title")
            .getJSONObject(0).getJSONObject("text").getString("content"))
        assertEquals("2027-01-03",body.getJSONObject("properties").getJSONObject("Date").getJSONObject("date").getString("start"))
        assertFalse(body.has("children"))
        assertFalse(body.getJSONObject("properties").has("Status"))
        assertFalse(api.createBody("Sans date",null).getJSONObject("properties").has("Date"))
    }
    @Test fun plusOpensCreationEntryWithoutAWrite(){
        TaskVault.clear(c)
        try{
            TaskVault.save(c,TaskConnection("ntn_fake-test-token","",source),TaskSnapshot())
            val intent=android.content.Intent(c,NotionTasksActivity::class.java).putExtra("mode","new")
            androidx.test.core.app.ActivityScenario.launch<NotionTasksActivity>(intent).use{scenario->
                scenario.onActivity{activity->
                    fun flatten(v:android.view.View):List<android.view.View>{
                        if(v !is android.view.ViewGroup)return listOf(v)
                        return listOf(v)+(0 until v.childCount).flatMap{flatten(v.getChildAt(it))}
                    }
                    val views=flatten(activity.findViewById(android.R.id.content))
                    assertTrue(views.filterIsInstance<android.widget.TextView>().any{it.text.toString()=="Nouvelle tâche"})
                    val add=views.filterIsInstance<android.widget.Button>().first{it.text.toString().startsWith("Continuer")}
                    assertFalse(add.isEnabled)
                    assertTrue(views.filterIsInstance<android.widget.Button>().any{it.text.toString()=="Demander à ChatGPT"})
                }
            }
        }finally{TaskVault.clear(c)}
    }
    @Test fun supportedIconsAndSafeFallback(){
        val native=JSONObject("""{"type":"icon","icon":{"name":"pizza","color":"blue"}}""")
        assertEquals("https://www.notion.so/icons/pizza_blue.svg",TaskIcons.url(native))
        assertEquals("🐞",TaskIcons.emoji(JSONObject("""{"type":"emoji","emoji":"🐞"}""")))
        assertEquals("",TaskIcons.url(JSONObject("""{"type":"external","external":{"url":"https://example.com/tracker.png"}}""")))
        assertTrue(TaskIcons.allowed("https://s3-us-west-2.amazonaws.com/public.notion-static.com/example/image.png"))
        assertFalse(TaskIcons.allowed("https://www.notion.so.evil.example/icons/pizza_blue.svg"))
        assertFalse(TaskIcons.allowed("http://www.notion.so/icons/pizza_blue.svg"))
        val svg="""<svg viewBox="0 0 24 24"><path fill="#123456" d="M2 2 H22 V22 H2 Z"/></svg>"""
        val image=TaskIcons.nativeBitmap(svg.toByteArray())!!
        assertEquals(32,image.width)
        assertNotEquals(0,image.getPixel(16,16))
        assertNull(TaskIcons.bitmap(NotionTask(task,"Sans icône","","")))
        assertNull(TaskIcons.nativeBitmap("""<svg viewBox="0 0 24 24"><script>ignored</script><path d="M0 0"/></svg>""".toByteArray()))
    }
    @Test fun viewIdOnlyAcceptsNotion(){
        assertEquals(source,TaskFormat.id(source.replace("-","")))
        assertEquals(source,TaskFormat.id("https://www.notion.so/page?v="+source))
        assertNull(TaskFormat.id("https://example.com/?v="+source))
    }
    @Test fun taskParsesOnlyChosenSource(){
        val page=JSONObject("""{"object":"page","id":"$task","icon":{"type":"emoji","emoji":"📚"},"parent":{"type":"data_source_id","data_source_id":"$source"},"properties":{"Nom":{"type":"title","title":[{"plain_text":"Une "},{"plain_text":"tâche"}]},"Status":{"status":{"name":"Terminé"}},"Date":{"date":{"start":"2026-12-30"}}}}""")
        val row=TaskFormat.task(page,source)!!
        assertEquals("Une tâche",row.title)
        assertEquals("📚",row.emoji)
        assertEquals("Terminé",row.status)
        assertEquals("2026-12-30",row.date)
        assertEquals("https://www.notion.so/"+task.replace("-",""),row.url)
        assertNull(TaskFormat.task(page,task))
    }
    @Test fun directRulesAndDiagnostic(){
        val filters=TaskRules.filters(java.time.LocalDate.parse("2026-12-30"),listOf("Actif","Prévu"))
        assertEquals(6,filters.size)
        assertTrue(filters[0].toString().contains("2026-12-30"))
        assertTrue(filters[1].toString().contains("ASAP"))
        assertTrue(filters[2].toString().contains("2027-01-06"))
        assertTrue(filters[4].toString().contains("2027-03-30"))
        assertTrue(filters[5].toString().contains("2027-12-30"))
        assertTrue(TaskApi.message(TaskApiException(400,"Requête de la vue","validation_error")).contains("HTTP 400"))
        assertTrue(NotionTasksWidget.header(TaskSnapshot(checked=1,count=4,direct=true),true,now=1).contains("ToDo"))
    }
    @Test fun verifiedDatabaseParentIsAcceptedOnlyAfterScopedQuery(){
        val page=JSONObject("""{"object":"page","id":"$task","parent":{"type":"database_id","database_id":"$source"},"properties":{"Nom":{"type":"title","title":[{"plain_text":"Une tâche"}]}}}""")
        assertNull(TaskFormat.task(page,source,source))
        assertNotNull(TaskFormat.task(page,source,source,true))
        assertNull(TaskFormat.task(page,source,task,true))
    }
    @Test fun headerNeverCallsOldSnapshotFresh(){
        assertTrue(NotionTasksWidget.header(TaskSnapshot(checked=1,count=4),true,now=4000000).contains("actualiser"))
        assertTrue(NotionTasksWidget.header(TaskSnapshot(),false).contains("Notion"))
    }
    @Test fun encryptedCacheClearsAndChecksRevision(){
        TaskVault.clear(c)
        try{
            val conn=TaskConnection("fake-test-token",source,source)
            val snapshot=TaskSnapshot(listOf(NotionTask(task,"Exemple","Actif","2026-12-30",emoji="📅")),1,123)
            TaskVault.save(c,conn,snapshot)
            assertEquals(conn,TaskVault.connection(c))
            assertEquals(snapshot,TaskVault.snapshot(c))
            assertFalse(java.io.File(c.noBackupFilesDir,"notion-tasks.enc").readBytes().toString(Charsets.UTF_8).contains("fake-test-token"))
            TaskVault.update(c,"wrong",TaskSnapshot())
            assertEquals(snapshot,TaskVault.snapshot(c))
            val widget=NotionTasksWidget.views(c,42,snapshot,true)
            assertNotNull(widget)
        }finally{TaskVault.clear(c)}
        assertNull(TaskVault.connection(c))
        assertTrue(TaskVault.snapshot(c).rows.isEmpty())
    }
}
