package com.truegrid.pinwei.tvnative.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.BrowseState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * R48–R58 回归（遥控器双栏筛选、焦点移动+OK确认、搜索与写字板、我的 9 项、细白焦点框）：
 * 全部为本地确定性 Robolectric / 纯函数断言，不依赖网络与真机。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R48ToR58RegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun vm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
    }

    private fun work(id: Long, title: String, type: String) = WorkItem(
        id = id, title = title, poster = null, workType = type,
        year = 2024, douban = 8.0, voteAvg = null, scoreSrc = null, genres = null,
        reason = null, runtime = 100, region = null, slot = null, slotKey = null,
    )

    @Test
    fun searchEmptyStateShowsHistoryOnlyAndHidesHotAndQrBelowBar() {
        val vm = vm()
        vm.addSearchHistory("测试片A")
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                SearchScreen(vm = vm, onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onRemoteInput = {}, auth = AuthState())
            }
        }
        rule.waitForIdle()
        // R54：搜索栏右侧内嵌 🔎 提交按钮，删除下方独立「搜索 ▶」与整行 scope
        rule.onNodeWithTag("search_submit").assertExists()
        rule.onAllNodesWithText("搜索 ▶").assertCountEquals(0)
        rule.onAllNodesWithText("人名").assertCountEquals(0)
        // R76：热搜暂隐藏，等后端按「语言 × 区域」备好前十榜后再开放
        rule.onNodeWithText("搜索历史").assertExists()
        rule.onAllNodesWithText("热搜").assertCountEquals(0)
        rule.onAllNodesWithText("热搜10").assertCountEquals(0)
        rule.onNodeWithText("测试片A").assertExists()
        // R72：游客态不显示二维码；登录态二维码才出现在搜索栏下方（另测）
        rule.onAllNodesWithText("扫码利用手机输入").assertCountEquals(0)
    }

    @Test
    fun remoteNotepadTextOnlyFillsSearchBarAndDoesNotAutoSubmit() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                SearchScreen(vm = vm, onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onRemoteInput = {}, auth = AuthState())
            }
        }
        rule.waitForIdle()
        vm.seedRemoteQueryForTest("陈道明")
        rule.waitForIdle()
        // R48：手机写字板发来的文字回填搜索栏，按 🔎 才提交
        rule.onNodeWithText("陈道明").assertExists()
        assertFalse("远程回填不自动发检索请求", vm.browse.value.loading)
        assertFalse("远程回填不自动写入搜索历史", vm.searchHistory.value.contains("陈道明"))
    }

    @Test
    fun searchResultsAutoClassifyByTypeWithoutManualScope() {
        val vm = vm()
        vm.seedBrowseForTest(
            BrowseState(works = listOf(work(1, "电影A", "movie"), work(2, "剧集B", "series"), work(3, "综艺C", "variety")))
        )
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                SearchScreen(vm = vm, onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onRemoteInput = {}, auth = AuthState())
            }
        }
        rule.waitForIdle()
        // R73：焦点移入搜索框仅高亮，须按 OK（clickable）才进入编辑态
        rule.onNodeWithText("输入片名 / 演员 / 导演").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("输入片名 / 演员 / 导演").performTextInput("测试")
        rule.waitForIdle()
        // R51：自动按类型分类（纯函数逐类核对），UI 无 scope 行
        assertEquals(listOf("type_movie", "type_series", "type_variety"),
            classifySearchWorks(vm.browse.value.works).map { it.labelKey })
        rule.onNodeWithText("电影").assertExists()
        rule.onAllNodesWithText("搜索 ▶").assertCountEquals(0)
    }

    @Test
    fun meMenuHasAppIntroAboveHelpAndHelpHtmlRendersDirectly() {
        val vm = vm()
        assertEquals(
            listOf("账号管理", "切换账号", "设置", "更新与下载", "应用简介", "使用帮助", "反馈/投诉", "打赏我们", "登出"),
            MeSection.entries.map { I18n.t(UiLang.ZH, it.key) },
        )
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MeScreen(vm = vm, auth = AuthState(), onBack = {}, onChangePassword = {},
                    onOpenInfo = {}, onScanLogin = {}, onPasswordLogin = {})
            }
        }
        rule.waitForIdle()
        // R55：使用帮助右侧直接渲染正文，不重复三遍、不再多按确认
        rule.onNodeWithText("使用帮助").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onAllNodesWithText("使用帮助").assertCountEquals(1)
        rule.onNodeWithText("用遥控器方向键移动焦点，停在哪个栏目", substring = true).assertExists()
        // R56：应用简介即时展示正文
        rule.onNodeWithText("应用简介").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // 2.69.0：应用简介已换为五语定稿六段（首段标语），不再显示旧 TMDB 文案
        rule.onNodeWithText("不是别人说好，而是你会喜欢。", substring = true).assertExists()
    }

    @Test
    fun languageOptionAppliesOnlyOnConfirm() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MeScreen(vm = vm, auth = AuthState(), onBack = {}, onChangePassword = {},
                    onOpenInfo = {}, onScanLogin = {}, onPasswordLogin = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("设置").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // R79（v2.64）：语言统一为设置类可选项 —— 移焦只改焦点态，OK 才确认生效
        rule.onNodeWithText("English").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals("R79 移焦经过语言项绝不改值", "zh", vm.uiLangCode.value)
        rule.onNodeWithText("English").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals("R79 OK 确认后才切换语言", "en", vm.uiLangCode.value)
    }

    @Test
    fun focusPaletteUsesHighContrastThinOutlineInsteadOfThickYellow() {
        assertEquals(Color(0xFFF5F8FF), TvPalette.Dark.FocusOutline)
        assertEquals(Color(0xFF1B2430), TvPalette.Light.FocusOutline)
        assertTrue(TvPalette.Dark.FocusOutline != TvPalette.Dark.AccentLight)
        assertTrue(TvPalette.Light.FocusOutline != TvPalette.Light.AccentLight)
        assertEquals(Color.White, TvPalette.Dark.FocusText)
    }

    @Test
    fun phoneNotepadOmitsLiveSyncAndSendsExplicitSearchType() {
        val html = File("../app/src/main/assets/phone-input.html").readText(Charsets.UTF_8)
        assertTrue("手机写字板应显式发送 type=search", html.contains("push({type:'search'"))
        assertFalse("手机写字板不应有自动同步开关", html.contains("id=\"live\""))
        assertFalse("手机写字板不应有 0.6 秒自动发文案", html.contains("0.6 秒自动发"))
        assertTrue("静态站副本与 App 资产一致",
            html == File("../../yingju-demo/static/phone-input.html").readText(Charsets.UTF_8))
    }
}
