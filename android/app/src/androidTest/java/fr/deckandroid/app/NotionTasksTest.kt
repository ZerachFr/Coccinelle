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
    @Test fun viewIdOnlyAcceptsNotion(){
        assertEquals(source,TaskFormat.id(source.replace("-","")))
        assertEquals(source,TaskFormat.id("https://www.notion.so/page?v="+source))
        assertNull(TaskFormat.id("https://example.com/?v="+source))
    }
    @Test fun taskParsesOnlyChosenSource(){
        val page=JSONObject("""{"object":"page","id":"$task","parent":{"type":"data_source_id","data_source_id":"$source"},"properties":{"Nom":{"type":"title","title":[{"plain_text":"Une "},{"plain_text":"tâche"}]},"Status":{"status":{"name":"Terminé"}},"Date":{"date":{"start":"2026-12-30"}}}}""")
        val row=TaskFormat.task(page,source)!!
        assertEquals("Une tâche",row.title)
        assertEquals("Terminé",row.status)
        assertEquals("2026-12-30",row.date)
        assertEquals("https://www.notion.so/"+task.replace("-",""),row.url)
        assertNull(TaskFormat.task(page,task))
    }
    @Test fun headerNeverCallsOldSnapshotFresh(){
        assertTrue(NotionTasksWidget.header(TaskSnapshot(checked=1,count=4),true,now=4000000).contains("actualiser"))
        assertTrue(NotionTasksWidget.header(TaskSnapshot(),false).contains("Notion"))
    }
    @Test fun encryptedCacheClearsAndChecksRevision(){
        TaskVault.clear(c)
        try{
            val conn=TaskConnection("fake-test-token",source,source)
            val snapshot=TaskSnapshot(listOf(NotionTask(task,"Exemple","Actif","2026-12-30")),1,123)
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
