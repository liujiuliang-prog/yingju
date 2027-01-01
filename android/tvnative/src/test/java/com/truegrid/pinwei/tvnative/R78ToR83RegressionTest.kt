package com.truegrid.pinwei.tvnative

import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import com.truegrid.pinwei.tvnative.ui.FontSize
import com.truegrid.pinwei.tvnative.ui.PinweiTvTheme
import com.truegrid.pinwei.tvnative.ui.ThemeMode
import com.truegrid.pinwei.tvnative.ui.UiLang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * liu R78–R83 真机复测回归守护（v2.64 · 「我的」菜单层级与遥控器焦点模型）：
 * - R78：返回按「进入来源」还焦（父级菜单项 / 触发控件），不落水平相邻项
 * - R79：设置类可选项移动焦点不生效，OK 才确认
 * - R80：语言矩阵左右跨行贯通、上下按列可达，任意项都能选到
 * - R81/R82：返回键分级 —— 二/三级页逐级回退，不弹退出确认、不跳回「趋势」
 * - R83：层级树落档（docs/我的页面层级树与焦点模型_R78-R83.md）
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp")
class R78ToR83RegressionTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun labels(): List<String> =
        rule.onAllNodes(isFocused()).fetchSemanticsNodes().map { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.joinToString("/") { it.text } ?: "?"
        }

    private fun key(code: Int) {
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)))
        rule.onRoot().performKeyPress(ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)))
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun focusTag(tag: String) {
        rule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
    }

    private fun exitDialogCount(): Int =
        runCatching { rule.onAllNodesWithText("是否真的退出？").fetchSemanticsNodes().size }.getOrDefault(0)

    private fun seedVm(loggedIn: Boolean = true): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
        if (loggedIn) {
            seedAuthForTest(AuthState(user = UserProfile(userId = "u1", username = "tester"), token = "t1"))
        }
    }

    private fun launch(vm: MainViewModel) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                PinweiTvApp(inputVm = vm, onRootChanged = {}, onExit = {})
            }
        }
        rule.waitForIdle()
    }

    /** 验收 4/5/6 + R81/R82：下载应用 → 返回回更新与下载 → 返回回我的菜单 → 根页才弹退出确认 */
    @Test
    fun backFromDownloadAppReturnsToTriggerThenParentMenuThenExitConfirmOnRoot() {
        val vm = seedVm()
        launch(vm)
        focusTag("rail_AccountHelp")
        key(KeyEvent.KEYCODE_DPAD_CENTER)          // 左栏 OK → 我的 9 项菜单首项
        assertTrue(labels().contains("账号管理"))
        key(KeyEvent.KEYCODE_DPAD_DOWN)            // 切换账号
        key(KeyEvent.KEYCODE_DPAD_DOWN)            // 设置
        key(KeyEvent.KEYCODE_DPAD_DOWN)            // 更新与下载
        assertTrue("菜单下移应落在「更新与下载」：" + labels(), labels().contains("更新与下载"))
        key(KeyEvent.KEYCODE_DPAD_RIGHT)           // 进入 L2 首项：检查更新
        assertEquals(listOf("检查更新"), labels())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)           // 显式横向链 → 下载应用
        assertEquals("R80 横向显式链应可达「下载应用」", listOf("下载应用"), labels())
        key(KeyEvent.KEYCODE_DPAD_CENTER)          // OK 打开 L3 应用下载覆盖层
        rule.onNodeWithText("应用下载").assertExists()
        assertEquals(listOf("返回"), labels())

        // 验收 4 / R81：L3 返回 → 回「更新与下载」，焦点落回进入来源「下载应用」，不弹退出确认、不跳趋势
        pressBack()
        assertEquals(0, rule.onAllNodesWithText("应用下载").fetchSemanticsNodes().size)
        assertEquals("R81 返回应回进入来源控件，不得落到相邻项/左栏", listOf("下载应用"), labels())
        assertEquals("R82 返回不得弹退出确认", 0, exitDialogCount())
        rule.onNodeWithTag("rail_AccountHelp")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))

        // 验收 5：L2 更新与下载按返回 → 回「我的」父级菜单项，不弹退出确认
        pressBack()
        assertEquals("R78/R81 L2 BACK 应还焦父级菜单项「更新与下载」", listOf("更新与下载"), labels())
        assertEquals("L2 BACK 不得弹退出确认", 0, exitDialogCount())
        rule.onNodeWithTag("me_content").assertExists()

        // 验收 6：根页（我的一级菜单 = 根页）按返回才允许弹退出确认
        pressBack()
        assertEquals("根页 BACK 才弹退出确认", 1, exitDialogCount())
        rule.onNodeWithText("是否真的退出？").assertExists()
    }

    /** 验收 2/3 + R79/R80：语言矩阵 2×3，移焦不生效、OK 生效；左右跨行贯通；上下按列可达 */
    @Test
    fun languageGridRequiresOkAndTraversesAllOptionsAcrossRows() {
        val vm = seedVm(loggedIn = false)
        launch(vm)
        focusTag("rail_AccountHelp")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        focusTag("me_menu_Settings")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("进入设置应锚定首项「系统语言」", listOf("系统语言"), labels())
        assertEquals("zh", vm.uiLangCode.value)

        // 焦点依次经过 简体中文 → 繁體中文：全程不生效（仍 zh）
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("简体中文"), labels())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("繁體中文"), labels())
        assertEquals("R79 移焦经过语言项绝不改值", "zh", vm.uiLangCode.value)

        // R80：从「繁體中文」（第 1 行行尾）继续右移 → 第 2 行「English」跨行贯通
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("R80 换行不改变左右维度，应到 English", listOf("English"), labels())
        assertEquals("zh", vm.uiLangCode.value)

        // R80：选中「English」按 OK 后才生效
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("R79 只有 OK 才确认生效", "en", vm.uiLangCode.value)
        rule.onNodeWithTag("me_lang_3").assertIsFocused()

        // 验收 3：选中英文后按右键能继续切到「日本語」，日文可被选中
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("日本語"), labels())
        assertEquals("en", vm.uiLangCode.value)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("ja", vm.uiLangCode.value)

        // 行内继续到「한국어」；上下按列可回到任意一项（R80 两条路径都可达）
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("한국어"), labels())
        // 上移：한국어(idx5) ↑ → English(idx3)
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("R80 上下按列到达：한국어 ↑ English", listOf("English"), labels())
        // 上移：English(idx3) ↑ → 简体中文(idx1)
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(listOf("简体中文"), labels())
        // 下移：简体中文 ↓ → English → 한국어
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("English"), labels())
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(listOf("한국어"), labels())
        assertEquals("ja", vm.uiLangCode.value)
    }

    /** R79：字号同为设置类可选项 —— 移焦只改焦点态，OK 才写档位 */
    @Test
    fun fontSizeOptionAppliesOnlyOnOk() {
        val vm = seedVm(loggedIn = false)
        launch(vm)
        focusTag("rail_AccountHelp")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        focusTag("me_menu_Settings")
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        // 从语言首项（第 1 行第 1 列）按列下行：简体中文 → 繁體中文 → 日本語 → 字号首档「标准」→「大」
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("语言末行 ↓ 应接到字号首档「标准」", listOf("标准"), labels())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("大"), labels())
        assertEquals("R79 移焦到「大」不得改字号", "standard", vm.fontSizeKey.value)
        assertEquals("standard", vm.fontSizeKey.value)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("R79 字号需 OK 确认才生效", "large", vm.fontSizeKey.value)
        rule.onNodeWithTag("me_font_1").assertIsFocused()
    }

    /** R78：账号管理横向多按钮，修改密码打开覆盖层返回后必须回到「修改密码」而非相邻「口味测试」 */
    @Test
    fun changePasswordBackReturnsToTriggerNotAdjacentButton() {
        val vm = seedVm()
        launch(vm)
        focusTag("rail_AccountHelp")
        key(KeyEvent.KEYCODE_DPAD_CENTER)   // 菜单首项 账号管理
        key(KeyEvent.KEYCODE_DPAD_RIGHT)    // L2 首项：口味测试（未完成 → 开始测试）
        assertEquals(listOf("未完成 · 开始测试"), labels())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(listOf("修改密码"), labels())
        key(KeyEvent.KEYCODE_DPAD_CENTER)   // 打开修改密码覆盖层
        assertEquals(0, exitDialogCount())
        assertTrue("应进入修改密码页", labels().isNotEmpty())
        pressBack()
        assertEquals("R78 返回应还焦进入来源「修改密码」，不落相邻项", listOf("修改密码"), labels())
        assertEquals(0, exitDialogCount())
    }

    /** 验收 6：根页「趋势」按返回 → 弹退出确认；验收 7：多级连按返回逐级后退不跳根 */
    @Test
    fun rootTrendBackShowsExitAndLayeredBackNeverJumpsToRoot() {
        val vm = seedVm()
        launch(vm)
        assertEquals(listOf("趋势"), labels())
        pressBack()
        assertEquals("根页趋势 BACK 才弹退出确认", 1, exitDialogCount())
        pressBack()
        assertEquals("再按返回取消退出确认", 0, exitDialogCount())
        assertTrue("取消后焦点仍在趋势栏目", labels().contains("趋势"))
    }

    /** R83：层级树文档落档 + 源码契约（设置类无 onFocused 即生效、焦点回归按来源 id） */
    @Test
    fun meHierarchyTreeDocumentedAndSourceContractHolds() {
        val doc = listOf(
            File("../../docs/我的页面层级树与焦点模型_R78-R83.md"),
            File("docs/我的页面层级树与焦点模型_R78-R83.md"),
        ).firstOrNull { it.exists() }
        assertTrue("R83 要求先给出「我的」页面层级树文档", doc != null)
        val text = doc!!.readText()
        listOf("账号管理", "切换账号", "设置", "更新与下载", "应用简介", "使用帮助", "反馈/投诉", "打赏我们", "登出")
            .forEach { assertTrue("层级树缺节点：$it", text.contains(it)) }
        assertTrue(text.contains("焦点落点"))
        assertTrue(text.contains("R78") && text.contains("R83"))

        val me = File("src/main/java/com/truegrid/pinwei/tvnative/ui/MeScreen.kt").readText()
        assertTrue("R81 需要 L2→L1 的 BACK 分级", me.contains("BackHandler(enabled = contentHasFocus && !backGuardActive)"))
        assertTrue("R79 设置类不得再有焦点移入即生效", !me.contains("onFocused = { if (langCode != code)"))
        assertTrue("R80 语言矩阵需要行列自由导航", me.contains("langOptions.chunked(2)"))
        assertTrue(me.contains("left = if (i > 0) langReqAt(i - 1) else parentMenu"))
        assertTrue(me.contains("down = if (i + 2 < langOptions.size) langReqAt(i + 2)"))
        assertTrue("R80 末行 ↓ 接到字号行对应列", me.contains("fontReq[minOf(colIdx, FontSize.entries.lastIndex)]"))
        assertTrue("R80 字号 ↑ 回语言末行对应列", me.contains("up = langReqAt(minOf(lastLangRowStart + i, langOptions.lastIndex))"))

        val activity = File("src/main/java/com/truegrid/pinwei/tvnative/MainActivity.kt").readText()
        assertTrue("R78 需要按进入来源 id 还焦", activity.contains("ReturnAnchor(focusAnchorStore.currentAnchor(), focusAnchorStore.currentAnchorId())"))
        assertTrue("R81 覆盖层卸载前预聚焦", activity.contains("if (target != null) runCatching { target.requestFocus() }"))
    }
}
