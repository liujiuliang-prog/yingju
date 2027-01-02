package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 2.48-4 / 2.48-5 / 2.48-7：搜索归一化、批量拆词、按 kind 过滤分组。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TasteQuerySpecTest {

    @Test
    fun normalizesFullWidthAndRepeatedSpaces() {
        assertEquals("盗 梦 空间", normalizeTasteQuery("  盗 梦　空间  "))
        assertEquals("偷天陷阱", normalizeTasteQuery("偷天陷阱"))
    }

    @Test
    fun splitsBatchInputByCommaAndDunhao() {
        assertEquals(
            listOf("汤姆·汉克斯", "汤姆·克鲁斯", "诺兰"),
            splitTasteQuery("汤姆·汉克斯， 汤姆·克鲁斯、诺兰"),
        )
        assertEquals(emptyList<String>(), splitTasteQuery("   "))
    }

    @Test
    fun filtersGroupsByKindAndNeverMixesMoviesIntoPeople() {
        val d = JSONObject().apply {
            put("groups", JSONArray().apply {
                put(JSONObject().apply {
                    put("type", "movie")
                    put("items", JSONArray().apply {
                        put(JSONObject().put("id", "m27205").put("tmdb_id", 27205).put("name", "盗梦空间"))
                    })
                })
                put(JSONObject().apply {
                    put("type", "person")
                    put("items", JSONArray().apply {
                        put(JSONObject().put("id", "7").put("name", "诺兰").put("role", "director"))
                    })
                })
            })
        }
        val people = filterTasteGroups(d, "actor")
        assertEquals(1, people.size)
        assertEquals("诺兰", people[0].optString("name"))
        val movies = filterTasteGroups(d, "movie")
        assertEquals(1, movies.size)
        assertEquals("盗梦空间", movies[0].optString("name"))
        assertTrue(filterTasteGroups(d, "tv").isEmpty())
    }
}

/** 2.48-1 / 2.48-9：左栏「我的」焦点不自动打开；猜片评价条单击即确认。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class Two48UiRegressionTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun accountHelpRailItemSwitchesOnFocusAndConfirmsOnClick() {
        // 2.59-1：移除 2.48-1 的 AccountHelp 例外；左栏所有栏目统一「焦点移入即切换右侧内容」，
        // 仅「OK/点击确认」与「焦点移入」分离，供「我的」进入账号详情使用。
        val calls = mutableListOf<RailTab>()
        val confirms = mutableListOf<RailTab>()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(104.dp, 700.dp)) {
                    LeftRail(
                        currentTab = RailTab.Trend,
                        onTab = { calls.add(it) },
                        onConfirm = { confirms.add(it) },
                        railRequester = remember { FocusRequester() },
                        contentRequester = remember { FocusRequester() },
                    )
                }
            }
        }
        rule.waitForIdle()
        // 焦点移入「我的」即切右侧内容页，不得例外
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(listOf(RailTab.AccountHelp), calls)
        assertTrue(confirms.isEmpty())
        // 显式确认（OK / 鼠标点击）才进入账号详情
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf(RailTab.AccountHelp), confirms)
        assertEquals(listOf(RailTab.AccountHelp), calls)
        // 普通栏目同样保持「焦点移入即切换」
        calls.clear()
        rule.onNodeWithTag("rail_Discover").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(listOf(RailTab.Discover), calls)
    }

    @Test
    fun guessChipsOpenDialogsAndConfirmByDpadOrClick() {
        var rating: String? = null
        var watched: Boolean? = null
        var skips = 0
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(1100.dp, 700.dp)) {
                    GuessMarkChips(
                        state = null,
                        watched = null,
                        isLoggedIn = true,
                        onRating = { rating = it },
                        onWatched = { watched = it },
                        onSkip = { skips += 1 },
                        onLoginRequired = {},
                        sectionKey = "t",
                    )
                }
            }
        }
        rule.waitForIdle()
        // 2.69.0：评价入口合并为一个（不再有第二个「看过吗」胶囊），也不平铺四+三选项
        rule.onNodeWithTag("guess_like_q").assertExists()
        rule.onAllNodesWithTag("guess_watched_q").assertCountEquals(0)
        rule.onAllNodesWithTag("guess_rating_favorite").assertCountEquals(0)

        // 2.54-10 单一 MarkPanel：点「喜欢吗」落焦首项「超爱」，OK 直接提交且面板不关
        rule.onNodeWithTag("guess_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()
        rule.onNodeWithTag("fourway_opt_favorite").assertIsFocused()
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals("favorite", rating)
        rule.onNodeWithTag("fourway_rating_dialog").assertExists()

        // 不关面板，直接下移到「看过吗」；→ 没看过 + OK 确认，不覆盖偏好
        rule.onNodeWithTag("fourway_rating_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        )
        rule.waitForIdle()
        rule.onNodeWithTag("mark_watched_opt_true").assertIsFocused()
        rule.onNodeWithTag("mark_watched_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        )
        rule.onNodeWithTag("mark_watched_dialog").performKeyPress(
            ComposeKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
        )
        rule.waitForIdle()
        assertEquals(false, watched)
        assertEquals("favorite", rating)
        rule.onNodeWithTag("mark_done").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("fourway_rating_dialog").assertCountEquals(0)

        // 跳过：单一面板内点跳过 → unknown 由上层处理，不覆盖偏好/看过
        rule.onNodeWithTag("guess_like_q").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("fourway_skip").performClick()
        rule.waitForIdle()
        assertEquals(1, skips)
        assertEquals(false, watched)
        assertEquals("favorite", rating)
    }

}
