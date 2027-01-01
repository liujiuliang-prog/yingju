package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * R38 扫码登录即时生效 + R42 检查更新可见反馈 的确定性回归。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class R38AndR42RegressionTest {
    private val dispatcher = StandardTestDispatcher()
    private val vms = mutableListOf<MainViewModel>()

    private fun vm(): MainViewModel = MainViewModel().also { vms.add(it) }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        // 取消每个 ViewModel 的 viewModelScope，避免残留协程占用 Dispatchers.Main 污染后续测试
        val clear = MainViewModel::class.java.getDeclaredMethod("onCleared")
        clear.isAccessible = true
        vms.forEach { runCatching { clear.invoke(it) } }
        vms.clear()
        // 让已排队的取消/轮询协程完全退出后再 resetMain，避免 TestMainDispatcher 并发读写
        dispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
    }

    @Test
    fun pairLoginTakesEffectImmediatelyWithoutFixedDelay() = runTest(dispatcher.scheduler) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val vm = vm()
        // 避免 init 的自动检查更新触网
        vm.updateFetchForTest = { AppUpdateInfo(fromServer = false) }
        vm.init(ctx)
        vm.pairCreateForTest = { _, _ -> PairCodeInfo(code = "code-r38", expiresIn = 600) }
        var polls = 0
        vm.pairPollForTest = { _ ->
            polls++
            listOf(
                PairMessage(
                    type = "login",
                    token = "tok-r38",
                    user = UserProfile(userId = "u-r38", username = "观影片"),
                )
            )
        }

        vm.startPairLogin()
        // 只跑当前时刻（t=0）的任务：首轮 poll 立即执行，不空等 1.5s / 800ms
        runCurrent()

        assertTrue("poll should run immediately at t=0", polls == 1)
        assertTrue("auth must be set without advancing virtual time", testScheduler.currentTime < 800L)
        assertTrue("login state must be immediate", vm.auth.value.isLoggedIn)
        assertEquals("tok-r38", vm.auth.value.token)
        assertEquals("观影片", vm.auth.value.user?.username)
        assertTrue("pair success state must be immediate", vm.pair.value.success)
        // 已登录后轮询停止，不会重复请求
        runCurrent()
        assertEquals(1, polls)
    }

    @Test
    fun cancelPairLoginStopsPollingAndClearsState() = runTest(dispatcher.scheduler) {
        val vm = vm()
        vm.pairCreateForTest = { _, _ -> PairCodeInfo(code = "code-cancel") }
        vm.pairPollForTest = { emptyList() }
        vm.startPairLogin()
        runCurrent()
        assertEquals("code-cancel", vm.pair.value.code)
        vm.cancelPairLogin()
        assertEquals("", vm.pair.value.code)
        assertTrue(!vm.pair.value.success)
    }

    @Test
    fun manualCheckUpdateSurfacesFailureInsteadOfSilence() = runTest(dispatcher.scheduler) {
        val vm = vm()
        vm.updateFetchForTest = { AppUpdateInfo(fromServer = false, error = "服务不可达") }
        vm.checkUpdate(auto = false)
        runCurrent()
        val st = vm.update.value
        assertTrue(!st.checking)
        assertEquals("服务不可达", st.error)
        assertNull(st.info)
    }

    @Test
    fun manualCheckUpdateReportsLatestAndNewVersion() = runTest(dispatcher.scheduler) {
        val vm = vm()
        vm.updateFetchForTest = {
            AppUpdateInfo(
                fromServer = true, currentCode = 44, latestCode = 44,
                latestVersion = "2.36.0", needUpdate = false,
            )
        }
        vm.checkUpdate(auto = false)
        runCurrent()
        assertTrue(vm.update.value.checkedOnce)
        assertTrue(vm.update.value.upToDate)
        assertNull(vm.update.value.error)
        assertNull(vm.update.value.info)

        vm.updateFetchForTest = {
            AppUpdateInfo(
                fromServer = true, currentCode = 44, latestCode = 45,
                latestVersion = "2.37.0", needUpdate = true,
            )
        }
        vm.checkUpdate(auto = false)
        runCurrent()
        val st = vm.update.value
        assertNotNull(st.info)
        assertEquals("2.37.0", st.info!!.latestVersion)
        assertTrue(!st.upToDate)

        // 关闭弹窗后保留 info，供设置页/更新页内联展示「发现新版本」，不变成无反馈
        vm.dismissUpdate()
        assertTrue(vm.update.value.dismissed)
        assertNotNull(vm.update.value.info)
    }
}
