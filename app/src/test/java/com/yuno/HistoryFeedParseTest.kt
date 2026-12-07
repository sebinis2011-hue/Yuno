package com.yuno

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class HistoryFeedParseTest {
    @Test
    fun parsesLegacyModernAndShortHistoryItems() {
        val root = JSONObject(
            """{
              "contents":[
                {"itemSectionRenderer":{"contents":[
                  {"videoRenderer":{"videoId":"abcdefghijk","title":{"simpleText":"Legacy watched"}}},
                  {"richItemRenderer":{"content":{"lockupViewModel":{
                    "contentId":"lockup00001","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                    "metadata":{"lockupMetadataViewModel":{"title":{"content":"Modern watched"}}}
                  }}}},
                  {"reelItemRenderer":{"videoId":"reelshort01","headline":{"simpleText":"Short watched"}}},
                  {"shortsLockupViewModel":{"entityId":"shorts-shelf-item-shorts00001","overlayMetadata":{"primaryText":{"content":"New short"}}}}
                ]}},
                {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"history-next"}}}}
              ]
            }""",
        )

        val page = InnerTube.parseHistoryFeed(root)

        assertEquals(
            listOf("abcdefghijk", "lockup00001", "reelshort01", "shorts00001"),
            page.videos.map { it.id },
        )
        assertEquals(
            listOf("Legacy watched", "Modern watched", "Short watched", "New short"),
            page.videos.map { it.title },
        )
        assertEquals("history-next", page.next)
    }

    @Test
    fun parsesShortsLockupsWithReelAndInlineWatchEndpoints() {
        val root = JSONObject(
            """{
              "contents":[
                {"shortsLockupViewModel":{
                  "onTap":{"innertubeCommand":{"reelWatchEndpoint":{"videoId":"tapShort001"}}},
                  "overlayMetadata":{"primaryText":{"content":"Reel endpoint short"}}
                }},
                {"shortsLockupViewModel":{
                  "inlinePlayerData":{"onVisible":{"innertubeCommand":{"watchEndpoint":{"videoId":"inline00001"}}}},
                  "overlayMetadata":{"primaryText":{"content":"Inline endpoint short"}}
                }}
              ]
            }""",
        )

        val page = InnerTube.parseHistoryFeed(root)

        assertEquals(listOf("tapShort001", "inline00001"), page.videos.map { it.id })
        assertEquals(
            listOf("Reel endpoint short", "Inline endpoint short"),
            page.videos.map { it.title },
        )
    }

    @Test
    fun historyRequestParserDoesNotNeedAnItemSectionWrapper() {
        val root = JSONObject("""{"contents":{"videoRenderer":{"videoId":"abcdefghijk","title":{"simpleText":"Watched"}}}}""")
        assertEquals(listOf("abcdefghijk"), InnerTube.parseFeed(root).videos.map { it.id })
    }
}
