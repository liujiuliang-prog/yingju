package com.truegrid.pinwei.tvnative.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 2.61-1：推荐出口端上二次闸门回归（对应 liu #10 8277144706 的 region=null 线索）。
 * 与后端 worker_entry.py:_region_group_match 严格同源；不做无约束回退。
 */
class RecoGateTest {

    private fun work(
        id: Long,
        region: String? = null,
        countries: List<String>? = null,
        langTags: List<String>? = null,
    ) = WorkItem(
        id = id,
        title = "W$id",
        poster = null,
        workType = "tv",
        year = 2024,
        douban = null,
        voteAvg = 8.0,
        scoreSrc = "tmdb",
        genres = null,
        reason = null,
        runtime = null,
        region = region,
        slot = null,
        slotKey = null,
        langTags = langTags,
        countryCodes = countries,
    )

    @Test
    fun regionNullWithCountriesUsCaIsKeptUnderUsJp() {
        // LIU 线上实测 /v1/recommend/tv/curated?region=us,jp&langTags=en,ja：
        // 24 部剧集 region 全为 null、countries 全为 US/CA —— 端上不得误剔
        val works = listOf(
            work(1, region = null, countries = listOf("US"), langTags = listOf("en")),
            work(2, region = null, countries = listOf("CA"), langTags = listOf("en")),
            work(3, region = null, countries = listOf("GB", "US"), langTags = listOf("en")),
        )
        val kept = RecoGate.filterHardConstraints(works, "us,jp", "en,ja")
        assertEquals(3, kept.size)
        assertEquals(listOf("1", "2", "3"), kept.map { it.itemKey })
    }

    @Test
    fun regionNullWithoutCountriesIsRejectedInsteadOfUnconstrainedFallback() {
        val works = listOf(
            work(1, region = null, countries = null, langTags = listOf("en")),
            work(2, region = null, countries = emptyList(), langTags = listOf("en")),
        )
        assertTrue("无任何地区信息时严守硬约束，不得无约束放行",
            RecoGate.filterHardConstraints(works, "us,jp", "en,ja").isEmpty())
    }

    @Test
    fun regionBucketIsUsedOnlyWhenCountriesMissing() {
        assertTrue(RecoGate.regionGroupMatch(listOf("us", "jp"), "us", null))
        assertFalse(RecoGate.regionGroupMatch(listOf("us", "jp"), "cn", null))
        assertFalse("countries 细项存在时只认细项，避免旧粗桶错位污染",
            RecoGate.regionGroupMatch(listOf("us", "jp"), "us", listOf("CN")))
    }

    @Test
    fun allConstraintDoesNotFilterAnything() {
        val works = listOf(
            work(1, region = null, countries = null, langTags = listOf("zh")),
            work(2, region = "cn", countries = listOf("CN"), langTags = null),
        )
        assertEquals(2, RecoGate.filterHardConstraints(works, "all", "all").size)
        assertEquals(2, RecoGate.filterHardConstraints(works, "", "").size)
    }

    @Test
    fun otherBucketMatchesOnlyUnknownCountryCodes() {
        assertTrue(RecoGate.regionGroupMatch(listOf("other"), null, listOf("XX")))
        assertTrue(RecoGate.regionGroupMatch(listOf("other"), "other", null))
        assertFalse(RecoGate.regionGroupMatch(listOf("other"), null, listOf("US")))
        assertFalse(RecoGate.regionGroupMatch(listOf("other"), null, listOf("TH")))
    }

    @Test
    fun everyBackendRegionGroupMatchesItsCodes() {
        val samples = mapOf(
            "eu" to "GB", "us" to "CA", "cn" to "CN", "tw" to "TW", "hk" to "HK",
            "jp" to "JP", "kr" to "KR", "latam" to "MX", "sea" to "VN", "in" to "IN",
            "gb" to "GB", "es" to "ES", "th" to "TH", "it" to "IT",
        )
        samples.forEach { (bucket, code) ->
            assertTrue("$bucket 应命中 $code", RecoGate.regionGroupMatch(listOf(bucket), null, listOf(code)))
        }
        assertTrue("eu 桶仍含 GB/ES/IT（欧洲不拆英，规格锁定）",
            RecoGate.regionGroupMatch(listOf("eu"), null, listOf("ES")))
        assertTrue("sea 桶仍含 TH",
            RecoGate.regionGroupMatch(listOf("sea"), null, listOf("TH")))
    }

    @Test
    fun langGateIsOrMatchAndMissingTagsTrustBackend() {
        assertTrue(RecoGate.langMatch(listOf("en", "ja"), listOf("ja")))
        assertFalse(RecoGate.langMatch(listOf("en", "ja"), listOf("hans")))
        assertTrue(RecoGate.langMatch(emptyList(), listOf("hans")))
        // langTags 缺失时信任后端出口 reco_lang_match（会从原语言/产地派生），避免二次误剔
        assertEquals(1, RecoGate.filterHardConstraints(
            listOf(work(1, region = null, countries = listOf("US"), langTags = null)), "us,jp", "en,ja").size)
    }

    @Test
    fun regionGroupsStayInSyncWithBackendWorkerEntry() {
        val worker = File("../../../yingju-demo/cloud/src/worker_entry.py")
        if (!worker.exists()) return   // 仅在主仓目录结构下做同源静态校验
        val src = worker.readText()
        val start = src.indexOf("_REGION_GROUPS = {")
        val end = src.indexOf("_KNOWN_REGION_CODES", start)
        assertTrue("后端 _REGION_GROUPS 定义存在", start >= 0 && end > start)
        val block = src.substring(start, end)
        val blockRe = Regex("\"(\\w+)\"\\s*:\\s*\\{([^}]*)\\}")
        val backend = mutableMapOf<String, Set<String>>()
        blockRe.findAll(block).forEach { m ->
            val key = m.groupValues[1]
            val codes = Regex("\"([^\"]+)\"").findAll(m.groupValues[2])
                .map { it.groupValues[1].uppercase() }.toSet()
            backend[key] = codes
        }
        assertEquals("端上地区桶必须与后端 _REGION_GROUPS 完全一致", backend.toMap(), RecoGate.REGION_GROUPS)
    }
}
