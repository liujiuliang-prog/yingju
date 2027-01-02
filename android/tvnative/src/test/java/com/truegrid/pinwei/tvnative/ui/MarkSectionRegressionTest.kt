package com.truegrid.pinwei.tvnative.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 全 APP 统一评价组件（详情页 / 口味测试猜片页共用）回归，2.54-10 单一 MarkPanel：
 * - 2.69.0：单一评价入口打开同一个面板，四态 + 看过两态同屏平铺；
 * - 点选即提交对应维度、面板不关闭；跳过 = unknown，不写 mark；
 * - 两个维度互不覆盖，与 liu 8223879346 / 8225300740 / 8258057167 一致。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MarkSectionRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun singlePanelSubmitsWatchedWithoutClosingAndSkipStaysIndependent() {
        var rating: String? = null
        var watched: Boolean? = null
        var skips = 0
        var dialogOpen: Boolean? = null
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(900.dp, 600.dp)) {
                    MarkSection(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = { rating = it },
                        onWatched = { watched = it },
                        onLoginRequired = {},
                        showSkip = true,
                        backMeansSkip = true,
                        onSkip = { skips += 1 },
                        onDialogOpenChanged = { dialogOpen = it },
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(false, dialogOpen)

        // 2.69.0：仅一个评价入口，打开单一 MarkPanel，默认落焦评分区「超爱」
        rule.onAllNodesWithTag("mark_watched_q").assertCountEquals(0)
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("mark_watched_dialog").assertExists()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        assertEquals(true, dialogOpen)
        // 下移到「看过吗」首项，方向键只移焦、不提交
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        )
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_true").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT))
        )
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_false").assertIsFocused()
        assertNull(watched)

        // OK 确认：只写 watched，不写 rating；面板不关闭
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals(false, watched)
        assertNull(rating)
        rule.onNodeWithTag("mark_watched_dialog").assertExists()
        assertEquals(true, dialogOpen)

        // 跳过 = unknown，不写 mark、不改 watched，并关闭面板
        rule.onNodeWithTag("fourway_skip").performClick()
        rule.waitForIdle()
        assertEquals(1, skips)
        assertNull(rating)
        assertEquals(false, watched)
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
        assertEquals(false, dialogOpen)

        // 再次打开同一面板，跳过仍走 fourway_skip
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        rule.onNodeWithTag("fourway_skip").performClick()
        rule.waitForIdle()
        assertEquals(2, skips)
        assertNull(rating)
        assertEquals(false, watched)
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
    }

    @Test
    fun watchedBackCancelDoesNotWrite() {
        var watched: Boolean? = null
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(900.dp, 600.dp)) {
                    MarkSection(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = {},
                        onWatched = { watched = it },
                        onLoginRequired = {},
                        showSkip = true,
                        backMeansSkip = true,
                    )
                }
            }
        }
        rule.onNodeWithTag("mark_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
        )
        rule.waitForIdle()
        assertNull(watched)
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)
    }
}
