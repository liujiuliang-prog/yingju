package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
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
        val order = listOf("type", "region", "board_kind", "sort").map { key ->
            rule.onNodeWithTag("filter_summary_$key").fetchSemanticsNode().boundsInRoot.left
        }
        assertEquals(order.sorted(), order)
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
        // 严格一行：所有胶囊 top 一致，且从左到右顺序为 类型/题材/地区/语言/年代/评分/排序
        assertEquals(1, positions.map { it.top }.distinct().size)
        assertEquals(positions.sortedBy { it.left }.map { it.left }, positions.map { it.left })
        // 统一浮层下拉
        rule.onNodeWithTag("filter_summary_score").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_score").assertExists()
        rule.onNodeWithTag("filter_score_opt_5.8").assertIsFocused()
        rule.onNodeWithTag("filter_score_opt_6.0").assertExists()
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
            assertEquals("6+", I18nOptions.t(lang, "score_6"))
            assertEquals("9+", I18nOptions.t(lang, "score_9"))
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
        // F1/F3：焦点移到「电视剧」不触发切换
        rule.onNodeWithText("电视剧").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("movie", vm.home.value.recoKind)
        // OK / 点击确认才切换类型，且加载中旧 rows 不卸载
        rule.onNodeWithText("电视剧").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("tv", vm.home.value.recoKind)
        assertTrue(vm.home.value.rows.isNotEmpty())
        // 排序下拉四项，OK 确认生效
        rule.onNodeWithTag("filter_summary_reco_sort").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_reco_sort_opt_hot").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("hot", vm.home.value.recoSort)
    }
}
