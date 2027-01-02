package com.truegrid.pinwei.tvnative.ui

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * liu 2.59-1~5 真机反馈合并清单回归守护。
 * 采用源码契约 + 纯函数断言，零网络依赖，避免 CI / 本地反复触发真实后端。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Two59RegressionTest {
    private fun src(rel: String): String = File("src/main/java/com/truegrid/pinwei/tvnative/$rel").readText()

    @Test
    fun `2 59 1 left rail focus in switches content for every tab including me`() {
        val rail = src("ui/LeftRail.kt")
        assertTrue(rail.contains("onFocused = { if (!selected) onTab(tab) }"))
        assertFalse(rail.contains("tab != RailTab.AccountHelp"))
        assertTrue(rail.contains("onConfirm: (RailTab) -> Unit = onTab"))
        assertTrue(rail.contains("onClick = { onConfirm(tab) }"))

        val scaffold = src("ui/MainScaffold.kt")
        // 2.62-3：「我的」移焦即切右侧呈现 MeScreen 本体（9 项），删除两按钮摘要页 MeHomeContent
        assertTrue(scaffold.contains("RailTab.AccountHelp -> MeScreen("))
        assertTrue(scaffold.contains("embeddedInHome = true"))
        assertTrue(scaffold.contains("anchorStore.rememberAnchor(contentRequester)"))
        assertFalse(scaffold.contains("private fun MeHomeContent("))

        val activity = src("MainActivity.kt")
        // 2.62-4：左栏切换/确认栏目只切右侧内容，不再 push 账户覆盖层
        assertTrue(activity.contains("onTab = { tab -> currentTab = tab }"))
        assertTrue(activity.contains("onConfirm = { tab -> currentTab = tab }"))
        assertFalse(activity.contains("push(Screen.Account)"))
    }

    @Test
    fun `2 59 2 person avatar falls back from image to profile`() {
        assertEquals("https://img/a.jpg", tastePersonPoster(JSONObject().put("image", "https://img/a.jpg").put("profile", "https://img/b.jpg")))
        assertEquals("https://img/b.jpg", tastePersonPoster(JSONObject().put("profile", "https://img/b.jpg")))
        assertEquals("", tastePersonPoster(JSONObject()))
        assertTrue(src("ui/TasteQuizScreen.kt").contains("poster = tastePersonPoster(item)"))
    }

    @Test
    fun `2 59 3 genre grid has explicit dpad chain and text only state colors`() {
        val quiz = src("ui/TasteQuizScreen.kt")
        assertTrue(quiz.contains("TasteOptionGrid("))
        assertTrue(quiz.contains("anchorFocus(requesters.first()"))
        assertTrue(quiz.contains("if (nextIdx < labels.size) right = requesters[nextIdx]"))
        assertTrue(quiz.contains("if (prevIdx >= 0) left = requesters[prevIdx]"))
        assertTrue(quiz.contains("if (downIdx < labels.size) down = requesters[downIdx]"))
        assertTrue(quiz.contains("else down = continueReq"))
        assertTrue(quiz.contains("stateTextColor = textColors[i]"))
        val genreBody = quiz.substringAfter("private fun GenreStep(").substringBefore("private fun CountryStep(")
        assertFalse(genreBody.contains("FlowRow"))

        val account = src("ui/AccountScreens.kt")
        assertTrue(account.contains("stateTextColor: androidx.compose.ui.graphics.Color? = null"))
        assertTrue(account.contains("focused -> TvSpec.FocusText"))
        assertTrue(account.contains("stateTextColor != null -> stateTextColor"))
    }

    @Test
    fun `2 59 4 candidate load failure is distinct from empty state with retry`() {
        val api = src("data/ApiClient.kt")
        assertTrue(api.contains("suspend fun tasteCandidatesResult(body: JSONObject): Pair<JSONObject?, String?>"))

        val quiz = src("ui/TasteQuizScreen.kt")
        assertTrue(quiz.contains("ApiClient.tasteCandidatesResult(body())"))
        assertTrue(quiz.contains("candError = I18n.localizeMessage(lang, err)"))
        assertTrue(quiz.contains("onRetryCandidates = { loadCandidates() }"))
        assertTrue(quiz.contains("if (candError != null)"))
        assertTrue(quiz.contains("if (candidates.isEmpty())"))
        // 错误/空态分支必须先于「提交（0）」完成页出现
        assertTrue(quiz.indexOf("if (candError != null)") < quiz.indexOf("if (index >= candidates.size)"))
        assertTrue(quiz.contains("\"${'$'}{t(\"taste_submit\")}（${'$'}{feedback.size}）\""))
    }

    @Test
    fun `2 59 5 batch switch has feedback difference guard and preference reload`() {
        val vm = src("data/MainViewModel.kt")
        assertTrue(vm.contains("switchingKey = \"reco\""))
        assertTrue(vm.contains("private fun resetRecoSeenAndReload()"))
        assertTrue(vm.contains("curatedSeen.clear()"))
        assertTrue(vm.contains("sig == lastRecoSignature"))
        assertTrue(vm.contains("if (changed) resetRecoSeenAndReload()"))
        assertTrue(vm.contains("if (hadPref) resetRecoSeenAndReload()"))
        assertTrue(vm.contains("switchingKey = \"\""))

        val home = src("ui/HomeScreen.kt")
        assertTrue(home.contains("if (switching) t(\"changing\") else t(\"change_batch\")"))
        assertTrue(home.contains("clickableTvRequester(enabled = !switching, singleClick = true, onClick = onClick)"))

        // 五语「换批中…」词条齐全
        val i18n = src("ui/I18n.kt")
        assertEquals(5, Regex("\"changing\" to ").findAll(i18n).count())
    }
}
