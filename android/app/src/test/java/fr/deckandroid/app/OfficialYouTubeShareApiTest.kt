package fr.deckandroid.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class OfficialYouTubeShareApiTest {
    @Test fun officialEndpointsOnly() {
        var posts = 0
        val transport = object : MusicShareTransport {
            override fun get(path: String, params: Map<String,String>): JSONObject = when(path) {
                "channels" -> { assertEquals("true", params["mine"]); JSONObject("""{"items":[{"id":"UCtest","snippet":{"title":"Chaîne"}}]}""") }
                "playlists" -> JSONObject("""{"items":[{"id":"$TEST_PLAYLIST","snippet":{"title":"Test","channelId":"UCtest"},"status":{"privacyStatus":"private"}}]}""")
                "videos" -> JSONObject("""{"items":[{"id":"$TEST_VIDEO","snippet":{"title":"Test","channelTitle":"Artiste"},"status":{"privacyStatus":"public","uploadStatus":"processed"},"contentDetails":{"duration":"PT1M"}}]}""")
                "playlistItems" -> { assertEquals(TEST_VIDEO,params["videoId"]); assertEquals(TEST_PLAYLIST,params["playlistId"]); JSONObject("""{"items":[]}""") }
                else -> error("Unexpected API endpoint")
            }
            override fun post(path: String, params: Map<String,String>, body: JSONObject): JSONObject {
                assertEquals("playlistItems", path); val snippet = body.getJSONObject("snippet")
                assertEquals(TEST_PLAYLIST, snippet.getString("playlistId"))
                assertEquals(TEST_VIDEO, snippet.getJSONObject("resourceId").getString("videoId"))
                posts++
                return JSONObject().put("id", "test").put("snippet", snippet)
            }
        }
        val controller = MusicShareController(FakeMusicStore(), OfficialYouTubeShareApi(transport))
        val prepared = controller.prepareExact(TEST_VIDEO)
        assertEquals(0, posts)
        assertEquals(MusicAddResult.ADDED, controller.add(prepared,TEST_VIDEO,true))
        assertEquals(1,posts)
    }
    @Test fun ambiguousAntiDuplicateResponseStopsInsertion() {
        val api = OfficialYouTubeShareApi(object: MusicShareTransport {
            override fun get(path: String, params: Map<String,String>) = JSONObject("""{"items":[{"contentDetails":{}}]}""")
            override fun post(path:String,params:Map<String,String>,body:JSONObject):JSONObject = error("No insert")
        })
        assertThrows(MusicShareFailure::class.java) { api.contains(TEST_PLAYLIST,TEST_VIDEO) }
    }
}
