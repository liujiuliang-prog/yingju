package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.FilterSpec
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

/**
 * liu #10 8301852512 + 8302141794 + 8302240809（2.62-26 ~ 2.62-41）确定性回归守护。
 * 2.62-37 推荐策略仅记账，本测试不触碰。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp")
class Two62_26To41RegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun src(rel: String): String =
        File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    private fun SemanticsNodeInteraction.ok() = performSemanticsAction(SemanticsActions.OnClick)

    // ---------- 2.62-26 / 2.62-32：L3 初焦落当前选中值，选中后不重拉焦点 ----------

    @Test
    fun l3InitialFocusLandsOnSelectedValueNotTriggerColumn() {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Column {
                    CompactFilterBar(
                        dimensions = listOf(
                            FilterDimension(
                                key = "region", label = "地区", summary = "美国",
                                options = listOf(
                                    FilterOption("全部", ""), FilterOption("美国", "us"), FilterOption("日本", "jp"),
                                ),
                                selectedValues = setOf("us"), singleSelect = true, onPick = {},
                            ),
                            FilterDimension(
                                key = "sort", label = "排序", summary = "热度",
                                options = listOf(FilterOption("热度", "hot"), FilterOption("评分", "rating")),
                                selectedValues = setOf("hot"), singleSelect = true, onPick = {},
                            ),
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_sort").ok()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_sort_opt_hot").assertIsFocused()
        rule.onNodeWithTag("filter_summary_sort").ok()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_region").ok()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_region_opt_us").assertIsFocused()
    }

    @Test
    fun yearDimensionKeepsFocusAfterFirstPickForTwoEndpoints() {
        var picked by mutableStateOf(listOf<Int>())
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Column {
                    CompactFilterBar(
                        dimensions = listOf(
                            FilterDimension(
                                key = "year", label = "年代", summary = "不限",
                                options = listOf(FilterOption("不限", "")) +
                                    (6..10).map { FilterOption("$it", it.toString()) },
                                selectedValues = picked.map { it.toString() }.toSet(),
                                singleSelect = false, keepDropdownAfterPick = true,
                                onPick = { v ->
                                    if (v.isBlank()) picked = emptyList()
                                    else v.toIntOrNull()?.let { picked = FilterSpec.pickRangeEndpoint(picked, it) }
                                },
                            ),
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_year").ok()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_year_opt_6").ok()
        rule.waitForIdle()
        // 2.62-32 根因：选中后不得强制重拉初焦，否则第二端点无法在同一展开态下连续选择
        rule.onNodeWithTag("filter_dropdown_year").assertExists()
        rule.onNodeWithTag("filter_year_opt_6").assertIsFocused()
        rule.onNodeWithTag("filter_year_opt_10").ok()
        rule.waitForIdle()
        assertEquals(listOf(6, 10), picked)
        assertEquals(listOf(FilterSpec.YEAR_STOPS[6].lo to FilterSpec.YEAR_STOPS[10].hi), FilterSpec.yearBandOfEndpoints(picked))
    }

    // ---------- 2.62-31 / 2.62-32：年代动态末档、按年份值区间与提示 ----------

    @Test
    fun yearStopsDynamicCurrentYearAndYearValueBands() {
        val thisYear = Calendar.getInstance().get(Calendar.YEAR)
        assertEquals(14, FilterSpec.YEAR_STOPS.size)
        assertEquals(thisYear, FilterSpec.YEAR_STOPS.last().lo)
        assertEquals("$thisYear", FilterSpec.YEAR_STOPS.last().label)
        assertEquals(thisYear, FilterSpec.YEAR_STOPS.last().hi)
        assertEquals(listOf(1990 to 2021), FilterSpec.yearBandOfYearValues(listOf(1990, 2021)))
        assertEquals(emptyList<Pair<Int, Int>>(), FilterSpec.yearBandOfYearValues(listOf(1999)))
        // 滚动替换最早端点 / 点已选取消
        assertEquals(listOf(8, 10), FilterSpec.pickRangeEndpoint(listOf(6, 8), 10))
        assertEquals(listOf(8), FilterSpec.pickRangeEndpoint(listOf(6, 8), 6))
    }

    @Test
    fun filterHintYearUsesEraWordingInFiveLanguages() {
        UiLang.entries.forEach { lang ->
            val hint = I18n.t(lang, "filter_hint_year")
            assertFalse("$lang 不得再说「每个年代包含 10 年」", hint.contains("10 年") || hint.contains("10 years") || hint.contains("10年"))
        }
        assertTrue(I18n.t(UiLang.ZH, "filter_hint_year").startsWith("按时代筛选"))
    }

    // ---------- 2.62-33 + 2.62-40：焦点迁移不带动外层页面滚动 ----------

    @Test
    fun outerFocusScrollGuardZeroesBringIntoViewDistance() {
        assertEquals(0f, NoScrollBringIntoViewSpec.calculateScrollDistance(0f, 100f, 1080f))
        val panel = src("ui/DpadFilterPanel.kt")
        assertTrue(panel.contains("WithOuterFocusScrollGuard"))
        assertTrue(panel.contains("fun silentResetDropdown()"))
        assertTrue(panel.contains("fun focusWithoutOuterScroll"))
        assertTrue(panel.contains("dropdownResetToken"))
        val browse = src("ui/BrowseScreens.kt")
        assertEquals("筛选页与趋势页均须包裹外层滚动守卫", 2,
            Regex("WithOuterFocusScrollGuard\\(suppressed = suppressOuterScroll\\)").findAll(browse).count())
    }

    // ---------- 2.62-27 / 28 / 29 / 30：两族候选、可滚动弹窗、分类命名、紧凑按钮 ----------

    @Test
    fun clipPickerRestrictedToYoutubeAndBilibiliWithScrollableDialog() {
        val detail = src("ui/DetailScreen.kt")
        val routing = src("platform/AppRouting.kt")
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(detail.contains("val isClipPicker = keywordAutoFill != null"))
        assertTrue(detail.contains("val visibleTargets = if (isClipPicker) youtubeTargets + bilibiliTargets else targets"))
        assertTrue(detail.contains("t(\"picker_youtube_clients\")") && detail.contains("t(\"picker_bilibili_clients\")"))
        assertTrue(detail.contains(".heightIn(max = dialogMaxHeight)") && detail.contains(".verticalScroll(scrollState)"))
        assertTrue(detail.contains("(screenHeightDp * 0.90f).dp"))
        assertFalse("片花/影评弹窗不得再显示自动填词注释", detail.contains("t(\"clip_auto_keyword_hint\")"))
        val clipBranch = detail.substringAfter("if (isClipPicker) {").substringBefore("} else {")
        assertFalse("片花/影评候选须移除 NAS / 本机应用分组",
            clipBranch.contains("localTargets") || clipBranch.contains("playerTargets"))
        assertTrue("YouTube / B站须从 LEGAL 语义拆出", routing.contains("TargetCategory.YOUTUBE") && routing.contains("TargetCategory.BILIBILI"))
        assertFalse("不得申请 QUERY_ALL_PACKAGES", manifest.contains("<uses-permission android:name=\"android.permission.QUERY_ALL_PACKAGES\""))
        assertTrue("须保留 scheme 动态发现能力", manifest.contains("android:scheme=\"bilibili\"") && manifest.contains("android:scheme=\"vnd.youtube\""))
    }

    @Test
    fun clipReviewEntriesAreCompactButtonsAndLegalCategoryHasNoBrandLabel() {
        val detail = src("ui/DetailScreen.kt")
        assertTrue(detail.contains("detail_clip_entry_clip") && detail.contains("detail_clip_entry_review"))
        assertFalse("不得保留满宽入口卡", detail.contains("ClipEntryCard") || detail.contains("t(\"clip_search_hint\")"))
        UiLang.entries.forEach { lang ->
            val legal = I18n.t(lang, "picker_legal")
            assertFalse("$lang 不得把在线平台标为正版平台",
                listOf("正版平台", "Legal platforms", "正規サービス", "정식 플랫폼").any { legal.contains(it) })
            assertTrue("$lang YouTube 分组须有文案", I18n.t(lang, "picker_youtube_clients").contains("YouTube"))
            assertTrue("$lang B站分组须有文案", I18n.t(lang, "picker_bilibili_clients").isNotBlank())
        }
    }

    // ---------- 2.62-41：日韩用词最终定稿（8302240809） ----------

    @Test
    fun meDonateMatchesFinalApprovalAndFiveLanguagesComplete() {
        assertEquals("打赏我们", I18n.t(UiLang.ZH, "me_donate"))
        assertEquals("抖內我們", I18n.t(UiLang.HANT, "me_donate"))
        assertEquals("Donate", I18n.t(UiLang.EN, "me_donate"))
        assertEquals("開発を支援", I18n.t(UiLang.JA, "me_donate"))
        assertEquals("후원하기", I18n.t(UiLang.KO, "me_donate"))
        assertEquals("開発を支援する機能は準備中です。決済手段とコンプライアンス確認後に開放します",
            I18n.t(UiLang.JA, "me_donate_placeholder"))
        assertEquals("후원 기능은 준비 중이며 결제 채널 및 규정 확인 후 개방됩니다",
            I18n.t(UiLang.KO, "me_donate_placeholder"))
        assertFalse(I18n.t(UiLang.EN, "me_donate_placeholder").contains("Support features"))
        assertFalse(I18n.t(UiLang.JA, "me_donate_placeholder").contains("投げ銭機能"))
        assertEquals("My Page", I18n.t(UiLang.EN, "tab_me"))
        assertEquals("My Page", I18n.t(UiLang.EN, "me_title"))
        assertEquals("마이페이지", I18n.t(UiLang.KO, "me_title"))
        UiLang.entries.forEach { lang ->
            assertFalse("$lang 不得外露内部 key", I18n.t(lang, "me_donate") == "me_donate")
            assertFalse("$lang 不得出现 Support Us", I18n.t(lang, "me_donate").contains("Support Us"))
            assertFalse("$lang 不得出现 応援する", I18n.t(lang, "me_donate").contains("応援する"))
        }
    }

    // ---------- 2.62-34 / 2.62-35 / 2.62-36 / 2.62-38 ----------

    @Test
    fun localizedTitlePrefersChineseTranslationForCnUi() {
        val parseOne = ApiClient::class.java.getDeclaredMethod(
            "parseOne", JSONObject::class.java, String::class.java,
        ).apply { isAccessible = true }
        val o = JSONObject().apply {
            put("id", 123)
            put("title", "Obsession")
            put("title_orig", "Obsession")
            put("title_cn", "痴迷")
        }
        val zh = parseOne.invoke(ApiClient, o, "zh")
        val en = parseOne.invoke(ApiClient, o, "en")
        assertEquals("痴迷", zh.javaClass.getMethod("getTitle").invoke(zh))
        assertEquals("Obsession", en.javaClass.getMethod("getTitle").invoke(en))
        // 无中文译名时中文界面回退原名，不伪造译名
        val noCn = JSONObject().apply { put("id", 124); put("title", "Obsession") }
        val zhFallback = parseOne.invoke(ApiClient, noCn, "zh")
        assertEquals("Obsession", zhFallback.javaClass.getMethod("getTitle").invoke(zhFallback))
    }

    @Test
    fun personSearchSupportsPersonsKeyAndStrictPersonCardParsing() {
        val api = src("data/ApiClient.kt")
        assertTrue(api.contains("d.optJSONArray(\"persons\")"))
        assertTrue(api.contains("strictPerson = true"))
        val workCard = JSONObject().apply { put("id", 123); put("title", "周星驰主演的电影") }
        val person = JSONObject().apply {
            put("tmdb_id", 57607); put("name", "周星驰"); put("known_for", "喜剧之王")
        }
        val arr = JSONArray().put(workCard).put(person)
        val strict = ApiClient.parsePersons(arr, strictPerson = true)
        assertEquals(1, strict.size)
        assertEquals("周星驰", strict.first().name)
        assertEquals("57607", strict.first().id)
    }

    @Test
    fun recoBatchPerKindAndNonPersonalHotChannelsContract() {
        val vm = src("data/MainViewModel.kt")
        assertTrue("2.62-35 批次须按类型保存且切换不重置",
            vm.contains("recoBatchByKind") && vm.contains("recoBatch = recoBatchByKind[kind] ?: 0"))
        assertTrue("2.62-36 综艺/动画热门榜不得被偏好门槛拦成空态",
            vm.contains("if (kind == \"variety\" || kind == \"anime\") return true"))
        assertTrue("2.62-37 推荐策略仅记账，严禁改动", vm.contains("RecoGate"))
    }
}
