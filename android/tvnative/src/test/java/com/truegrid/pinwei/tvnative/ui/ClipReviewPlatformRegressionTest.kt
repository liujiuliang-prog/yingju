package com.truegrid.pinwei.tvnative.ui

import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 2.62-17 最终口径回归（8282852062 / 8282855432）：
 * - 有且仅有「片花」「影评」两张独立入口卡，禁止「长影评」；
 * - APP 只定关键词与语言（沿用现有 I18n 词条），不预设平台、不拆平台专用入口；
 * - 与「去哪看」同源弹出本机已装全部应用自选，不传过滤/排序参数、不拼平台 URL 兜底；
 * - 保留 B站 / YouTube 官方及第三方客户端（含 scheme 动态发现）的完整可探测性。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipReviewPlatformRegressionTest {

    private fun src(rel: String): String =
        java.io.File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    @Test
    fun detailHasExactlyTwoClipReviewEntriesAndReusesSharedPicker() {
        val detail = src("ui/DetailScreen.kt")
        assertTrue("片花与影评必须各有独立入口", detail.contains("openClipPicker(\"clip\")") && detail.contains("openClipPicker(\"review\")"))
        // 2.62-30 覆盖 2.62-17：改为两个紧凑 TvButton、横向并排、删除 clip_search_hint 副标
        assertTrue("片花与影评须为两个紧凑 TvButton", detail.contains("detail_clip_entry_clip") &&
            detail.contains("detail_clip_entry_review") && detail.contains("TvButton(") &&
            !detail.contains("ClipEntryCard") && !detail.contains("t(\"clip_search_hint\")"))
        assertFalse("不得出现「按片名搜索」单一入口卡", detail.contains("ReviewEntryCard") || detail.contains("t(\"search_by_title\")"))
        assertFalse("禁止出现「长影评」入口", detail.contains("long_review") || detail.contains("LongReview"))
        assertTrue("必须与「去哪看」同源复用 LaunchPickerDialog", detail.contains("LaunchPickerDialog(") &&
            detail.contains("keywordAutoFill = kw"))
        assertFalse("不得再出现平台二选一弹层", detail.contains("ClipPlatformDialog") || detail.contains("clipTargetsFor") ||
            detail.contains("defaultClipPlatform") || detail.contains("openClipBrowser"))
        // 弹层锁焦、默认落首项、关闭精准还焦由 LaunchPickerDialog + clipTriggerRequester 保证
        assertTrue("关闭后须按触发入口精准还焦", detail.contains("anchorFocus(trigger, attempts = 10, intervalMs = 40L)"))
        assertTrue("弹层须锁焦", detail.contains("anchorFocus(firstButtonRequester, attempts = 10, intervalMs = 40L)"))
        assertTrue("片花/影评弹层须默认落两族首个应用卡", detail.contains("val focusFirstCard = isClipPicker && visibleTargets.isNotEmpty()") &&
            detail.contains("firstRequester = firstButtonRequester.takeIf { focusFirstCard"))
    }

    @Test
    fun keywordOnlyUsesExistingI18nTermsAndUserUiLanguage() {
        val cnTitle = "痴迷"
        val origTitle = "Obsession"
        // 8282855432：以现有 I18n.kt 词条为准，不新造
        assertEquals("痴迷 ${I18n.t(UiLang.ZH, "clip")}", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.ZH))
        assertEquals("痴迷 ${I18n.t(UiLang.ZH, "review")}", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.ZH))
        assertEquals("痴迷 ${I18n.t(UiLang.HANT, "clip")}", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.HANT))
        assertEquals("痴迷 ${I18n.t(UiLang.HANT, "review")}", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.HANT))
        assertEquals("Obsession ${I18n.t(UiLang.EN, "clip")}", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.EN))
        assertEquals("Obsession ${I18n.t(UiLang.EN, "review")}", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.EN))
        assertEquals("Obsession ${I18n.t(UiLang.JA, "clip")}", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.JA))
        assertEquals("Obsession ${I18n.t(UiLang.JA, "review")}", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.JA))
        assertEquals("Obsession ${I18n.t(UiLang.KO, "clip")}", clipSearchKeyword(cnTitle, origTitle, "clip", UiLang.KO))
        assertEquals("Obsession ${I18n.t(UiLang.KO, "review")}", clipSearchKeyword(cnTitle, origTitle, "review", UiLang.KO))
        // 中文界面即使有英文原名，仍用中文片名；非中文界面缺原名时安全回退中文片名
        assertEquals("痴迷", clipDisplayTitle(cnTitle, origTitle, UiLang.ZH))
        assertEquals("痴迷 ${I18n.t(UiLang.EN, "clip")}", clipSearchKeyword(cnTitle, null, "clip", UiLang.EN))
    }

    @Test
    fun noPlatformUrlFilterParamsOrLongReviewResidueAnywhere() {
        val detail = src("ui/DetailScreen.kt")
        val i18n = src("ui/I18n.kt")
        assertFalse("禁止拼指定平台 URL", detail.contains("search.bilibili.com") || detail.contains("youtube.com/results"))
        assertFalse("禁止写死过滤/排序参数", listOf("duration=2", "order=totalrank", "-shorts", "&sp=")
            .any { detail.contains(it) || i18n.contains(it) })
        assertFalse("禁止长影评词条残留", i18n.contains("\"long_review\""))
        assertFalse("禁止平台预设文案残留", i18n.contains("clip_platform_") || i18n.contains("clips_bili") || i18n.contains("clips_yt"))
        assertTrue("无已装应用须给中性提示，不回落平台网页", detail.contains("clip_no_installed_app"))
    }

    @Test
    fun builtInRulesIncludeThirdPartyBiliAndYoutubeClientsWithKeywordDeeplink() {
        val byId = DefaultAppRules.rules.targets.associateBy { it.id }
        val bili = byId.getValue("bilibili")
        val yt = byId.getValue("youtube")
        assertTrue("B站规则须含第三方 TV 客户端", bili.packageCandidates.any { it == "com.xx.blbl" })
        assertTrue("B站规则须含官方 TV 客户端", bili.packageCandidates.any { it == "com.bilibili.tv" })
        assertTrue("YouTube 规则须含第三方 SmartTube", yt.packageCandidates.any { it == "com.teamsmart.videomanager.tv" })
        assertTrue(bili.uriTemplates.any { it.contains("{query}") })
        assertTrue(yt.uriTemplates.any { it.contains("{query}") })
    }

    @Test
    fun thirdPartyClientsAreStillDiscoverableViaPlatformSchemes() {
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue("须允许探测 B站第三方客户端的 bilibili:// 深链", manifest.contains("android:scheme=\"bilibili\""))
        assertTrue("须允许探测 YouTube 第三方客户端的 vnd.youtube:// 深链", manifest.contains("android:scheme=\"vnd.youtube\""))
        val router = src("platform/AppLaunchRouter.kt")
        assertTrue("须动态发现 B站第三方并复用带词深链", router.contains("bilibili://search?keyword={query}"))
        assertTrue("须动态发现 YouTube 第三方并复用带词深链", router.contains("vnd.youtube://results?search_query={query}"))
    }

    @Test
    fun fiveLanguageCopyHasNoInternalKeysAndStatesAutoFill() {
        val keys = listOf(
            "clip_review_section", "clip_search_hint", "clip_auto_keyword_hint",
            "clip_no_installed_app", "clip_toast_opened", "clip_toast_copied",
            "review_picker_title", "review_picker_sub",
        )
        UiLang.entries.forEach { lang ->
            keys.forEach { key ->
                val value = I18n.t(lang, key)
                assertFalse("$lang/$key 不得外露内部 key", value == key)
                assertTrue("$lang/$key 不得为空", value.isNotBlank())
            }
            assertTrue("${lang} 须说明关键词自动填好", I18n.t(lang, "clip_auto_keyword_hint").contains("%s"))
            assertFalse("${lang} 不得出现平台预设文案", listOf("B站", "YouTube", "哔哩哔哩")
                .any { I18n.t(lang, "clip_search_hint").contains(it) })
        }
    }
}
