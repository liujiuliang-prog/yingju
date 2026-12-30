package com.truegrid.pinwei.tvnative.ui

import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEditable
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.AuthState
import com.truegrid.pinwei.tvnative.data.FilterSpec
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket

/**
 * R59–R77 回归（大调整）：R70 左栏顺序、R67 紧凑筛选、R64 分层返回、R68 整数铺满、
 * R73 搜索按 OK 才弹输入法、R72 二维码仅搜索页下方、R66 明星头像与空 id 保护、
 * R59/R60 双端同源与后端归属、R77 503 自动重试一次。
 * 全部为本地确定性 JVM/Robolectric 断言，不依赖生产网络与真机。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R59ToR77RegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private fun vm(): MainViewModel = MainViewModel().apply {
        skipNetworkForTest = true
        setUiLang("zh")
    }

    private fun dpad(code: Int) {
        val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)
        val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)
        rule.onRoot().performKeyPress(ComposeKeyEvent(down))
        rule.onRoot().performKeyPress(ComposeKeyEvent(up))
        rule.waitForIdle()
    }

    @Test
    fun r70RailSearchIsFourthAndNoTopBarQr() {
        assertEquals(
            listOf("趋势", "筛选", "推荐", "搜索", "库", "我的"),
            RailTab.entries.map { I18n.t(UiLang.ZH, it.labelKey) },
        )
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MainScaffold(
                    vm = vm, currentTab = RailTab.Recommend, onTab = {},
                    onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onOpenInfo = {}, onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
        // R72：常驻顶栏二维码已取消（顶栏整体移除）
        rule.onAllNodesWithTag("topbar_qr").assertCountEquals(0)
        // R70：搜索为左栏第 4 项
        rule.onNodeWithTag("rail_Search").assertExists()
    }

    @Test
    fun r68PosterGridColumnsFillRowExactlyWithoutHalfCard() {
        listOf(320.dp, 480.dp, 640.dp, 800.dp, 1024.dp).forEach { usable ->
            val columns = posterGridColumns(usable)
            val spacing = 12.dp
            val cardWidth = (usable - spacing * (columns - 1)) / columns
            assertTrue("列数应为整数且 ≥ 2：columns=$columns", columns >= 2)
            assertEquals(
                "整数张铺满，不露半张/黑边：usable=$usable",
                usable.value,
                cardWidth.value * columns + spacing.value * (columns - 1),
                0.01f,
            )
        }
    }

    @Test
    fun r64BackCollapsesCompactFilterBeforeAppExit() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                DiscoverScreen(vm = vm, onOpenDetail = {})
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_region").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_region").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("filter_dropdown_region").assertExists()
        // 返回键先收起筛选下拉（分层返回：下拉→页面→退出应用）
        dpad(android.view.KeyEvent.KEYCODE_BACK)
        rule.waitForIdle()
        rule.onAllNodesWithTag("filter_dropdown_region").assertCountEquals(0)
        rule.onNodeWithTag("filter_summary_region").assertExists()
    }

    @Test
    fun r73SearchFieldRequiresOkToBecomeEditable() {
        val vm = vm()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                SearchScreen(vm = vm, onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onRemoteInput = {}, auth = AuthState())
            }
        }
        rule.waitForIdle()
        // 焦点在搜索框上时仅高亮，不是可编辑输入框（不弹系统输入法）
        assertFalse(
            "展示态不携带可编辑文本语义（不弹输入法）",
            SemanticsProperties.EditableText in rule.onNodeWithText("输入片名 / 演员 / 导演").fetchSemanticsNode().config,
        )
        // 按 OK（点击语义）才进入编辑态
        rule.onNodeWithText("输入片名 / 演员 / 导演").performClick()
        rule.waitForIdle()
        rule.onNode(hasText("输入片名 / 演员 / 导演") and isEditable()).assertExists()
    }

    @Test
    fun r72LoggedInQrOnlyInSearchPageAndNotOnTopBar() {
        val vm = vm()
        val loggedIn = AuthState(
            user = UserProfile(userId = "u1", username = "tester"),
            token = "token",
        )
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                SearchScreen(vm = vm, onOpenDetail = {}, onOpenPerson = { _, _ -> },
                    onRemoteInput = {}, auth = loggedIn)
            }
        }
        rule.waitForIdle()
        // 已登录态：二维码出现在搜索页搜索栏下方（扫码利用手机输入）
        rule.onNodeWithText(I18nOptions.t(UiLang.ZH, "qr_scan")).assertExists()
        // 且不出现在主框架顶栏
        rule.onAllNodesWithTag("topbar_qr").assertCountEquals(0)
    }

    @Test
    fun r66LikedPeopleChipShowsAvatarPlaceholderAndUnknownIdSafe() {
        val vm = vm().apply { seedLikedPeopleForTest(listOf("不存在测试演员XYZ", "张三")) }
        var opened = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                LibraryScreen(
                    vm = vm, auth = AuthState(user = UserProfile("u1", username = "tester"), token = "t"),
                    onOpenDetail = {}, onScanLogin = {}, onPasswordLogin = {},
                    onOpenPerson = { _, _ -> opened++ },
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("喜欢的明星").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        // 圆形首字头像占位 + 名字；点击未知 ID 不跳转、不闪退，给出提示
        rule.onNodeWithText("不").assertExists()
        rule.onNodeWithText("不存在测试演员XYZ").performClick()
        rule.waitForIdle()
        assertEquals("未知人物 ID 不应打开人物详情页", 0, opened)
        rule.onNodeWithText("暂时查不到", substring = true).assertExists()
    }

    @Test
    fun r59LanguageExpandMatchesWebSourceAndR60AlgorithmsAreBackendDriven() {
        val web = File("../app/src/main/assets/index.html").readText(Charsets.UTF_8)
        assertTrue("手机/Web 与 TV 同用 LANG_EXPAND 中文展开", web.contains("zh: ['hans', 'hant', 'yue']"))
        assertEquals(listOf("hans", "hant", "yue"), FilterSpec.expandLangKeys(listOf("zh")))
        assertEquals(listOf("ja"), FilterSpec.expandLangKeys(listOf("ja")))
        val clientSrc = File("../tvnative/src/main/java/com/truegrid/pinwei/tvnative/data/ApiClient.kt").readText(Charsets.UTF_8)
        assertTrue("筛选由后端 /v1/filter/query 生成", clientSrc.contains("/v1/filter/query"))
        assertTrue("推荐由后端 /v1/recommend/<kind>/curated 生成", clientSrc.contains("/v1/recommend/"))
        assertTrue("R77 已带网页同源 Origin/Referer", clientSrc.contains("WEB_ORIGIN"))
        assertTrue("R77/H9 5xx 与只读查询断连自动重试一次", clientSrc.contains("retryOnceOnTransient"))
    }

    /** 极简本地 HTTP 桩：按调用次序返回状态码，不依赖 com.sun.net.httpserver 模块 */
    private fun fakeServer(statuses: List<Int>): Pair<Int, () -> Int> {
        val socket = ServerSocket(0)
        var calls = 0
        val thread = Thread {
            repeat(statuses.size) { i ->
                runCatching {
                    socket.accept().use { conn ->
                        calls++
                        conn.getInputStream().bufferedReader().readLine()
                        val body = """{"query":"陈道明","exact":[],"title":[],"related":[],"people":[],"counts":{}}"""
                        val bytes = body.toByteArray()
                        val head = "HTTP/1.1 ${statuses[i]} ${if (statuses[i] == 200) "OK" else "Service Unavailable"}\r\n" +
                            "Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        conn.getOutputStream().use { out ->
                            out.write(head.toByteArray())
                            if (statuses[i] == 200) out.write(bytes)
                            out.flush()
                        }
                    }
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        return socket.localPort to { calls }
    }

    @Test
    fun r77RetriesOnceOn5xxAndStillFailsOnPersistent503() {
        val oldBase = ApiClient.baseUrl
        try {
            val (port1, calls1) = fakeServer(listOf(503, 200))
            ApiClient.baseUrl = "http://127.0.0.1:$port1"
            val r = kotlinx.coroutines.runBlocking { ApiClient.search("陈道明") }
            assertEquals("陈道明", r.query)
            assertEquals("首次 503 后自动重试一次成功", 2, calls1())

            val (port2, calls2) = fakeServer(listOf(503, 503))
            ApiClient.baseUrl = "http://127.0.0.1:$port2"
            val failed = runCatching { kotlinx.coroutines.runBlocking { ApiClient.search("陈道明") } }
            assertTrue("持续 503 如实报错，不伪装成空态", failed.isFailure)
            assertEquals("持续 503 只重试一次，不无限循环", 2, calls2())
        } finally {
            ApiClient.baseUrl = oldBase
        }
    }
}
