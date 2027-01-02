package com.truegrid.pinwei.tvnative.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyPress
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.MainViewModel
import com.truegrid.pinwei.tvnative.data.PersonHit
import com.truegrid.pinwei.tvnative.data.SearchResult
import com.truegrid.pinwei.tvnative.data.WorkItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * liu #10 8299964064 → 2.62-19 搜索三项回归：
 * 1. doSearch 对 5xx / 超时自动重试 1~2 次（指数退避），错误文案统一 friendlyBrowseError，不露 URL/参数/英文堆栈；
 * 2. 默认结果只展示 exact + title（+ people），related 相似片独立「相关推荐」分组，绝不混入主海报墙；
 * 3. 失败态显式锚焦「重试」按钮并绑 firstContent，纯遥控器「503 → 重试 → 恢复搜索页」不切回趋势。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1920dp-h1080dp")
class Two6219SearchRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val vms = mutableListOf<MainViewModel>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        val clear = MainViewModel::class.java.getDeclaredMethod("onCleared")
        clear.isAccessible = true
        vms.forEach { clear.invoke(it) }
        vms.clear()
        scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    private fun vm(): MainViewModel = MainViewModel().also {
        it.skipNetworkForTest = true
        vms.add(it)
    }

    private fun work(id: Long, title: String): WorkItem = WorkItem(
        id = id, extId = "db$id", title = title, poster = null, workType = "movie",
        year = null, douban = null, voteAvg = null, scoreSrc = null, genres = null,
        reason = null, runtime = null, region = null, slot = null, slotKey = null,
    )

    private fun dpad(code: Int) {
        rule.onRoot().performKeyPress(
            androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)),
        )
        rule.onRoot().performKeyPress(
            androidx.compose.ui.input.key.KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code)),
        )
        settle()
    }

    private fun focusedTag(): String {
        val found = mutableListOf<String>()
        fun walk(node: androidx.compose.ui.semantics.SemanticsNode) {
            val cfg = node.config
            if (cfg.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Focused) { false }) {
                found.add(cfg.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { "<no-tag>" })
            }
            node.children.forEach { walk(it) }
        }
        walk(rule.onRoot().fetchSemanticsNode())
        return found.joinToString()
    }

    /** 推进虚拟时钟 + Compose 帧，覆盖 300ms→600ms 退避与锚焦重试 */
    private fun settle() {
        repeat(6) {
            scheduler.advanceTimeBy(200)
            scheduler.advanceUntilIdle()
            rule.waitForIdle()
        }
    }

    @Test
    fun friendlyBrowseErrorFor503NeverLeaksUrlParamsOrEnglishStack() {
        val e = ApiClient.RetryableServerException(
            503, "HTTP 503 for /v1/search?q=%E8%9E%BA%E6%97%8B&scope=all",
        )
        val msg = ApiClient.friendlyBrowseError(e)
        assertEquals("服务器忙，请按重试", msg)
        assertFalse(msg.contains("HTTP"))
        assertFalse(msg.contains("/v1/search"))
        assertFalse(msg.contains("503"))
        assertFalse(msg.contains("Exception"))
        assertEquals("服务器忙，请按重试", I18n.t(UiLang.ZH, "err_server_busy"))
        UiLang.entries.forEach { lang ->
            assertTrue("${lang} 缺相关推荐词条", I18n.t(lang, "related_recommendations").isNotBlank())
            assertTrue("${lang} 相关推荐词条外露 key", I18n.t(lang, "related_recommendations") != "related_recommendations")
        }
    }

    @Test
    fun doSearchRetries503TwiceWithBackoffAndSplitsRelated() {
        val v = vm()
        val calls = AtomicInteger(0)
        v.searchApiForTest = { _, _ ->
            val n = calls.incrementAndGet()
            if (n <= 2) throw ApiClient.RetryableServerException(503, "HTTP 503 for /v1/search?q=螺旋")
            SearchResult(
                query = "螺旋",
                exact = listOf(work(1, "螺旋")),
                title = listOf(work(2, "螺旋崛起")),
                related = listOf(work(3, "似曾相识"), work(1, "螺旋")),
                people = listOf(PersonHit("9", "张三")),
            )
        }
        v.doSearch("螺旋")
        settle()
        val st = v.browse.value
        assertEquals(3, calls.get()) // 首次 + 2 次退避重试
        assertEquals(listOf("螺旋", "螺旋崛起"), st.works.map { it.title })
        assertEquals(listOf("似曾相识"), st.relatedWorks.map { it.title })
        assertEquals(listOf("张三"), st.people.map { it.name })
        assertFalse(st.failed)
    }

    @Test
    fun doSearchFailsWithFriendlyMessageAfterTwoRetries() {
        val v = vm()
        val calls = AtomicInteger(0)
        v.searchApiForTest = { _, _ ->
            calls.incrementAndGet()
            throw ApiClient.RetryableServerException(503, "HTTP 503 for /v1/search?q=螺旋&scope=all")
        }
        v.doSearch("螺旋")
        settle()
        val st = v.browse.value
        assertEquals(3, calls.get())
        assertEquals("搜索失败：服务器忙，请按重试", st.message)
        assertFalse(st.message.orEmpty().contains("/v1/search"))
        assertFalse(st.message.orEmpty().contains("HTTP"))
    }

    @Test
    fun remote503ThenRetryRestoresSearchPageWithoutTrendSwitch() {
        val v = vm()
        val calls = AtomicInteger(0)
        v.seedRemoteQueryForTest("螺旋")
        v.searchApiForTest = { _, _ ->
            val n = calls.incrementAndGet()
            // 首轮搜索 3 次全 503（首次 + 2 次重试）；按遥控器 OK 重试后第 4 次成功
            if (n <= 3) throw ApiClient.RetryableServerException(503, "HTTP 503 for /v1/search?q=螺旋")
            SearchResult(
                query = "螺旋",
                exact = listOf(work(1, "螺旋")),
                related = listOf(work(3, "相似片不应进主墙")),
            )
        }
        var currentTab by mutableStateOf(RailTab.Search)
        val tabEvents = mutableListOf<RailTab>()

        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                MainScaffold(
                    vm = v,
                    currentTab = currentTab,
                    onTab = { tab -> tabEvents.add(tab); currentTab = tab },
                    onOpenDetail = {},
                    onOpenPerson = { _, _ -> },
                    onOpenInfo = {},
                    onOpenRemoteInput = {},
                )
            }
        }
        rule.waitForIdle()
        // 纯遥控器：左栏「搜索」→ → 搜索栏 → → 提交按钮 → OK 发起搜索
        rule.onNodeWithTag("rail_Search").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("DPAD_RIGHT#1 焦点在 ${focusedTag()}", focusedTag().contains("search_field"))
        rule.onNodeWithTag("search_field").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        rule.onNodeWithTag("search_submit").assertIsFocused()
        dpad(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        settle()
        assertTrue(v.browse.value.failed)
        assertEquals(3, calls.get())
        assertEquals(RailTab.Search, currentTab)
        assertFalse(tabEvents.contains(RailTab.Trend))
        // 失败态显式锚焦「重试」，中文友好文案且不卸载搜索栏与 query
        rule.onNodeWithTag("search_retry").assertIsFocused()
        rule.onNodeWithText("搜索失败：服务器忙，请按重试").assertExists()
        rule.onNodeWithTag("search_field").assertExists()
        assertTrue(
            "失败态保留 query",
            rule.onNodeWithTag("search_field").fetchSemanticsNode().config
                .getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }
                .joinToString { it.text } == "螺旋",
        )

        // 纯遥控器 OK 重试 → 恢复搜索页
        dpad(android.view.KeyEvent.KEYCODE_DPAD_CENTER)
        settle()
        assertTrue(v.browse.value.works.isNotEmpty())
        assertEquals(4, calls.get())
        assertEquals(RailTab.Search, currentTab)
        assertFalse(tabEvents.contains(RailTab.Trend))
        rule.onNodeWithTag("search_field").assertIsFocused()
        rule.onNodeWithText("搜索失败：服务器忙，请按重试").assertDoesNotExist()
        rule.onNodeWithText("相似片不应进主墙").assertExists()
        rule.onNodeWithText("相关推荐").assertExists()
        // 主结果海报墙不含 related
        assertFalse(v.browse.value.works.any { it.title == "相似片不应进主墙" })
        assertEquals(listOf("相似片不应进主墙"), v.browse.value.relatedWorks.map { it.title })
    }
}
