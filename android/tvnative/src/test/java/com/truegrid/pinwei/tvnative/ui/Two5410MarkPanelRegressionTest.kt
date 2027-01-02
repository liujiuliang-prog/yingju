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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 2.54-10（liu 8258057167 / 8276344935）单一 MarkPanel 回归：
 * ① 先「喜欢」再「看过」→ 面板不关、两胶囊分别回显、两维度各自提交；
 * ② 反向顺序（先「看过」再「喜欢」）同样；
 * ③ 同项再点取消评价不影响「看过」；
 * ④ 纯遥控器（D-Pad + OK + 完成）完整路径与精准还焦；
 * ⑤ 五语文案复用既有词条，无内部 key 外露。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Two5410MarkPanelRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    private fun dpad(code: Int) = ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))

    /** 模拟后端 /v1/user/marks/full 回显的 state 值（like/so-so/dislike → want_watch/neutral/not_watch） */
    private fun backendState(rating: String) = when (rating) {
        "like" -> "want_watch"
        "so-so" -> "neutral"
        "dislike" -> "not_watch"
        else -> rating
    }

    @Test
    fun ratingThenWatchedInSinglePanelWithBothEchoes() {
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
                        onRating = { state = backendState(it); calls.add("rating:$it") },
                        onWatched = { watched = it; calls.add("watched:$it") },
                        onClearRating = { state = null; calls.add("clearRating") },
                        onLoginRequired = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("fourway_opt_like").performClick()
        rule.waitForIdle()
        // 提交后不关面板
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("mark_watched_opt_true").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("mark_done").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
        assertEquals(listOf("rating:like", "watched:true"), calls)
        rule.onNodeWithText(I18n.t(UiLang.ZH, "like_q") + " " + I18n.t(UiLang.ZH, "like"), substring = true).assertExists()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "watched_q") + " " + I18n.t(UiLang.ZH, "watched_yes"), substring = true).assertExists()
    }

    @Test
    fun watchedThenRatingInSinglePanelWithBothEchoes() {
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
                        onRating = { state = backendState(it); calls.add("rating:$it") },
                        onWatched = { watched = it; calls.add("watched:$it") },
                        onClearRating = { state = null; calls.add("clearRating") },
                        onLoginRequired = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        // 2.69.0：单一评价入口打开面板，默认落焦评分区，下移到看过区
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_DOWN))
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_true").assertIsFocused()
        rule.onNodeWithTag("mark_watched_opt_true").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("fourway_opt_favorite").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("mark_done").performClick()
        rule.waitForIdle()
        assertEquals(listOf("watched:true", "rating:favorite"), calls)
        rule.onNodeWithText(I18n.t(UiLang.ZH, "like_q") + " " + I18n.t(UiLang.ZH, "favorite"), substring = true).assertExists()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "watched_q") + " " + I18n.t(UiLang.ZH, "watched_yes"), substring = true).assertExists()
    }

    @Test
    fun clearingSameRatingDoesNotAffectWatched() {
        var state by mutableStateOf<String?>("want_watch")
        var watched by mutableStateOf<Boolean?>(true)
        val calls = mutableListOf<String>()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    MarkSection(
                        state = state,
                        watched = watched,
                        isLoggedIn = true,
                        onRating = { state = backendState(it); calls.add("rating:$it") },
                        onWatched = { watched = it; calls.add("watched:$it") },
                        onClearRating = { state = null; calls.add("clearRating") },
                        onLoginRequired = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_opt_like").performClick()
        rule.waitForIdle()
        assertEquals(listOf("clearRating"), calls)
        assertEquals(null, state)
        assertEquals(true, watched)
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("mark_done").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(I18n.t(UiLang.ZH, "watched_q") + " " + I18n.t(UiLang.ZH, "watched_yes"), substring = true).assertExists()
    }

    @Test
    fun remoteOnlyPathSubmitsBothDimensionsAndReturnsFocusToTriggerCapsule() {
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
                        onRating = { state = backendState(it); calls.add("rating:$it") },
                        onWatched = { watched = it; calls.add("watched:$it") },
                        onClearRating = { state = null; calls.add("clearRating") },
                        onLoginRequired = {},
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_RIGHT))
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_CENTER))
        rule.waitForIdle()
        assertEquals("want_watch", state)
        // 下移进入「看过吗」首项，OK 提交
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_DOWN))
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_true").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_CENTER))
        rule.waitForIdle()
        assertEquals(true, watched)
        // 下移到「完成」，OK 关闭并还焦到「喜欢吗」胶囊
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_DOWN))
        rule.waitForIdle()
        rule.onNodeWithTag("mark_done").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(dpad(KeyEvent.KEYCODE_DPAD_CENTER))
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
        rule.onNodeWithTag("mark_like_q").assertIsFocused()
        assertEquals(listOf("rating:like", "watched:true"), calls)
    }

    @Test
    fun fiveLanguagesReuseExistingLabelsWithoutInternalKeys() {
        val keys = listOf("like_q", "watched_q", "done", "fourway_hint", "watched_hint", "taste_skip")
        UiLang.entries.forEach { lang ->
            keys.forEach { key ->
                val text = I18n.t(lang, key)
                assertTrue("$lang/$key blank", text.isNotBlank())
                if (key.contains('_')) assertFalse("$lang/$key leaked key", text == key)
            }
        }
        var currentLang by mutableStateOf(UiLang.ZH)
        rule.setContent {
            PinweiTvTheme(lang = currentLang, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1000.dp, 700.dp)) {
                    MarkSection(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = {},
                        onWatched = {},
                        onLoginRequired = {},
                    )
                }
            }
        }
        UiLang.entries.forEach { lang ->
            rule.runOnIdle { currentLang = lang }
            rule.waitForIdle()
            rule.onNodeWithTag("mark_like_q").performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("mark_done").assertExists()
            rule.onNodeWithText(I18n.t(lang, "done")).assertExists()
            rule.onNodeWithTag("mark_done").performClick()
            rule.waitForIdle()
        }
    }
}
