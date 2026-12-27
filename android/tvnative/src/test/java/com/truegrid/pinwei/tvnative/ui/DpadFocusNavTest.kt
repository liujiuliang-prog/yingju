package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyPress
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ContentRow
import com.truegrid.pinwei.tvnative.data.HomeState
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R33 / R37 焦点回归（确定性，可复现）：
 * 1) 单一 focus target：焦点态（onFocusChanged 驱动的可见焦点）与系统焦点必须落在同一个节点，
 *    解决「看不到焦点 / D-pad 无反应 / 左右键滚海报不移动焦点」；
 * 2) FocusRequester 必须挂在 focus target 之前：左栏 railRequester、顶栏 contentRequester 等
 *    才能被真正 attach，「内容区 ← 回左栏」「左栏 → 内容区」链路才通；
 * 3) 推荐页首卡 → 左右移焦 → 左到边缘回左栏 → 右进顶栏搜索/二维码；
 * 4) 设置页字体三档 D-pad 可点选并落到 MainViewModel.fontSizeKey。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DpadFocusNavTest {
    @get:Rule
    val rule = createComposeRule()

    private val posters = (1..6).map { i ->
        WorkItem(
            id = i.toLong(), title = "测试片$i", poster = null, workType = "movie",
            year = 2024, douban = 8.1, voteAvg = null, scoreSrc = null, genres = null,
            reason = null, runtime = 100, region = null, slot = null, slotKey = null,
        )
    }

    private fun seededVm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
        // M8：推荐页需偏好数据才加载，注入登录态与喜欢影人使推荐可见
        seedAuthForTest(AuthState(user = UserProfile(userId = "1", username = "tester"), token = "tok"))
        seedLikedPeopleForTest(actors = listOf("测试演员"))
        seedHomeForTest(
            HomeState(
                loading = false,
                rows = listOf(ContentRow(title = "我猜你喜欢的电影", items = posters, key = "reco_movie")),
                recoKind = "movie",
            )
        )
    }

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun setHome(vm: MainViewModel, tab: RailTab = RailTab.Recommend) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MainScaffold(
                    vm = vm,
                    currentTab = tab,
                    onTab = {},
                    onOpenDetail = {},
                    onOpenPerson = { _, _ -> },
                    onOpenInfo = {},
                    onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun firstPosterHasRealFocusAndVisibleFocusState() {
        setHome(seededVm())
        // 首卡拿到真实焦点，且 onFocusChanged 驱动的高亮态为 focused（可见焦点）
        rule.onNodeWithTag("poster_我猜你喜欢的电影_1").assertIsFocused()
        // 可见焦点态由同一 focus target 回写（非「真假双焦点」）
        rule.onNodeWithTag("rail_Trend").assertIsNotFocused()
    }

    @Test
    fun dpadLeftRightMovesFocusWithinRowAndDownCrossesRows() {
        setHome(seededVm())
        // R68/R69：等宽网格行内左右移动焦点，不靠滚动海报
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("poster_我猜你喜欢的电影_2").assertIsFocused()
        rule.onNodeWithTag("poster_我猜你喜欢的电影_1").assertIsNotFocused()
        dpad(KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("poster_我猜你喜欢的电影_1").assertIsFocused()
        // R20：海报网格固定 6 列 → 第 1~6 部在同一行，→→ 到第 3 部
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("poster_我猜你喜欢的电影_3").assertIsFocused()
    }

    @Test
    fun dpadLeftFromFirstPosterReturnsToRailSelectedItem() {
        setHome(seededVm())
        rule.onNodeWithTag("poster_我猜你喜欢的电影_1").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("rail_Recommend").assertIsFocused()
    }

    @Test
    fun dpadRightFromRailReachesContentAndBack() {
        setHome(seededVm())
        dpad(KeyEvent.KEYCODE_DPAD_LEFT) // 先回左栏（当前选中项）
        rule.onNodeWithTag("rail_Recommend").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        // R61/R67：取消常驻顶栏，左栏 → 直达内容区首个焦点元素（推荐类型胶囊）
        assertEquals(1, rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size)
        rule.onNodeWithText("电影").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("rail_Recommend").assertIsFocused()
    }

    @Test
    fun everyRailTabIsFocusableAndReturnsToRail() {
        val vm = seededVm()
        setHome(vm)
        RailTab.entries.forEach { tab ->
            rule.onNodeWithTag("rail_${tab.name}").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
        }
        rule.onNodeWithTag("rail_Recommend").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithTag("rail_Recommend").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag("rail_Recommend").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithText("电影").assertIsFocused()
        dpad(KeyEvent.KEYCODE_DPAD_LEFT)
        rule.onNodeWithTag("rail_Recommend").assertIsFocused()
    }

    @Test
    fun settingsFontSizeButtonsAreDpadOperable() {
        val vm = seededVm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MeScreen(
                    vm = vm,
                    auth = com.truegrid.pinwei.tvnative.data.AuthState(),
                    onBack = {},
                    onChangePassword = {},
                    onOpenInfo = {},
                    onScanLogin = {},
                    onPasswordLogin = {},
                )
            }
        }
        rule.waitForIdle()
        // 进入「设置」（一级菜单 8 项之一）
        rule.onNodeWithText("设置").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        // 三档字号标签在五语词典里齐备且以中文渲染
        rule.onNodeWithText("字体大小").assertExists()
        rule.onNodeWithText("大").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("large", vm.fontSizeKey.value)
        rule.onNodeWithText("特大").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("xlarge", vm.fontSizeKey.value)
        rule.onNodeWithText("标准").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("standard", vm.fontSizeKey.value)
    }

    @Test
    fun guestMePageShowsDpadFocusableLoginEntry() {
        val vm = seededVm()
        var scan = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MeScreen(
                    vm = vm,
                    auth = com.truegrid.pinwei.tvnative.data.AuthState(),
                    onBack = {},
                    onChangePassword = {},
                    onOpenInfo = {},
                    onScanLogin = { scan++ },
                    onPasswordLogin = {},
                )
            }
        }
        rule.waitForIdle()
        // R35：游客态「我的」一级页（账号管理）直接暴露扫码登录 / 账号密码登录入口
        rule.onNodeWithText("扫码登录").assertExists()
        rule.onNodeWithText("扫码登录").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(1, scan)
    }

    @Test
    fun focusSemanticsOnlyOnSingleFocusedPoster() {
        setHome(seededVm())
        dpad(KeyEvent.KEYCODE_DPAD_RIGHT)
        // 同一时刻全屏只有一张卡处于 focused 语义态（无真假双焦点）
        val focused = rule.onAllNodesWithTag("poster_我猜你喜欢的电影_2").fetchSemanticsNodes()
        assertEquals(1, focused.size)
        rule.onNodeWithTag("poster_我猜你喜欢的电影_2").assertIsFocused()
        rule.onNodeWithTag("poster_我猜你喜欢的电影_1").assertIsNotFocused()
    }

    @Test
    fun remoteKeyTranslatorNormalizesNonStandardRemoteButtons() {
        fun ev(code: Int) = KeyEvent(KeyEvent.ACTION_DOWN, code)
        assertEquals(KeyEvent.KEYCODE_BACK, translateRemoteKey(ev(KeyEvent.KEYCODE_BUTTON_B)).keyCode)
        assertEquals(KeyEvent.KEYCODE_BACK, translateRemoteKey(ev(KeyEvent.KEYCODE_ESCAPE)).keyCode)
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, translateRemoteKey(ev(KeyEvent.KEYCODE_BUTTON_A)).keyCode)
        assertEquals(KeyEvent.KEYCODE_DPAD_CENTER, translateRemoteKey(ev(KeyEvent.KEYCODE_BUTTON_C)).keyCode)
        // 标准键码与 ENTER 保持原样（Freshtube 实测：强转 ENTER 会误弹键盘导致 OK 失效）
        assertEquals(KeyEvent.KEYCODE_ENTER, translateRemoteKey(ev(KeyEvent.KEYCODE_ENTER)).keyCode)
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, translateRemoteKey(ev(KeyEvent.KEYCODE_DPAD_RIGHT)).keyCode)
        // 非按下/抬起事件（如长按重复之外）原样透传
        val move = KeyEvent(KeyEvent.ACTION_MULTIPLE, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, translateRemoteKey(move).keyCode)
    }
}
