package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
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
    fun accountHelpRailItemDoesNotOpenOnFocusAndOpensOnClick() {
        val calls = mutableListOf<RailTab>()
        rule.setContent {
            PinweiTvTheme(lang = UiLang.ZH, fontSize = FontSize.STANDARD, themeMode = ThemeMode.DARK) {
                Box(Modifier.size(104.dp, 700.dp)) {
                    LeftRail(
                        currentTab = RailTab.Trend,
                        onTab = { calls.add(it) },
                        railRequester = remember { FocusRequester() },
                        contentRequester = remember { FocusRequester() },
                    )
                }
            }
        }
        rule.waitForIdle()
        // 覆盖层返回后还焦到「我的」栏位：只落焦，不得自动 push 导致弹回「我的」
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertTrue(calls.isEmpty())
        // 显式确认才进入「我的」（语义点击；真机为 OK/鼠标）
        rule.onNodeWithTag("rail_AccountHelp").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf(RailTab.AccountHelp), calls)
        // 普通栏目仍保持「焦点移入即切换」
        calls.clear()
        rule.onNodeWithTag("rail_Discover").performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        assertEquals(listOf(RailTab.Discover), calls)
    }

    @Test
    fun guessChipsConfirmOnSingleClickAndKeepDimensionsSeparate() {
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
        rule.onNodeWithTag("guess_rating_favorite").performClick()
        rule.waitForIdle()
        assertEquals("favorite", rating)

        // 没看过：只写 watched=false，不覆盖偏好
        rule.onNodeWithTag("guess_watched_false").performClick()
        rule.waitForIdle()
        assertEquals(false, watched)
        assertEquals("favorite", rating)

        // 跳过：signal=unknown 由上层处理，不覆盖 watched
        rule.onNodeWithTag("guess_skip").performClick()
        rule.waitForIdle()
        assertEquals(1, skips)
        assertEquals(false, watched)
        assertEquals("favorite", rating)
    }
}
