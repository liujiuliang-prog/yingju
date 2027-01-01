package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.truegrid.pinwei.tvnative.data.ApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.SocketTimeoutException
import org.robolectric.annotation.Config

/**
 * liu 2.62-2~16 真机反馈合并清单回归守护（同包一次修完）。
 * - 2.62-12：MarkPanel 单一 OK 入口（遥控器一次 OK 只写一次，再次确认才取消）
 * - 2.62-7：多选筛选无独立「完成」键 + 返回提示五语齐全
 * - 2.62-9：5xx / 超时不再误显示「登录遇到问题」+ 候选请求自动重试
 * - 2.62-11：登录态变化重拉候选，已标记/自填喜欢下推 excluded_ids
 * - 2.62-15：calibrated / 画像失败绝不清空推荐，类型胶囊不随空态卸载
 * - 2.62-16：variety/anime 推荐下推 regions/langTags 硬约束
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Two62RegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun src(rel: String): String = File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    private fun dpad(code: Int) = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))

    @Test
    fun remoteOkWritesRatingOnceAndSecondOkClears() {
        var state by mutableStateOf<String?>(null)
        var watched by mutableStateOf<Boolean?>(null)
        val calls = mutableListOf<String>()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    MarkSection(
                        state = state,
                        watched = watched,
                        isLoggedIn = true,
                        onRating = { state = it; calls.add("rating:$it") },
                        onWatched = { watched = it; calls.add("watched:$it") },
                        onLoginRequired = {},
                        onClearRating = { state = null; calls.add("clearRating") },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        // 2.62-12：一次遥控器 OK 只写一次（若双分发会先写后立刻清成未设置）
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_CENTER))
        rule.waitForIdle()
        assertEquals(listOf("rating:favorite"), calls)
        // 同项再次确认才取消
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_CENTER))
        rule.waitForIdle()
        assertEquals(listOf("rating:favorite", "clearRating"), calls)
    }

    @Test
    fun backWithSkipCountsOnceAndClosesPanel() {
        var skips = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    MarkSection(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = {},
                        onWatched = {},
                        onLoginRequired = {},
                        showSkip = true,
                        backMeansSkip = true,
                        onSkip = { skips += 1 },
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        // 2.62-12：BACK 只触发一次 onSkip（不与 Dialog(onDismissRequest) 双触发）
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_BACK))
        rule.waitForIdle()
        assertEquals(1, skips)
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
    }

    @Test
    fun friendlyErrorNeverShowsLoginWordingForListRequests() {
        val api = src("data/ApiClient.kt")
        assertTrue(api.contains("is RetryableServerException -> \"服务器忙，请按重试\""))
        assertTrue(api.contains("is java.net.SocketTimeoutException -> \"加载超时，请按重试\""))
        // 登录文案只允许出现在登录专用映射里
        val general = api.substringAfter("fun friendlyError(").substringBefore("fun friendlyLoginError(")
        assertFalse(general.contains("登录遇到问题"))
        // 候选等列表请求 5xx / 超时自动重试（指数退避）
        assertTrue(api.contains("fun tasteCandidatesResult("))
        assertTrue(api.contains("if (attempt >= 2) return@withContext null to friendlyError(e)"))

        // 纯函数兜底：超时映射不落到登录文案
        val msg = ApiClient.friendlyError(SocketTimeoutException("timeout"))
        assertEquals("加载超时，请按重试", msg)
    }

    @Test
    fun multiSelectFilterHasNoDoneKeyAndFiveLanguageBackHint() {
        val panel = src("ui/DpadFilterPanel.kt")
        assertFalse(panel.contains("doneRequester"))
        assertFalse(panel.contains("filter_done_"))
        assertTrue(panel.contains("text = opt(\"filter_back_hint\")"))
        // 2.62-6：FlowRow 视觉行列跨行移焦
        assertTrue(panel.contains("up = optionVertical(optIdx, -1)"))
        assertTrue(panel.contains("down = optionVertical(optIdx, 1)"))
        // 五语返回提示均非 key 外露
        UiLang.entries.forEach { lang ->
            val t = I18nOptions.t(lang, "filter_back_hint")
            assertTrue("$lang 缺 filter_back_hint", t.isNotBlank() && t != "filter_back_hint")
        }
    }

    @Test
    fun tasteQuizReloadsOnTokenAndPushesExcludedIds() {
        val quiz = src("ui/TasteQuizScreen.kt")
        assertTrue(quiz.contains("put(\"excluded_ids\", JSONArray(excludedIds()))"))
        assertTrue(quiz.contains("myMarks.values.forEach"))
        assertTrue(quiz.contains("spokenMovies.forEach"))
        // 登录态 / token 变化重拉 6/6 候选
        assertTrue(quiz.contains("LaunchedEffect(step, token)"))
    }

    @Test
    fun homeNeverClearsRecosWhenCalibratedOrTasteFailed() {
        val home = src("ui/HomeScreen.kt")
        assertTrue(home.contains("isCalibrated -> Unit"))
        assertTrue(home.contains("tasteError != null -> Unit"))
        // 2.62-15：类型胶囊提升到推荐内容之外，空态不卸载焦点
        assertTrue(home.contains("RecoTopBar("))
        assertTrue(home.contains("CategoryEmptyState()"))
        val vm = src("data/MainViewModel.kt")
        assertTrue(vm.contains("recoRowsByKind"))
        assertTrue(vm.contains("fun retryLoadTaste()"))
    }

    @Test
    fun varietyAnimeCuratedPushesHardConstraints() {
        val api = src("data/ApiClient.kt")
        assertTrue(api.contains("put(\"regions\", JSONArray(regs))"))
        assertTrue(api.contains("put(\"langTags\", JSONArray(langs))"))
        val varietyBranch = api.substringAfter("val channel = if (kind == \"anime\")").substringBefore("val d = postJson(\"/v1/filter/query\"")
        assertTrue(varietyBranch.contains("regions"))
        assertTrue(varietyBranch.contains("langTags"))
    }
}
