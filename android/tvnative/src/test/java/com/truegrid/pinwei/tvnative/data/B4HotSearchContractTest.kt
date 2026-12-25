package com.truegrid.pinwei.tvnative.data

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.ServerSocket

/**
 * B4 热搜接口契约确定性回归（#10 8055315263）：
 * - GET /v1/hot/search?lang=&region=&limit=10，limit 上限 10；
 * - 200 + ready:false / groups:{} → 整块不渲染；
 * - 四组口径（PM 12:02 定稿）：movie / series / variety / anime 各自独立成组，空组不渲染，region_label 由后端下发；
 * - 503 沿用 ApiClient R77 自动重试一次，持续失败如实报错。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class B4HotSearchContractTest {

    private fun readyPayload(): JSONObject = JSONObject("""
        {"ready":true,"date":"2026-12-25 12:00","lang":"zh","region":"cn",
         "region_label":"中国内地","stale_days":0,
         "groups":{
           "movie":{"total":1,"items":[
             {"keyword":"星际穿越","title":"星际穿越","title_orig":"Interstellar",
              "work_type":"movie","tmdb_id":157336,"id":157336,"rank":1,"score":8.4,
              "source":"region","poster":"https://img/1.jpg"}]},
           "series":{"total":1,"items":[
             {"keyword":"庆余年","title":"庆余年","work_type":"series","tmdb_id":999,
              "id":-999,"rank":1,"score":8.0,"source":"region","poster":"https://img/2.jpg"}]},
           "anime":{"total":1,"items":[
             {"keyword":"千与千寻","title":"千与千寻","work_type":"anime","tmdb_id":129,
              "id":-129,"rank":1,"score":9.0,"source":"region","poster":"https://img/3.jpg"}]},
           "variety":{"total":1,"items":[
             {"keyword":"歌手","title":"歌手","work_type":"variety","tmdb_id":555,
              "id":-555,"rank":1,"score":7.5,"source":"region","poster":"https://img/4.jpg"}]}
         }}
    """.trimIndent())

    @Test
    fun readyFalseOrEmptyGroupsNeverRender() {
        val d = ApiClient.parseHotSearch(JSONObject("""{"ready":false,"groups":{}}"""))
        assertFalse(d.ready)
        assertTrue(ApiClient.hotSearchSections(d).isEmpty())

        val emptyItems = ApiClient.parseHotSearch(JSONObject("""{"ready":true,"groups":{"movie":{"total":0,"items":[]}}}"""))
        assertTrue(ApiClient.hotSearchSections(emptyItems).isEmpty())
    }

    @Test
    fun missingOrEmptyAnimeGroupNeverRenders() {
        val noAnimeKey = ApiClient.parseHotSearch(JSONObject("""
            {"ready":true,"groups":{"movie":{"total":1,"items":[
              {"keyword":"星际穿越","title":"星际穿越","work_type":"movie","tmdb_id":157336,"id":157336,"rank":1}]}}}
        """.trimIndent()))
        assertEquals(listOf("hot_search_movie"), ApiClient.hotSearchSections(noAnimeKey).map { it.labelKey })

        val emptyAnime = ApiClient.parseHotSearch(JSONObject("""
            {"ready":true,"groups":{"movie":{"total":1,"items":[
              {"keyword":"星际穿越","title":"星际穿越","work_type":"movie","tmdb_id":157336,"id":157336,"rank":1}]},
              "anime":{"total":0,"items":[]}}}
        """.trimIndent()))
        assertEquals(listOf("hot_search_movie"), ApiClient.hotSearchSections(emptyAnime).map { it.labelKey })
    }

    @Test
    fun parseHotSearchKeepsBackendRegionLabelAndIdConvention() {
        val d = ApiClient.parseHotSearch(readyPayload())
        assertTrue(d.ready)
        assertEquals("中国内地", d.regionLabel)
        assertEquals(0, d.staleDays)
        val m = d.groups["movie"]!!.first()
        assertEquals(157336L, m.tmdbId)
        assertEquals(157336L, m.id)
        assertTrue(m.canOpenDetail)
        assertEquals(157336L, m.toWorkItem().id)
        assertEquals(-999L, d.groups["series"]!!.first().id)
        assertEquals(999L, d.groups["series"]!!.first().tmdbId)
    }

    @Test
    fun sectionsKeepFourIndependentGroupsAndCapTen() {
        val d = ApiClient.parseHotSearch(readyPayload())
        val secs = ApiClient.hotSearchSections(d)
        assertEquals(
            listOf("hot_search_movie", "hot_search_series", "hot_search_variety", "hot_search_anime"),
            secs.map { it.labelKey },
        )
        assertEquals("庆余年", secs[1].items.single().title)
        assertFalse(secs[1].items.single().isAnime)
        assertEquals("千与千寻", secs[3].items.single().title)
        assertTrue(secs[3].items.single().isAnime)

        // 单组超过 10 条时只取 rank 前十
        val many = JSONObject("""{"ready":true,"groups":{"movie":{"total":12,"items":[]}}}""")
        val arr = org.json.JSONArray()
        (1..12).forEach { r ->
            arr.put(JSONObject().put("keyword", "片$r").put("title", "片$r")
                .put("work_type", "movie").put("tmdb_id", 1000 + r).put("rank", r))
        }
        many.getJSONObject("groups").getJSONObject("movie").put("items", arr)
        val capped = ApiClient.hotSearchSections(ApiClient.parseHotSearch(many))
        assertEquals(10, capped.first().items.size)
        assertEquals("片1", capped.first().items.first().title)
    }

    @Test
    fun langAndRegionNormalizeToContractWhitelist() {
        assertEquals("zh-Hant", ApiClient.normalizeHotSearchLang("hant"))
        assertEquals("zh-HK", ApiClient.normalizeHotSearchLang("zh-hk"))
        assertEquals("ja", ApiClient.normalizeHotSearchLang("ja"))
        assertEquals("zh", ApiClient.normalizeHotSearchLang("fr"))
        assertEquals("cn", ApiClient.normalizeHotSearchRegion("invalid"))
        assertEquals("huayu", ApiClient.normalizeHotSearchRegion("huayu"))
        assertTrue(ApiClient.hotSearchRegionFromLocale() in setOf(
            "cn", "hk", "tw", "jp", "kr", "us", "eu", "latam", "sea", "in", "other"
        ))
    }

    @Test
    fun hotSearchHttpContractAnd503Retry() {
        val socket = ServerSocket(0)
        val paths = mutableListOf<String>()
        val statuses = listOf(503, 200)
        val thread = Thread {
            repeat(statuses.size) { i ->
                runCatching {
                    socket.accept().use { conn ->
                        paths.add(conn.getInputStream().bufferedReader().readLine().orEmpty())
                        val body = """{"ready":false,"groups":{}}"""
                        val bytes = body.toByteArray()
                        val head = "HTTP/1.1 ${statuses[i]} ${if (statuses[i] == 200) "OK" else "Service Unavailable"}\r\n" +
                            "Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        conn.getOutputStream().use { out ->
                            out.write(head.toByteArray())
                            if (statuses[i] == 200) out.write(bytes)
                            out.flush()
                        }
                    }
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        val oldBase = ApiClient.baseUrl
        try {
            ApiClient.baseUrl = "http://127.0.0.1:${socket.localPort}"
            val d = runBlocking { ApiClient.hotSearch(lang = "hant", region = "jp", limit = 99) }
            assertFalse(d.ready)
            assertEquals(2, paths.size)
            assertTrue(paths[0].startsWith("GET /v1/hot/search?lang=zh-Hant&region=jp&limit=10 "))
        } finally {
            ApiClient.baseUrl = oldBase
            socket.close()
        }
    }
}
