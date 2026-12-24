@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.snapshotFlow
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * R33：首帧锚定焦点。节点 attach / 窗口获焦晚于首帧时单次 requestFocus 会静默失败（实测可见），
 * 改为按帧重试到真正拿到焦点；[isFocused] 可传入焦点态回调以避免抢用户已移走的焦点。
 */
suspend fun anchorFocus(
    requester: FocusRequester,
    isFocused: () -> Boolean = { false },
    attempts: Int = 20,
    intervalMs: Long = 50L,
) {
    repeat(attempts) {
        if (isFocused()) return
        withFrameNanos { }
        runCatching { requester.requestFocus() }
        if (isFocused()) return
        delay(intervalMs)
    }
}

/** 主输入模式：遥控器方向键主导 / 鼠标飞鼠主导（页面级单一数据源） */
enum class TvInputMode { Dpad, Pointer }

/** 海报清晰度分档：T0 本地占位 / T1 列表卡 / T2 获焦高清卡 */
enum class PosterTier { T0, T1, T2 }

/** 滚动降级档：正常 / 降档 / 快速滑动 */
enum class ScrollDegradeLevel { NORMAL, REDUCED, FAST_FLING }

/**
 * 参照 Freshtube GlobalKeyTranslator 的确定性按键归一（只补键码兼容，不吞任何事件）：
 * - Shield / 部分国产 USB 遥控器 / 手柄：BUTTON_B / ESCAPE → BACK；
 * - BUTTON_A / BUTTON_C → DPAD_CENTER（OK）。
 * 故意不映射 ENTER：Freshtube 实测部分盒子（如 G20s）把 ENTER 强转 DPAD_CENTER
 * 会导致输入框误弹键盘、OK 失效；ENTER 已包含在 DpadKeyCodes 中可直接工作。
 * minSdk 21 无 KeyEvent.changeKeyCode，按全参数构造等价事件。
 */
fun translateRemoteKey(event: AndroidKeyEvent): AndroidKeyEvent {
    if (event.action != AndroidKeyEvent.ACTION_DOWN && event.action != AndroidKeyEvent.ACTION_UP) return event
    val mapped = when (event.keyCode) {
        AndroidKeyEvent.KEYCODE_BUTTON_B, AndroidKeyEvent.KEYCODE_ESCAPE -> AndroidKeyEvent.KEYCODE_BACK
        AndroidKeyEvent.KEYCODE_BUTTON_A, AndroidKeyEvent.KEYCODE_BUTTON_C -> AndroidKeyEvent.KEYCODE_DPAD_CENTER
        else -> return event
    }
    return AndroidKeyEvent(
        event.downTime, event.eventTime, event.action, mapped,
        event.repeatCount, event.metaState, event.deviceId,
        event.scanCode, event.flags, event.source,
    )
}

/** 只认方向键+OK 为 Dpad 输入；音量键等不切模式，避免误伤（方案补充点2） */
private val DpadKeyCodes = setOf(
    AndroidKeyEvent.KEYCODE_DPAD_UP,
    AndroidKeyEvent.KEYCODE_DPAD_DOWN,
    AndroidKeyEvent.KEYCODE_DPAD_LEFT,
    AndroidKeyEvent.KEYCODE_DPAD_RIGHT,
    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
    AndroidKeyEvent.KEYCODE_ENTER,
)

/**
 * 页面根节点仲裁器：方向键切 Dpad，鼠标移动/滚轮切 Pointer。
 * 返回 false 不拦截按键，继续分发给焦点树（方案 §二.1 + 我的补充点2/3）。
 */
fun Modifier.tvInputModeArbitrator(
    onDpad: () -> Unit,
    onPointer: () -> Unit,
): Modifier = this
    .onPreviewKeyEvent { keyEvent ->
        // 读 Compose KeyEvent 的原生底层事件，绕开不同版本扩展属性的桥接差异
        val native = keyEvent.nativeKeyEvent
        if (native.action == AndroidKeyEvent.ACTION_DOWN && native.keyCode in DpadKeyCodes) onDpad()
        false
    }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Move || event.type == PointerEventType.Scroll) {
                    onPointer()
                }
            }
        }
    }

/**
 * 卡片 hover 状态：Enter 立即亮，Exit 延迟 120ms 收起（飞鼠防抖，方案 §二.2）。
 * 注：Compose 的 Enter/Exit 在部分飞鼠上收不到，Activity 层 onGenericMotionEvent 会兜底切 Pointer 模式。
 */
