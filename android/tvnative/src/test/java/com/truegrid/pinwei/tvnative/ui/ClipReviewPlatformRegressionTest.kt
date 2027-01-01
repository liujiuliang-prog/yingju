package com.truegrid.pinwei.tvnative.ui

import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import com.truegrid.pinwei.tvnative.platform.InstalledAppAction
import com.truegrid.pinwei.tvnative.platform.LaunchStrategy
import com.truegrid.pinwei.tvnative.platform.TargetCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 029-A 回归：片花 / 影评双入口 + 平台二选一（哔哩哔哩系 / YouTube 系，含第三方客户端）
 * + 关键词按用户所选界面语言自动预填（无需手填）。
 * 防止再次退化为「按片名搜索」单一入口 + 列出本机全部已装应用（含 Stremio/Kodi/ES文件浏览器）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipReviewPlatformRegressionTest {

    private fun src(rel: String): String =
        java.io.File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    private fun target(id: String, pkg: String, label: String = id) = InstalledAppAction(
        id = id,
        displayName = label,
        appLabel = label,
        resolvedPackage = pkg,
        strategy = LaunchStrategy.DEEP_LINK_URI,
        uriTemplates = listOf("https://example.com?q={query}"),
        category = TargetCategory.LEGAL,
        supportsImdb = false,
        hasKeywordDeeplink = true,
    )

    @Test
    fun detailHasTwoClipReviewEntriesAndNoAllAppsPicker() {
        val detail = src("ui/DetailScreen.kt")
        assertTrue("片花与影评必须各有独立入口", detail.contains("openClipPlatform(\"clip\")") && detail.contains("openClipPlatform(\"review\")"))
        assertTrue("入口卡必须带独立 testTag", detail.contains("detail_clip_entry_\$tag") &&
            detail.contains("tag = \"clip\"") && detail.contains("tag = \"review\""))
        assertFalse("不得再出现「按片名搜索」单一入口卡", detail.contains("ReviewEntryCard") || detail.contains("t(\"search_by_title\")"))
        assertFalse("不得再列出本机全部已装应用（含 Kodi/ES文件浏览器）", detail.contains("ReviewPickerDialog") || detail.contains("reviewClients = installedTargets"))
        assertTrue("弹层必须只展示双平台候选", detail.contains("ClipPlatformDialog") && detail.contains("clipTargetsFor"))
        assertTrue("弹层必须显示自动填好的关键词", detail.contains("clip_auto_keyword"))
    }

    @Test
    fun keywordFollowsUserUiLanguageNotPlatform() {
        val cnTitle = "痴迷"
        val origTitle = "Obsession"
        assertEquals("痴迷 片花", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.ZH))
        assertEquals("痴迷 影评", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.ZH))
        assertEquals("痴迷 片花", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.HANT))
        assertEquals("痴迷 影評", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.HANT))
        assertEquals("Obsession trailer", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.EN))
        assertEquals("Obsession review", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.EN))
        assertEquals("Obsession 予告編", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.JA))
        assertEquals("Obsession レビュー", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.JA))
        assertEquals("Obsession 예고편", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.KO))
        assertEquals("Obsession 리뷰", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.KO))
        // 中文界面即使有英文原名，仍用中文片名（用户看得懂）
        assertEquals("痴迷", clipDisplayTitle(cnTitle, origTitle, UiLang.ZH))
        // 非中文界面缺原名时安全回退中文片名，不出现空片名
        assertEquals("痴迷 trailer", clipSearchKeyword(cnTitle, null, "clip", UiLang.EN))
    }

    @Test
    fun defaultPlatformFollowsIpAndTargetsAreStrictlyPartitioned() {
        assertEquals(ClipPlatform.BILIBILI, defaultClipPlatform(true))
        assertEquals(ClipPlatform.YOUTUBE, defaultClipPlatform(false))
        val installed = listOf(
            target("bilibili", "tv.danmaku.bili", "哔哩哔哩"),
            target("youtube", "com.google.android.youtube.tv", "YouTube"),
            target("stremio", "com.stremio.one", "Stremio"),
            target("kodi", "org.xbmc.kodi", "Kodi"),
            target("tvbox", "com.github.tvbox.osc", "TVBox"),
        )
        assertEquals(listOf("哔哩哔哩"), clipTargetsFor(installed, ClipPlatform.BILIBILI).map { it.appLabel })
        assertEquals(listOf("YouTube"), clipTargetsFor(installed, ClipPlatform.YOUTUBE).map { it.appLabel })
        assertTrue(clipTargetsFor(installed, ClipPlatform.BILIBILI).none { it.id in setOf("stremio", "kodi", "tvbox") })
        assertTrue(clipTargetsFor(installed, ClipPlatform.YOUTUBE).none { it.id in setOf("stremio", "kodi", "tvbox") })
    }

    @Test
    fun builtInRulesIncludeThirdPartyBiliAndYoutubeClientsWithKeywordDeeplink() {
        val byId = DefaultAppRules.rules.targets.associateBy { it.id }
        val bili = byId.getValue("bilibili")
        val yt = byId.getValue("youtube")
        assertTrue("B站规则须含第三方 TV 客户端", bili.packageCandidates.any { it == "com.xx.blbl" })
        assertTrue("YouTube 规则须含第三方 SmartTube", yt.packageCandidates.any { it == "com.teamsmart.videomanager.tv" })
        assertTrue(bili.uriTemplates.any { it.contains("{query}") })
        assertTrue(yt.uriTemplates.any { it.contains("{query}") })
    }

    @Test
    fun thirdPartyClientsAreDiscoverableAndPartitionedByPlatformScheme() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue("须允许探测 B站第三方客户端的 bilibili:// 深链", manifest.contains("android:scheme=\"bilibili\""))
        assertTrue("须允许探测 YouTube 第三方客户端的 vnd.youtube:// 深链", manifest.contains("android:scheme=\"vnd.youtube\""))
        val router = java.io.File("src/main/java/com/truegrid/pinwei/tvnative/platform/AppLaunchRouter.kt").readText()
        assertTrue("须动态发现 B站第三方并复用带词深链", router.contains("bilibili://search?keyword={query}"))
        assertTrue("须动态发现 YouTube 第三方并复用带词深链", router.contains("vnd.youtube://results?search_query={query}"))
        val thirdParty = listOf(
            target("bilibili", "tv.thirdparty.bbll", "BBLL 第三方"),
            target("youtube", "com.thirdparty.smarttube", "SmartTube 第三方"),
            target("bilibili", "tv.danmaku.bili", "哔哩哔哩"),
            target("youtube", "com.google.android.youtube.tv", "YouTube"),
            target("stremio", "com.stremio.one", "Stremio"),
        )
        assertEquals(
            listOf("BBLL 第三方", "哔哩哔哩"),
            clipTargetsFor(thirdParty, ClipPlatform.BILIBILI).map { it.appLabel },
        )
        assertEquals(
            listOf("SmartTube 第三方", "YouTube"),
            clipTargetsFor(thirdParty, ClipPlatform.YOUTUBE).map { it.appLabel },
        )
    }

    @Test
    fun browserFallbackCarriesAutoFilledKeyword() {
        val bili = clipSearchUrl("痴迷 片花", ClipPlatform.BILIBILI)
        val yt = clipSearchUrl("Obsession trailer", ClipPlatform.YOUTUBE)
        assertTrue(bili.startsWith("https://search.bilibili.com/video?keyword="))
        assertTrue(bili.contains("order=totalrank"))
        assertTrue(yt.startsWith("https://www.youtube.com/results?search_query="))
        assertTrue(java.net.URLDecoder.decode(bili.substringAfter("keyword=").substringBefore("&"), "UTF-8") == "痴迷 片花")
        assertTrue(java.net.URLDecoder.decode(yt.substringAfter("search_query="), "UTF-8") == "Obsession trailer")
    }

    @Test
    fun fiveLanguageCopyHasNoInternalKeysAndStatesAutoFill() {
        val keys = listOf(
            "clip_review_section", "clip_search_hint", "clip_platform_title",
            "clip_platform_auto_keyword", "clip_platform_bilibili",
            "clip_platform_youtube", "clip_platform_browser",
            "clip_toast_opened", "clip_toast_copied",
        )
        UiLang.entries.forEach { lang ->
            keys.forEach { key ->
                val value = I18n.t(lang, key)
                assertFalse("$lang/$key 不得外露内部 key", value == key)
                assertTrue("$lang/$key 不得为空", value.isNotBlank())
            }
            assertTrue("${lang} 关键词提示须说明自动填好", I18n.t(lang, "clip_platform_auto_keyword").contains("%s"))
        }
    }
}
