package fr.deckandroid.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class YouTubePlaylistParserTest {
    @Test fun playlistHeaderTakesPriorityOverFirstTrackAndAlbum() {
        val page = JSONObject("""{
            "header":{"musicDetailHeaderRenderer":{
                "title":{"runs":[{"text":"Playlist de test"}]},
                "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/test/small.jpg","width":120,"height":120},
                    {"url":"https://lh3.googleusercontent.com/test-large","width":544,"height":544}
                ]}}}
            }},
            "contents":{"musicResponsiveListItemRenderer":{
                "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Premier morceau"}]}}}],
                "menu":{"musicDetailHeaderRenderer":{"title":{"runs":[{"text":"Album sans rapport"}]}}}
            }}
        }""")
        assertEquals(YouTubePlaylistInfo("Playlist de test", "https://lh3.googleusercontent.com/test-large"), YouTubePlaylistParser.parse(page))
    }

    @Test fun responsiveHeaderInsideContentsUsesRealTitleAndCover() {
        val page = JSONObject("""{
            "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"musicResponsiveHeaderRenderer":{
                   "title":{"runs":[{"text":"Titre "},{"text":"complet"}]},
                   "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://yt3.ggpht.com/test","width":300,"height":300}]}}}
                }}
            ]}}}}]}}
        }""")
        assertEquals("Titre complet", YouTubePlaylistParser.parse(page)?.title)
        assertEquals("https://yt3.ggpht.com/test", YouTubePlaylistParser.parse(page)?.imageUrl)
    }

    @Test fun trackOnlyDataNeverInventsPlaylistName() {
        val page = JSONObject("""{"contents":{"musicResponsiveListItemRenderer":{
           "musicDetailHeaderRenderer":{"title":{"runs":[{"text":"Album du premier morceau"}]}}
        }}}""")
        assertNull(YouTubePlaylistParser.parse(page))
    }

    @Test fun basicPlaylistMetadataAllowsTitleWhenCoverIsMissing() {
        val page = JSONObject("""{"metadata":{"playlistMetadataRenderer":{"title":"Playlist nommée"}}}""")
        assertEquals(YouTubePlaylistInfo("Playlist nommée", ""), YouTubePlaylistParser.parse(page))
    }

    @Test fun untrustedThumbnailHostsAndSchemesAreRejected() {
        assertFalse(YouTubePlaylistParser.isTrustedThumbnail("http://i.ytimg.com/test"))
        assertFalse(YouTubePlaylistParser.isTrustedThumbnail("https://ytimg.com.example.org/test"))
        assertFalse(YouTubePlaylistParser.isTrustedThumbnail("https://a@i.ytimg.com/test"))
        assertFalse(YouTubePlaylistParser.isTrustedThumbnail("https://i.ytimg.com:444/test"))
        assertTrue(YouTubePlaylistParser.isTrustedThumbnail("https://i.ytimg.com/vi/test"))
        val page = JSONObject("""{"header":{"musicDetailHeaderRenderer":{
          "title":{"simpleText":"Nom"},
          "thumbnail":{"thumbnails":[{"url":"https://evil.example/cover","width":2000,"height":2000},
                                     {"url":"https://i.ytimg.com/legal","width":120,"height":120}]}
        }}}""")
        assertEquals("https://i.ytimg.com/legal", YouTubePlaylistParser.parse(page)?.imageUrl)
    }
}
