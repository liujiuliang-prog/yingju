package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 2.58 回归：趋势 / 筛选 / 推荐里的剧集、综艺、动漫 id 为负数（TMDB TV 命名空间），
 * 详情页必须直接用负 id 请求 /v1/movies/{id} 与 /v1/videos/embed，
 * 不能把负 id 当成无效 id 去 /v1/search 反查（反查失败/错配会导致简介与演职员表缺失）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp")
class NegativeIdDetailTest {
    @get:Rule
    val rule = createComposeRule()

    private var oldBase = ""
    private var oldLang = "zh"

    @Before
    fun setUp() {
        oldBase = ApiClient.baseUrl
        oldLang = ApiClient.uiLang
        ApiClient.uiLang = "zh"
    }

    @After
    fun tearDown() {
        ApiClient.baseUrl = oldBase
        ApiClient.uiLang = oldLang
    }

    /** 极简本地 HTTP 桩：保留完整请求目标（含 query）以便断言负 id 路径 */
    private class MiniHttpServer(
        private val handler: (target: String) -> Pair<Int, String>,
    ) {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = server.localPort

        fun start() {
            pool.execute {
                while (running) {
                    val sock = try { server.accept() } catch (e: Exception) { break }
                    pool.execute { handle(sock) }
                }
            }
        }

        fun stop() {
            running = false
            runCatching { server.close() }
            pool.shutdownNow()
        }

        private fun readLine(input: BufferedInputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b == -1) return if (sb.isEmpty()) null else sb.toString()
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
            }
        }

        private fun handle(sock: Socket) {
            sock.use { s ->
                runCatching {
                    s.soTimeout = 5000
                    val input = BufferedInputStream(s.getInputStream())
                    val out = s.getOutputStream()
                    val reqLine = readLine(input) ?: return
                    val target = reqLine.split(" ").getOrElse(1) { "/" }
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                    }
                    val (code, body) = handler(target)
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 $code OK\r\n" +
                        "Content-Type: application/json; charset=utf-8\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                    out.write(head.toByteArray(Charsets.US_ASCII))
                    out.write(bytes)
                    out.flush()
                }
            }
        }
    }

    private val detailJson = """
        {"id":-1399,"title":"权力的游戏","title_orig":"Game of Thrones","year":2011,"work_type":"series",
         "overview":"维斯特洛大陆的权力斗争","directors":["大卫·贝尼奥夫"],"cast":["艾米莉亚·克拉克","基特·哈灵顿"],
         "tags":{},"content_model":{"work_id":-1399,"work_type":"series","seasons":[{"season":1,"episodes":[{"episode":1,"title":""}]}]}}
    """.trimIndent()

    private fun startStub(seen: CopyOnWriteArrayList<String>): MiniHttpServer {
        val srv = MiniHttpServer { target ->
            seen.add(target)
            when {
                target.startsWith("/v1/movies/-1399") -> 200 to detailJson
                target.startsWith("/v1/videos/embed") -> 200 to """{"id":1399,"videos":[],"trailers":[],"reviews":[]}"""
                target.startsWith("/v1/search") -> 200 to
                    """{"query":"权力的游戏","exact":[{"id":-1399,"title":"权力的游戏","title_orig":"Game of Thrones","work_type":"series"}],"title":[],"related":[],"people":[]}"""
                else -> 200 to "{}"
            }
        }
        srv.start()
        ApiClient.baseUrl = "http://127.0.0.1:${srv.port}"
        return srv
    }

    @Test
    fun detailAndEmbedUseNegativeIdDirectly() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val srv = startStub(seen)
        try {
            val d = ApiClient.detailParsed(-1399, "zh")
            assertNotNull("负 id（剧集）必须能取到详情", d)
            assertEquals("维斯特洛大陆的权力斗争", d!!.overview)
            assertEquals(listOf("大卫·贝尼奥夫"), d.directors.map { it.name })
            assertEquals(2, d.cast.size)
            ApiClient.embed(-1399)
            assertTrue("直接请求 /v1/movies/-1399，不得改走搜索反查", seen.any { it.startsWith("/v1/movies/-1399") })
            assertTrue("片花同样以负 id 请求", seen.any { it.startsWith("/v1/videos/embed?movie_id=-1399") })
            assertTrue("不得因负 id 触发 /v1/search 反查", seen.none { it.startsWith("/v1/search") })
        } finally {
            srv.stop()
        }
    }

    @Test
    fun reverseLookupAcceptsNegativeIdCandidate() = runBlocking {
        val seen = CopyOnWriteArrayList<String>()
        val srv = startStub(seen)
        try {
            val id = ApiClient.reverseLookupId("db123", "权力的游戏", "Game of Thrones", "zh")
            assertEquals("extId 反查命中剧集负 id 时也必须返回该 id", -1399L, id)
        } finally {
            srv.stop()
        }
    }

    @Test
    fun detailScreenShowsOverviewAndCastForSeriesNegativeId() {
        val seen = CopyOnWriteArrayList<String>()
        val srv = startStub(seen)
        try {
            val item = WorkItem(
                id = -1399,
                title = "权力的游戏",
                titleOrig = "Game of Thrones",
                poster = null,
                workType = "series",
                year = 2011,
                douban = null,
                voteAvg = 8.4,
                scoreSrc = null,
                genres = listOf("剧情"),
                reason = null,
                runtime = null,
                region = null,
                slot = null,
                slotKey = null,
            )
            rule.setContent {
                PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                    Box(Modifier.size(1280.dp, 720.dp)) {
                        DetailScreen(
                            item = item,
                            isMainland = true,
                            routingRules = DefaultAppRules.rules,
                            onBack = {},
                            onPlay = {},
                        )
                    }
                }
            }
            // 每类独立 JVM 冷启动时 Robolectric + Compose 首次组合较慢，给足 30s 避免环境抖动
            rule.waitUntil(30_000) {
                rule.onAllNodesWithText("维斯特洛大陆的权力斗争", substring = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("大卫·贝尼奥夫", substring = true).assertExists()
            rule.onNodeWithText("艾米莉亚·克拉克", substring = true).assertExists()
            rule.onNodeWithText("基特·哈灵顿", substring = true).assertExists()
        } finally {
            srv.stop()
        }
    }
}