@Composable
fun rememberTvCardHoverState(exitGraceMs: Long = 120L): Pair<Boolean, Modifier> {
    var rawHovered by remember { mutableStateOf(false) }
    var stableHovered by remember { mutableStateOf(false) }

    LaunchedEffect(rawHovered) {
        if (rawHovered) {
            stableHovered = true
        } else {
            delay(exitGraceMs)
            stableHovered = false
        }
    }

    val hoverModifier = Modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                when (awaitPointerEvent().type) {
                    PointerEventType.Enter -> rawHovered = true
                    PointerEventType.Exit -> rawHovered = false
                }
            }
        }
    }
    return stableHovered to hoverModifier
}

/**
 * 200ms 防抖升清：视觉激活 + 非快速滑动持续 200ms 才升 T2；否则 T1；快速滑动未激活降到 T0。
 * 加入滞后窗口：降级易、恢复难，避免 degradeLevel 抖动导致反复重启（方案补充点6）。
 */
@Composable
fun rememberDebouncedCardActivation(
    isVisuallyActive: Boolean,
    degradeLevel: ScrollDegradeLevel,
    debounceMs: Long = 200L,
): PosterTier {
    var upgraded by remember { mutableStateOf(false) }
    LaunchedEffect(isVisuallyActive, degradeLevel) {
        val canUpgrade = isVisuallyActive && degradeLevel == ScrollDegradeLevel.NORMAL
        if (!canUpgrade) {
            upgraded = false
            return@LaunchedEffect
        }
        delay(debounceMs)
        upgraded = true
    }
    return when {
        degradeLevel == ScrollDegradeLevel.FAST_FLING && !isVisuallyActive -> PosterTier.T0
        upgraded && isVisuallyActive -> PosterTier.T2
        else -> PosterTier.T1
    }
}

/**
 * 行级滚动降级检测：连续高速跨越 item 才进入 FAST_FLING；停止后稳定 260ms 才恢复（滞后窗口）。
 * 滚轮步进不会锁死降级（速度阈值过滤，方案 §二.4）。
 */
@Composable
fun rememberScrollDegrade(listState: LazyListState): ScrollDegradeLevel {
    var level by remember { mutableStateOf(ScrollDegradeLevel.NORMAL) }
    var lastFastTime by remember { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        var lastPos = 0
        var lastT = 0L
        snapshotFlow { listState.firstVisibleItemIndex * 100_000 + listState.firstVisibleItemScrollOffset }
            .collect { pos ->
                val now = System.currentTimeMillis()
                if (lastT > 0) {
                    val dt = (now - lastT).coerceAtLeast(1)
                    val speed = abs(pos - lastPos).toFloat() / dt
                    if (speed > 2.5f) {
                        lastFastTime = now
                        level = ScrollDegradeLevel.FAST_FLING
                    }
                }
                lastPos = pos
                lastT = now
            }
    }
    // 恢复滞后：定时检查，距上次高速超过 260ms 才回正常档
    LaunchedEffect(Unit) {
        while (true) {
            delay(100)
            if (level == ScrollDegradeLevel.FAST_FLING &&
                System.currentTimeMillis() - lastFastTime > 260L
            ) {
                level = ScrollDegradeLevel.NORMAL
            }
        }
    }
    return level
}

/**
 * 鼠标拖拽横向滚动LazyRow（飞鼠/鼠标按住拖动浏览海报行）。
 * 用 detectDragGestures 直接驱动 listState.scrollBy，兼容滚轮与 D-pad；
 * 拖拽阈值由系统手势判定，短按仍可正常点击卡片进详情。
 */
@Composable
fun Modifier.draggableRow(state: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    return this.pointerInput(state) {
        detectDragGestures { _, dragAmount ->
            // onDrag 非 suspend，用 rememberCoroutineScope 发起滚动
            scope.launch { state.scrollBy(-dragAmount.x) }
        }
    }
}

/** 按 Tier 把 TMDB w342 换成 w500/w780；T0 返回 null（不发网络请求，本地色块占位）。
 *  低内存设备（§9.2）把 T2 压至 w500、T1 压至 w342。 */
fun posterUrlForTier(base: String?, tier: PosterTier, lowMemory: Boolean = false): String? {
    if (base.isNullOrBlank()) return null
    if (tier == PosterTier.T0) return null
    val size = when {
        lowMemory && tier == PosterTier.T1 -> "w342"
        lowMemory || tier == PosterTier.T1 -> "w500"
        else -> "w780"
    }
    return base.replace(Regex("/t/p/w\\d+/"), "/t/p/$size/")
}
