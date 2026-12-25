package com.truegrid.pinwei.tvnative.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R40 字号三档固定预览 + R42 应用下载页可操作 + R43 信息页五语文案对齐 v3.0。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class InfoAndFontRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun fontSizeOptionPreviewUsesFixedPerTierScale() {
        assertEquals(20f, fontSizeOptionSp(FontSize.STANDARD), 0.001f)
        assertEquals(24.4f, fontSizeOptionSp(FontSize.LARGE), 0.001f)
        assertEquals(29f, fontSizeOptionSp(FontSize.XLARGE), 0.001f)
        // 标准 < 大 < 特大：选项自身尺寸不随全局字号漂移
        assertTrue(fontSizeOptionSp(FontSize.STANDARD) < fontSizeOptionSp(FontSize.LARGE))
        assertTrue(fontSizeOptionSp(FontSize.LARGE) < fontSizeOptionSp(FontSize.XLARGE))
        // 与 FontSize.scale 定义一致
        FontSize.entries.forEach { f ->
            assertEquals(20f * f.scale, fontSizeOptionSp(f), 0.001f)
        }
    }

    @Test
    fun helpCopyMatchesV3InAllFiveLanguages() {
        val outdated = listOf("五个栏目", "五個欄目", "左下角", "账户与帮助", "应用升级", "主页", "发现页", "顶栏", "頂欄", "top bar")
        UiLang.entries.forEach { lang ->
            val blocks = infoBlocks(lang, InfoKind.HelpFeedback, "2.37.0", 45)
            assertTrue("$lang help blocks too few", blocks.size >= 4)
            val all = blocks.joinToString("\n") { it.first + "：" + it.second }
            outdated.forEach { bad ->
                assertFalse("$lang help copy still contains outdated「$bad」: $all", all.contains(bad))
            }
            // 六个一级栏目（趋势 / 筛选 / 推荐 / 库 / 我的 / 搜索）按现行五语名与顺序出现在首块
            val first = blocks.first().second
            // R70：搜索第 4 项（推荐之后、库之前）
            val tabKeys = listOf("trend_title", "tab_discover", "tab_recommend", "tab_search", "tab_library", "me_title")
            var lastIdx = -1
            tabKeys.forEach { key ->
                val label = I18n.t(lang, key)
                val idx = first.indexOf(label, lastIdx + 1)
                assertTrue("$lang help first block missing column $key=$label: $first", idx > lastIdx)
                lastIdx = idx
            }
            // R41/R58：移动焦点即生效，无需按 OK 确认（正向断言，兼容「无需再按 OK 确认」表述）
            assertTrue("$lang help must state focus-move applies immediately: $first",
                first.contains("移动焦点即生效") || first.contains("移動焦點即生效") ||
                first.contains("moving focus is the confirmation") ||
                first.contains("フォーカスを動かすだけで") || first.contains("초점을 옮기면"))
        }
    }

    @Test
    fun allInfoKindsHaveFiveLanguageCopyWithoutOutdatedWording() {
        val outdated = listOf("五个栏目", "五個欄目", "左下角", "账户与帮助", "应用升级", "主页", "发现页")
        UiLang.entries.forEach { lang ->
            InfoKind.entries.forEach { kind ->
                val title = infoTitle(lang, kind)
                assertTrue("blank title $lang/$kind", title.isNotBlank())
                assertFalse("raw key $lang/$kind -> $title", title.startsWith("me_") || title.startsWith("info_"))
                if (kind == InfoKind.Feedback) return@forEach
                val blocks = infoBlocks(lang, kind, "2.36.0", 44)
                assertTrue("no blocks $lang/$kind", blocks.isNotEmpty())
                val all = blocks.joinToString("\n") { it.first + "：" + it.second }
                outdated.forEach { bad ->
                    assertFalse("$lang/$kind contains outdated「$bad」", all.contains(bad))
                }
            }
        }
    }

    @Test
    fun appDownloadPageOffersActionableButtons() {
        val vm = MainViewModel().apply {
            skipNetworkForTest = true
            setUiLang("zh")
        }
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                InfoScreen(kind = InfoKind.AppDownload, vm = vm, auth = AuthState(), onBack = {})
            }
        }
        rule.waitForIdle()
        // R42：下载动作位于页面信息块下方，先滚到该处（LazyColumn 按需组合）
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("复制下载地址"))
        rule.waitForIdle()
        rule.onNodeWithText("打开下载页").assertExists()
        rule.onNodeWithText("复制下载地址").assertExists()
        rule.onNodeWithText("复制下载地址").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("已复制下载地址").assertExists()
    }
}
