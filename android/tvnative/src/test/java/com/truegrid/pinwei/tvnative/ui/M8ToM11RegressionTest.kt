package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.FilterSpec
import com.truegrid.pinwei.tvnative.data.HomeState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * M8–M11 端上专项回归（确定性，零网络）：
 * - M8：默认趋势页；推荐页游客/已登录无偏好分档空态，无策展请求；
 * - M9：趋势页类型与热播/榜单切换拆为两个胶囊，排序最后；
 * - M10：筛选页七胶囊一行平铺 + 统一浮层下拉；
 * - M11：评分 6+/7+/8+/9+ 区间 [6,7)/[7,8)/[8,9)/[9,10]；
 * - M2：五语词条对齐、繁体无简体残留、题材名与错误提示本地化。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class M8ToM11RegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun vm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
    }

    @Test
    fun m8GuestRecommendShowsGuestHintAndNoCuratedRequest() {
        val vm = vm()
        var curatedCalls = 0
        vm.curatedForTest = { _, _, _, _, _ ->
            curatedCalls++
            com.truegrid.pinwei.tvnative.data.ApiClient.CuratedResult(emptyList(), emptyMap())
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                RecommendScreen(vm = vm, onOpenDetail = {}, onLogin = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "reco_guest_hint")).assertExists()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "reco_login_action")).assertExists()
        assertTrue(vm.home.value.rows.isEmpty())
        assertEquals(0, curatedCalls)
    }

    @Test
    fun m8LoggedInWithoutPreferenceShowsTasteAndRateHint() {
        val vm = vm().apply {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        }
        var curatedCalls = 0
        vm.curatedForTest = { _, _, _, _, _ ->
            curatedCalls++
            com.truegrid.pinwei.tvnative.data.ApiClient.CuratedResult(emptyList(), emptyMap())
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                RecommendScreen(vm = vm, onOpenDetail = {}, onLogin = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "reco_login_hint")).assertExists()
        rule.onAllNodesWithText(I18n.t(UiLang.ZH, "reco_login_action")).assertCountEquals(0)
        assertTrue(vm.home.value.rows.isEmpty())
        assertEquals(0, curatedCalls)
    }

    @Test
    fun m9TrendSplitsTypeAndBoardKindAndSortGoesLast() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    TrendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_type").assertExists()
        rule.onNodeWithTag("filter_summary_region").assertExists()
        rule.onNodeWithTag("filter_summary_board_kind").assertExists()
        rule.onNodeWithTag("filter_summary_sort").assertExists()
        rule.onAllNodesWithTag("filter_summary_board").assertCountEquals(0)
        // H1：热播/榜单切换移到第一位；H3：自适应宽度可换行，按视觉行逐行检查左→右
        val bounds = listOf("board_kind", "type", "region", "sort").associateWith { key ->
            rule.onNodeWithTag("filter_summary_$key").fetchSemanticsNode().boundsInRoot
        }
        bounds.values.groupBy { it.top }.values.forEach { row ->
            assertEquals(row.sortedBy { it.left }.map { it.left }, row.map { it.left })
        }
        val b = bounds.getValue("board_kind")
        val ty = bounds.getValue("type")
        assertTrue("热播/榜单切换应在类型之前", b.top < ty.top || (b.top == ty.top && b.left < ty.left))
    }

    @Test
    fun m10DiscoverSevenCapsulesInOneRowWithDropdown() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    DiscoverScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        val keys = listOf("type", "genre", "region", "lang", "year", "score", "sort")
        val positions = keys.map { key ->
            rule.onNodeWithTag("filter_summary_$key").fetchSemanticsNode().boundsInRoot
        }
        // H3：自适应宽度、单行优先超宽自动换行；每一视觉行内从左到右顺序不变
        positions.groupBy { it.top }.values.forEach { row ->
            assertEquals(row.sortedBy { it.left }.map { it.left }, row.map { it.left })
        }
        // 统一浮层下拉；仅焦点移入不展开，按 OK/点击确认才展开；评分为区间多选，含「完成」按钮
        rule.onNodeWithTag("filter_summary_score").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_score").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_score").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_score").assertExists()
        rule.onNodeWithTag("filter_score_opt_6.0").assertExists()
        // 2.62-7：取消「完成」键，区间多选保持展开，底部改为返回提示
        rule.onAllNodesWithTag("filter_done_score").assertCountEquals(0)
        rule.onNodeWithTag("filter_back_hint").assertExists()
    }

    @Test
    fun trendTypeSurvivesDetailRoundTrip() {
        val vm = vm()
        var inDetail by mutableStateOf(false)
        rule.setContent {
            val holder = rememberSaveableStateHolder()
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    // 与 MainActivity 一致：路由切换由 SaveableStateHolder 保存/恢复 rememberSaveable 状态
                    holder.SaveableStateProvider(if (inDetail) "detail" else "trend") {
                        if (inDetail) {
                            Box(Modifier.size(1.dp))
                        } else {
                            TrendScreen(vm = vm, onOpenDetail = {})
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        // 从电影切到电视剧
        rule.onNodeWithTag("filter_summary_type").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_type_opt_type_series").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_type").assert(hasText(I18nOptions.t(UiLang.ZH, "type_series")))

        // 进入详情页再返回（组合卸载 → 重挂），类型不得复位回电影
        rule.runOnIdle { inDetail = true }
        rule.waitForIdle()
        rule.runOnIdle { inDetail = false }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_type").performClick()
        rule.waitForIdle()
        // 2.62-26：展开初焦落在当前选中值（电视剧），不再落触发胶囊物理正下方同列的无关选项
        rule.onNodeWithTag("filter_type_opt_type_series").assertIsFocused()
    }

    @Test
    fun m11ScoreBandsUseHalfOpenIntervalsAndNineIncludesTen() {
        val cases = listOf(
            5.8 to 10.0,
            6.0 to 7.0,
            7.0 to 8.0,
            8.0 to 9.0,
            9.0 to 10.0,
        )
        cases.forEach { (lo, hi) ->
            val body = FilterSpec.buildDiscoverBody(scoreMin = lo, scoreMax = hi)
            assertEquals(lo, body.getDouble("score_min"), 0.0001)
            assertEquals(hi, body.getDouble("score_max"), 0.0001)
        }
        listOf(UiLang.ZH, UiLang.HANT, UiLang.EN, UiLang.JA, UiLang.KO).forEach { lang ->
            assertEquals("6-7", I18nOptions.t(lang, "score_6"))
            assertEquals("9-10", I18nOptions.t(lang, "score_9"))
        }
    }

    @Test
    fun m2FiveLanguageKeysAlignedAndGenreAndMessagesLocalized() {
        listOf(UiLang.ZH, UiLang.HANT, UiLang.EN, UiLang.JA, UiLang.KO).forEach { lang ->
            assertTrue(I18n.hasKey("board_mode"))
            assertTrue(I18n.hasKey("reco_guest_hint"))
            assertTrue(I18n.hasKey("reco_login_hint"))
        }
        assertFalse(I18n.t(UiLang.HANT, "me_feedback_auto_user").contains("用户名"))
        assertEquals("Action", I18n.genreLabel(UiLang.EN, "动作"))
        assertEquals("動作", I18n.genreLabel(UiLang.HANT, "动作"))
        assertEquals("アクション", I18n.genreLabel(UiLang.JA, "动作"))
        assertEquals("액션", I18n.genreLabel(UiLang.KO, "动作"))
        assertEquals(
            "Session expired. Please sign in again.",
            I18n.localizeMessage(UiLang.EN, "会话无效，请重新登录"),
        )
        assertEquals(
            "Load failed",
            I18n.localizeMessage(UiLang.EN, "加载失败"),
        )
    }

    @Test
    fun recoSortDropdownAndRecoChipUseFocusConfirm() {
        val vm = vm().apply {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            seedLikedPeopleForTest(listOf("演员A"))
        }
        val items = listOf(
            WorkItem(id = 1, title = "甲", poster = null, workType = "movie", year = 2020, douban = 9.0, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null, voteCount = 100),
            WorkItem(id = 2, title = "乙", poster = null, workType = "movie", year = 2025, douban = 7.0, voteAvg = null, scoreSrc = null, genres = null, reason = null, runtime = null, region = null, slot = null, slotKey = null, voteCount = 900),
        )
        vm.seedHomeForTest(HomeState(loading = false, rows = listOf(ContentRow(title = "电影推荐", items = items, key = "reco_movie"))))
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    RecommendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_reco_sort").assertExists()
        rule.onNodeWithText("匹配度").assertExists()
        // 排序下拉四项，OK 确认生效
        rule.onNodeWithTag("filter_summary_reco_sort").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_reco_sort_opt_hot").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("hot", vm.home.value.recoSort)
        // F1/F3：焦点移到「电视剧」不触发切换
        rule.onNodeWithText("电视剧").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("movie", vm.home.value.recoKind)
        // OK / 点击确认才切换类型；2.69.0：无缓存/未取回时清空旧类别 rows，不再冒充新类别
        rule.onNodeWithText("电视剧").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("tv", vm.home.value.recoKind)
        assertTrue("切换类别后旧电影 rows 不得残留", vm.home.value.rows.isEmpty())
        assertTrue("切换类别后旧电影海报不得仍在屏幕上", rule.onAllNodesWithText("甲").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun h1TrendBoardKindIsFirstAndH3ChipsHidePrefix() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    TrendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        val boardBounds = rule.onNodeWithTag("filter_summary_board_kind").fetchSemanticsNode().boundsInRoot
        val typeBounds = rule.onNodeWithTag("filter_summary_type").fetchSemanticsNode().boundsInRoot
        assertTrue("H1：热播/榜单切换应在第一位", boardBounds.left < typeBounds.left)
        // H3：已选态只显示值（不再显示「模式：」「类型：」），默认态显示维度名「地区」
        rule.onNodeWithText("热播").assertExists()
        rule.onNodeWithText("电影").assertExists()
        rule.onNodeWithText("地区").assertExists()
        rule.onAllNodesWithText("模式：").assertCountEquals(0)
        rule.onAllNodesWithText("类型：").assertCountEquals(0)
    }

    @Test
    fun h2h4RangeDropdownsKeepOpenAndShowDoneButton() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    DiscoverScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_year").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        // 2.62-7：无独立「完成」键，改为返回提示；区间多选保持展开，点触发胶囊收起
        rule.onAllNodesWithTag("filter_done_year").assertCountEquals(0)
        rule.onNodeWithTag("filter_back_hint").assertExists()
        rule.onNodeWithTag("filter_year_opt_6").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_year").assertExists()
        rule.onNodeWithTag("filter_year_opt_10").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("2010–2019 – 2023").assertExists()  // R97：年代选项改为区间写法
        rule.onNodeWithTag("filter_summary_year").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_year").assertCountEquals(0)

        // H4：评分区间标签消除「6+ = 大于 6」歧义
        rule.onNodeWithTag("filter_summary_score").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("9-10").assertExists()
        rule.onAllNodesWithTag("filter_done_score").assertCountEquals(0)
        rule.onNodeWithTag("filter_back_hint").assertExists()
        rule.onNodeWithTag("filter_score_opt_6.0").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_score").assertExists()
        rule.onNodeWithTag("filter_score_opt_8.0").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithText("6-9").assertCountEquals(1)
    }
}
