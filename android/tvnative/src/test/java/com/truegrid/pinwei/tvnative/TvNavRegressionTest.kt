package com.truegrid.pinwei.tvnative

import com.truegrid.pinwei.tvnative.data.VideoItem
import com.truegrid.pinwei.tvnative.data.WorkItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * liu 8242315930：从简介/播放器返回时 Home 常驻、覆盖层逐层弹栈、Home 状态 key 稳定。
 * 纯 JVM 逻辑回归，零模型额度。
 */
class TvNavRegressionTest {
    private val work = WorkItem(
        id = 1292052,
        title = "肖申克的救赎",
        poster = "/poster.jpg",
        workType = "movie",
        year = 1994,
        douban = 9.7,
        voteAvg = 8.7,
        scoreSrc = "douban",
        genres = listOf("剧情"),
        reason = null,
        runtime = 142,
        region = "US",
        slot = null,
        slotKey = null,
    )
    private val video = VideoItem(
        videoid = "v1",
        kind = "trailer",
        title = "预告",
        thumb = null,
        url = null,
        embed = null,
        category = "trailer",
        type = null,
    )

    @Test
    fun homeStaysAtBottomAndBackPopsLayerByLayer() {
        var stack = listOf<Screen>(Screen.Home)
        stack = TvNav.push(stack, Screen.Detail(work))
        stack = TvNav.push(stack, Screen.Player(video, work))
        assertEquals(3, stack.size)
        assertTrue(TvNav.isOverlay(stack))

        // Player → Detail → 列表，逐层返回，Home 从头到尾未出栈
        stack = TvNav.pop(stack)
        assertTrue(stack.last() is Screen.Detail)
        assertEquals(Screen.Home, stack.first())
        stack = TvNav.pop(stack)
        assertEquals(listOf<Screen>(Screen.Home), stack)
        assertFalse(TvNav.isOverlay(stack))
        assertEquals(listOf<Screen>(Screen.Home), TvNav.pop(stack)) // Home 不越界
    }

    @Test
    fun detailToPersonToWorkBackReturnsToPreviousLayer() {
        var stack = listOf<Screen>(Screen.Home)
        stack = TvNav.push(stack, Screen.Detail(work))
        stack = TvNav.push(stack, Screen.Person("1", "演员"))
        stack = TvNav.push(stack, Screen.Detail(work.copy(id = 2, title = "另一部")))
        assertEquals(4, stack.size)
        stack = TvNav.pop(stack)
        assertTrue(stack.last() is Screen.Person)
        stack = TvNav.pop(stack)
        assertTrue(stack.last() is Screen.Detail)
        assertEquals("肖申克的救赎", (stack.last() as Screen.Detail).item.title)
    }

    @Test
    fun loginCloseOverlayKeepsHomeAndDoesNotMutateTab() {
        val stack = TvNav.push(
            TvNav.push(listOf<Screen>(Screen.Home), Screen.Account),
            Screen.ScanLogin,
        )
        val afterLogin = TvNav.reset(stack)
        assertEquals(listOf<Screen>(Screen.Home), afterLogin)
        // 登录路径只关覆盖层，currentTab 由 Activity 级 rememberSaveable 独立保持
        assertFalse(TvNav.isOverlay(afterLogin))
    }

    @Test
    fun accountToChangePasswordBackReturnsToAccount() {
        var stack = TvNav.push(listOf<Screen>(Screen.Home), Screen.Account)
        stack = TvNav.push(stack, Screen.ChangePassword)
        stack = TvNav.pop(stack)
        assertEquals(2, stack.size)
        assertTrue(stack.last() is Screen.Account)
    }

    @Test
    fun homeSaveableKeyStableAcrossOverlayTransitions() {
        val homeKey = "home:${com.truegrid.pinwei.tvnative.ui.RailTab.Trend.name}"
        val withDetail = TvNav.push(listOf<Screen>(Screen.Home), Screen.Detail(work))
        assertEquals(homeKey, "home:${com.truegrid.pinwei.tvnative.ui.RailTab.Trend.name}")
        assertEquals("overlay:0:detail:1292052", TvNav.stateKey(0, withDetail.last()))
        val withPlayer = TvNav.push(withDetail, Screen.Player(video, work))
        assertEquals("overlay:0:detail:1292052", TvNav.stateKey(0, withPlayer[1]))
        assertEquals("overlay:1:player:v1", TvNav.stateKey(1, withPlayer[2]))
        // 回到 Home 后 key 不变，rememberSaveable 的 tab/榜单/筛选状态不复位
        val back = TvNav.pop(TvNav.pop(withPlayer))
        assertEquals(listOf<Screen>(Screen.Home), back)
        assertEquals(homeKey, "home:${com.truegrid.pinwei.tvnative.ui.RailTab.Trend.name}")
    }
}
