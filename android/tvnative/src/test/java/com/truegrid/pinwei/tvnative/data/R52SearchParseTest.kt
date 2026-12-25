package com.truegrid.pinwei.tvnative.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R51 / R52 确定性回归：
 * - parsePersons 兼容线上 /v1/person/search 结构（persons / tmdb_id 数字 / profile / known_for[]）；
 * - SearchResult.works 去重按 (id, extId)，不同 extId 的榜单条目不被误合并。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R52SearchParseTest {
    @Test
    fun parsePersonsAcceptsOnlineShapeWithTmdbIdProfileKnownFor() {
        val arr = JSONArray()
            .put(
                JSONObject()
                    .put("tmdb_id", 12345)
                    .put("name", "张三")
                    .put("profile", "/abc.jpg")
                    .put("known_for", JSONArray().put("影片A").put(JSONObject().put("title", "影片B"))),
            )
            .put(JSONObject().put("id", "p2").put("title", "李四").put("known_for", "导演作品C"))
        val list = ApiClient.parsePersons(arr)
        assertEquals(2, list.size)
        assertEquals("12345", list[0].id)
        assertEquals("张三", list[0].name)
        assertEquals("/abc.jpg", list[0].image)
        assertEquals("影片A、影片B", list[0].knownFor)
        assertEquals("p2", list[1].id)
        assertEquals("李四", list[1].name)
        assertEquals("导演作品C", list[1].knownFor)
    }

    @Test
    fun searchResultWorksKeepsDistinctExtIds() {
        val a = WorkItem(id = 0, extId = "db100", title = "甲", poster = null, workType = "movie", year = null, douban = null, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null)
        val b = a.copy(extId = "db200", title = "乙")
        val c = a.copy(title = "甲重复")
        val r = SearchResult(exact = listOf(a), title = listOf(b, c), related = emptyList())
        assertEquals(listOf("db100", "db200"), r.works.map { it.extId })
        assertTrue(r.works.none { it.title == "甲重复" })
    }
}
