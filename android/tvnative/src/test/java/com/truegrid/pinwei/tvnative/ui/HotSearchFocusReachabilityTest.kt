package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.HotSearchItem
import com.truegrid.pinwei.tvnative.data.HotSearchSection
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 热搜区 TV 焦点与可达性专项（2026-12-25 · 开热搜开关的硬门槛 · R81）。
 *
 * 背景：热搜一旦打开，搜索页会多出 4 组 × 10 条 = 40 个 Chip。TV 是 10-foot 场景，
 * 必须实证：① 遥控器能从搜索栏一路走到热搜词条（不是卡在二维码按钮）；
 * ② 全程只有一个焦点（R57 铁律）；③ 内容区可滚动，否则后半部分被裁掉且焦点走不到；
 * ④ 服务端总闸关闭时整块不渲染。
 *
 * 本测试在修复前实测捕获两个真实缺陷（均已修）：
 *   - 二维码按钮声明 `down = FocusRequester.Cancel`，覆盖默认焦点搜索 → 下方内容全部走不到；
 *   - 内容区无 verticalScroll → 40 个 Chip 超出 1080p 视口后半段被裁。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HotSearchFocusReachabilityTest {

    @get:Rule
    val rule = createComposeRule()

    private fun item(group: Int, n: Int) = HotSearchItem(
        keyword = "组$group" + "词$n",
        title = "组$group" + "词$n",
        titleOrig = "组$group" + "词$n",
        workType = "movie",
        tmdbId = (group * 100 + n).toLong(),
        id = (group * 100 + n).toLong(),
        rank = n,
        score = 8.0,
        source = "region",
        poster = null,
    )

    private fun vmWithHotSearch(enabled: Boolean, groups: Int = 4, perGroup: Int = 10): MainViewModel =
        MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
            val keys = listOf("hot_search_movie", "hot_search_series", "hot_search_variety", "hot_search_anime")
            val secs = (1..groups).map { g ->
                HotSearchSection(keys[(g - 1).coerceAtMost(keys.size - 1)], (1..perGroup).map { item(g, it) })
            }
            seedHotSearchForTest(
                MainViewModel.HotSearchState(
                    ready = enabled && secs.isNotEmpty(),
                    enabled = enabled,
                    loading = false,
                    failed = false,
                    regionLabel = "中国内地",
                    sections = secs,
                )
            )
        }

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun setSearch(vm: MainViewModel) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                var tab by remember { mutableStateOf(RailTab.Search) }
                MainScaffold(
                    vm = vm,
                    currentTab = tab,
                    onTab = { tab = it },
                    onOpenDetail = {},
                    onOpenPerson = { _, _ -> },
                    onOpenInfo = {},
                    onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
    }

    private fun assertSingleFocus() {
        assertEquals(
            "全局必须始终只有一个焦点（R57 铁律）",
            1,
            rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes().size,
        )
    }

    /** 当前焦点是否落在「组g 词n」上 */
    private fun focusedHotWord(): String? {
        for (g in 1..4) for (n in 1..10) {
            val t = "组$g" + "词$n"
            if (rule.onAllNodes(androidx.compose.ui.test.hasText(t) and androidx.compose.ui.test.isFocused())
                    .fetchSemanticsNodes().isNotEmpty()) return t
        }
        return null
    }

    /**
     * 门槛 1（核心）：遥控器从左栏 → 搜索栏 → 二维码 → 能真正走到热搜词条。
     * 修复前：焦点恒停在二维码按钮（down = FocusRequester.Cancel 覆盖默认焦点搜索）。
     */
    @Test
    fun remoteCanReachHotSearchChipsFromSearchBar() {
        val vm = vmWithHotSearch(enabled = true)
        setSearch(vm)

        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)   // → 搜索栏
        assertSingleFocus()

        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)    // → 二维码按钮
        assertSingleFocus()

        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)    // → 内容区首个可聚焦项
        assertTrue(
            "遥控器按两次 ↓ 必须能进入热搜词条（修复前焦点恒停在二维码按钮）",
            focusedHotWord() != null,
        )
        assertSingleFocus()
    }

    /**
     * 门槛 2：连续向下导航可跨组推进，且全程焦点唯一。
     * 修复前：本用例在 down#2 就断言失败。
     */
    @Test
    fun downwardNavigationCrossesGroupsWithSingleFocus() {
        val vm = vmWithHotSearch(enabled = true)
        setSearch(vm)

        rule.onNodeWithTag("rail_Search").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)

        val first = focusedHotWord()
        assertTrue("首次向下必须落到热搜词条", first != null)

        var crossedGroup = false
        // M13：左右分栏后右栏宽度为半屏，每行 Chip 数减少，故需更多次 ↓ 才能跨组
        repeat(16) {
            dpad(android.view.KeyEvent.KEYCODE_DPAD_DOWN)
            assertSingleFocus()
            val now = focusedHotWord()
            if (now != null && first != null && now.substringBefore("词") != first.substringBefore("词")) {
                crossedGroup = true
            }
        }
        assertTrue("连续向下必须能跨到下一组热搜（组1 → 组2）", crossedGroup)
    }

    /**
     * 门槛 3：内容区必须可滚动 —— 40 个 Chip 在 1080p 下超出视口，
     * 无滚动容器则后半段被裁切（真机表现为「看得见但走不到」）。
     * 修复前：hasScrollAction 为空，本用例失败。
     */
    @Test
    fun searchContentAreaIsScrollable() {
        val vm = vmWithHotSearch(enabled = true)
        setSearch(vm)
        val scrollable = rule.onAllNodes(androidx.compose.ui.test.hasScrollAction()).fetchSemanticsNodes()
        assertTrue(
            "搜索页内容区必须可垂直滚动（热搜 40 个 Chip 会超出 1080p 视口）",
            scrollable.isNotEmpty(),
        )
    }

    /**
     * 门槛 4：服务端总闸关闭时热搜整块不渲染（且不显示错误红字）。
     */
    @Test
    fun serverSwitchOffRendersNothing() {
        val vm = vmWithHotSearch(enabled = false)
        setSearch(vm)
        assertTrue(
            "服务端关停时不应渲染热搜词条",
            rule.onAllNodes(androidx.compose.ui.test.hasText("组1词1")).fetchSemanticsNodes().isEmpty(),
        )
    }

    /**
     * 门槛 5：总闸打开时热搜词条确实渲染（避免上面几条成为假阴性）。
     */
    @Test
    fun serverSwitchOnRendersHotSearchChips() {
        val vm = vmWithHotSearch(enabled = true)
        setSearch(vm)
        assertTrue(
            "总闸打开时热搜词条应渲染",
            rule.onAllNodes(androidx.compose.ui.test.hasText("组1词1")).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
