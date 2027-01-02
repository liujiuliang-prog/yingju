@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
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
 * 2.69.0 真机反馈修复回归：
 * ① 鼠标左键全端一次点击即执行（真实指针 press/release，不是语义点击）；
 * ② 海报卡不再显示被截断的简介行；
 * ③ 推荐错误态「重试」自动落焦且可从顶部类型胶囊按 ↓ 到达；
 * ④ 趋势页二级菜单按遥控器 OK 必进三级下拉并落焦选项；
 * ⑤ 关键源码契约：无卡面简介、无空 View 弹输入法、白名单含 TizenTube / BBLL fix。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class Two69PointerAndFocusRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun work(id: Long, overview: String? = null) = WorkItem(
        id = id, title = "片$id", poster = null, workType = "movie", year = 2024,
        douban = null, voteAvg = null, scoreSrc = null, genres = null, reason = null,
        runtime = null, region = null, slot = null, slotKey = null, voteCount = null,
        overview = overview,
    )

    @Test
    fun posterCardMouseSingleClickExecutesImmediately() {
        var clicks = 0
        rule.setContent {
            PinweiTvTheme(
                lang = UiLang.ZH, fontSize = FontSize.STANDARD,
                themeMode = ThemeMode.DARK, inputMode = TvInputMode.Pointer,
            ) {
                CompositionLocalProvider(LocalTvInputMode provides TvInputMode.Pointer) {
                    Box(Modifier.size(600.dp)) {
                        PosterCard(
                            item = work(1),
                            onClick = { clicks++ },
                            testTag = "card1",
                            inputMode = TvInputMode.Pointer,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        // 真实鼠标事件：左键按下一次即执行（旧实现首击只落焦，clicks 仍为 0）
        rule.onNodeWithTag("card1").performMouseInput {
            moveTo(center)
            press()
            release()
        }
        rule.waitForIdle()
        assertEquals("鼠标单击一次必须直接打开卡片", 1, clicks)
        rule.onNodeWithTag("card1").performMouseInput { press(); release() }
        rule.waitForIdle()
        assertEquals(2, clicks)
    }

    @Test
    fun posterCardNoTruncatedOverviewLine() {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(600.dp)) {
                    PosterCard(
                        item = work(2, overview = "两个敌对的伦敦黑帮为了争夺地盘展开了殊死搏斗"),
                        onClick = {},
                        testTag = "card2",
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("两个敌对的伦敦黑帮", substring = true).assertCountEquals(0)
    }

    @Test
    fun recommendErrorRetryIsFocusedAndReachableByDpadFromChips() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            seedLikedPeopleForTest(listOf("演员A"))
            seedHomeForTest(HomeState(loading = false, rows = emptyList(), error = "推荐加载失败：503"))
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    RecommendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        // 错误态出现即锚定「重试」，遥控器直接 OK 可触发
        rule.onNodeWithTag("reco_retry").assertExists()
        rule.waitForIdle()
        rule.onNodeWithTag("reco_retry").assertIsFocused()
        // 从顶部类型胶囊按 ↓ 也能到达「重试」
        rule.onNodeWithTag("reco_chip_movie").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("reco_chip_movie").assertIsFocused()
        rule.onNodeWithTag("reco_chip_movie").performKeyInput { pressKey(Key.DirectionDown) }
        rule.waitForIdle()
        rule.onNodeWithTag("reco_retry").assertIsFocused()
    }

    @Test
    fun trendSecondLevelMenuOkOpensThirdLevelWithRealKeyEvent() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1280.dp, 720.dp)) {
                    TrendScreen(vm = vm, onOpenDetail = {})
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_board_kind").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("filter_summary_board_kind").performKeyInput { pressKey(Key.DirectionCenter) }
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_board_kind").assertExists()
        rule.onNodeWithTag("filter_board_kind_opt_hot").assertIsFocused()
    }
}

/** 纯源码契约回归（不依赖 UI）：2.69.0 关键改动不得回退 */
class Two69SourceContractRegressionTest {
    private fun src(rel: String): String =
        java.io.File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    @Test
    fun cardOverviewLineIsRemovedAndOnlyDetailKeepsIt() {
        val card = src("ui/PosterCard.kt")
        assertFalse("海报卡不得再渲染简介行", card.contains("item.overview"))
    }

    @Test
    fun searchEditRequestsImeWithRealView() {
        val browse = src("ui/BrowseScreens.kt")
        assertFalse("禁止再传空 View 弹输入法", browse.contains("showSoftInput(null"))
        assertTrue("必须对真实 View restartInput + showSoftInput", browse.contains("restartInput(view)") &&
            browse.contains("showSoftInput(view"))
    }

    @Test
    fun highlightClientsAreWhitelistedInRulesAndManifest() {
        val routing = src("platform/AppRouting.kt")
        val manifest = java.io.File("src/main/AndroidManifest.xml").readText()
        assertTrue("YouTube 白名单须含 TizenTube", routing.contains("io.gh.reisxd.tizentube.cobalt"))
        assertTrue("B站白名单须含 BBLL fix", routing.contains("com.bbll.fix"))
        assertTrue("Manifest queries 须声明 TizenTube", manifest.contains("io.gh.reisxd.tizentube.cobalt"))
        assertTrue("Manifest queries 须声明 BBLL fix", manifest.contains("com.bbll.fix"))
    }

    @Test
    fun serverRoutingRulesParseYoutubeAndBilibiliCategories() {
        val api = src("data/ApiClient.kt")
        assertTrue(api.contains("\"youtube\" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.YOUTUBE"))
        assertTrue(api.contains("\"bilibili\" -> com.truegrid.pinwei.tvnative.platform.TargetCategory.BILIBILI"))
    }

    @Test
    fun menuOkIsHandledExplicitlyInFilterBar() {
        val panel = src("ui/DpadFilterPanel.kt")
        assertTrue("L2/L3 必须显式裁决 OK 键", panel.contains("private fun isConfirmKeyCode") &&
            panel.contains("if (ev.type == KeyEventType.KeyDown) onClick()"))
        assertTrue("L3 落焦须多帧重试", panel.contains("repeat(12)"))
    }

    @Test
    fun markEntryIsMergedToSingleCapsule() {
        val mark = src("ui/MarkSection.kt")
        assertFalse("不得再渲染第二个「看过吗」入口", mark.contains("testTag = \"mark_watched_q\""))
        assertFalse("猜片页不得再渲染第二个入口", mark.contains("testTag = \"guess_watched_q\""))
    }
}
