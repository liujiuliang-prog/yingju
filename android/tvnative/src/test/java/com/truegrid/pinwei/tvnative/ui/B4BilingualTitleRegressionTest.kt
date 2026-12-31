package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.WorkItem
import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * B4 翻译口径端上对应（liu #10 / 8067667735、8067774468）：
 * 详情页双语显示（title 主标题 + titleOrig 副标题，仅非空且不等时显示）、
 * 长片名换行保护、字号走现有 fs() 体系。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class B4BilingualTitleRegressionTest {
    @get:Rule
    val rule = createComposeRule()

    private var oldBase = ""

    @Before
    fun setUp() {
        // 2.58：负 id 改为一律直连详情接口；测试里把基址指到本机拒绝端口，保证不触达生产网络且立即失败
        oldBase = ApiClient.baseUrl
        ApiClient.baseUrl = "http://127.0.0.1:1"
    }

    @After
    fun tearDown() {
        ApiClient.baseUrl = oldBase
    }

    private fun work(title: String, titleOrig: String?): WorkItem = WorkItem(
        id = -1, // 详情/embed 请求被本机拒绝端口即时失败，纯本地确定性回归
        title = title,
        titleOrig = titleOrig,
        poster = null,
        workType = "movie",
        year = 2024,
        douban = 8.1,
        voteAvg = null,
        scoreSrc = null,
        genres = listOf("剧情"),
        reason = null,
        runtime = 100,
        region = null,
        slot = null,
        slotKey = null,
    )

    private fun render(item: WorkItem, fontSize: FontSize = FontSize.STANDARD) {
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = fontSize, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(960.dp, 540.dp)) {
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
        rule.waitForIdle()
    }

    @Test
    fun identicalTitleAndOrigShowsOnlyOneLine() {
        render(work("火遮眼", "火遮眼"))
        rule.onAllNodesWithText("火遮眼", substring = false).assertCountEquals(1)
        assertFalse("短中文片名不应插入零宽空格", softWrapLongRuns("火遮眼").contains('\u200B'))
    }

    @Test
    fun blankOrigDoesNotAddSubtitle() {
        render(work("火遮眼", "   "))
        rule.onAllNodesWithText("火遮眼", substring = false).assertCountEquals(1)
    }

    @Test
    fun bilingualTitleKeepsInfoVisibleAndWithinBounds() {
        val title = "The Extremely Long English Movie Title Without Any Spaces 1234567890"
        val orig = "夜の長い映画タイトル"
        render(work(title, orig))
        rule.onNodeWithText(softWrapLongRuns(title)).assertExists()
        rule.onNodeWithText(orig).assertExists()
        // 评分 / 软标签仍在详情树内（LazyColumn 可滚动，不被标题挤掉）
        rule.onNodeWithText("8.1", substring = true).assertExists()
        rule.onNodeWithText("剧情").assertExists()
        // 标题与副标题均在屏幕安全区内，未撑破布局
        val rootBounds = rule.onRoot().fetchSemanticsNode().boundsInRoot
        listOf(softWrapLongRuns(title), orig).forEach { txt ->
            val b = rule.onNodeWithText(txt).fetchSemanticsNode().boundsInRoot
            assertTrue("title overflows root: $txt", b.right <= rootBounds.right + 1f)
            assertTrue("title overflows root: $txt", b.bottom <= rootBounds.bottom + 1f)
        }
    }

    @Test
    fun detailTitleUsesExistingFsTiersAndTwoLineWrap() {
        val src = File("src/main/java/com/truegrid/pinwei/tvnative/ui/DetailScreen.kt").readText()
        assertTrue("主标题走 fs(32f)", src.contains("fontSize = fs(32f)"))
        assertTrue("副标题走现有 fs(16f) 档", src.contains("fontSize = fs(16f)"))
        assertTrue("主标题两级行限制", src.contains("maxLines = 2"))
        assertTrue("启用 softWrap", src.contains("softWrap = true"))
        assertTrue("溢出省略", src.contains("overflow = TextOverflow.Ellipsis"))
        assertTrue("信息区限定宽度", src.contains("Column(Modifier.weight(1f))"))
        // fs() 随系统字号档位缩放：档位递增且副标题始终小于主标题
        assertTrue(FontSize.STANDARD.scale < FontSize.LARGE.scale)
        assertTrue(FontSize.LARGE.scale < FontSize.XLARGE.scale)
        FontSize.entries.forEach { tier ->
            assertTrue(16f * tier.scale < 32f * tier.scale)
        }
    }

    @Test
    fun softWrapLongRunsBreaksUnbrokenLatinAndHangul() {
        val longLatin = "A".repeat(70)
        val wrapped = softWrapLongRuns(longLatin)
        assertTrue("超长无空格英文串需插入折行点", wrapped.contains('\u200B'))
        assertEquals(longLatin, wrapped.replace("\u200B", ""))
        assertTrue("插入后任意连续段 <= 24", wrapped.split('\u200B').all { it.length <= 24 })

        val longHangul = "가".repeat(60)
        val wrappedHangul = softWrapLongRuns(longHangul)
        assertTrue("超长无空格韩文串需插入折行点", wrappedHangul.contains('\u200B'))
        assertEquals(longHangul, wrappedHangul.replace("\u200B", ""))

        // CJK 汉字 / 假名 / 空白本身可自然断行，不插零宽空格
        assertEquals("萬妖圖錄傳", softWrapLongRuns("萬妖圖錄傳"))
        assertEquals("怪獣８号 / 家族計画", softWrapLongRuns("怪獣８号 / 家族計画"))
        assertEquals("Avengers: Doomsday", softWrapLongRuns("Avengers: Doomsday"))
    }
}
