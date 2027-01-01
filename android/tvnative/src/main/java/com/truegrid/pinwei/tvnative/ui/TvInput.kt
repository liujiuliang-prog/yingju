@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.truegrid.pinwei.tvnative.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.snapshotFlow
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import android.view.InputDevice
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.sqrt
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
    var requested = 0
    repeat(attempts) {
        if (isFocused()) return
        withFrameNanos { }
        val ok = runCatching { requester.requestFocus(); true }.getOrDefault(false)
        if (ok) {
            requested++
            // 已 attach 并成功请求后最多补 2 帧（覆盖窗口未获焦竞态）即停，
            // 避免默认 isFocused={false} 时持续数百毫秒反复抢走用户已移走的焦点。
            if (requested >= 3 || isFocused()) return
        }
        delay(intervalMs)
    }
}

/**
 * Home 常驻层按键屏蔽判定（2.54-17 根因 C）：
 * 仅在覆盖层 / 全局弹窗 / 页内弹窗打开时屏蔽底层方向键与 OK；
 * 返回键永远交还 BackHandler。纯函数便于开关矩阵单测。
 */
internal fun homeShouldBlockKeys(
    overlayActive: Boolean,
    dialogActive: Boolean,
    dialogOpen: Boolean,
): Boolean = overlayActive || dialogActive || dialogOpen

/**
 * 覆盖层按键屏蔽判定：非顶层永远屏蔽；顶层只在全局弹窗（更新/退出确认）或页内弹窗
 * （dialogOpen）打开时屏蔽。此前误把 overlayActive 本身算进来，导致任意覆盖层顶层的
 * 方向键/OK 全被父级预览吞掉，只有 BACK 可用（简介页无法操作评价胶囊的根因）。
 */
internal fun overlayShouldBlockKeys(
    isTop: Boolean,
    dialogActive: Boolean,
    dialogOpen: Boolean,
): Boolean = !isTop || dialogActive || dialogOpen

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

/**
 * 规范 3.1：除音量/电源/媒体等系统按键外，方向键、OK、返回键及标准键盘按键
 * 一律视为 DPAD_MODE 输入（最近输入优先）。纯函数便于 JVM 单测。
 */
private val SystemOnlyKeyCodes = setOf(
    AndroidKeyEvent.KEYCODE_UNKNOWN,
    AndroidKeyEvent.KEYCODE_VOLUME_UP,
    AndroidKeyEvent.KEYCODE_VOLUME_DOWN,
    AndroidKeyEvent.KEYCODE_VOLUME_MUTE,
    AndroidKeyEvent.KEYCODE_MUTE,
    AndroidKeyEvent.KEYCODE_POWER,
    AndroidKeyEvent.KEYCODE_HEADSETHOOK,
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY,
    AndroidKeyEvent.KEYCODE_MEDIA_PAUSE,
    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    AndroidKeyEvent.KEYCODE_MEDIA_STOP,
    AndroidKeyEvent.KEYCODE_MEDIA_NEXT,
    AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS,
    AndroidKeyEvent.KEYCODE_MEDIA_REWIND,
    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
    AndroidKeyEvent.KEYCODE_CAMERA,
    AndroidKeyEvent.KEYCODE_FOCUS,
)

fun isDpadInputKey(keyCode: Int): Boolean = keyCode !in SystemOnlyKeyCodes

/**
 * 规范 3.1 补强：只有来自遥控器 / 键盘的按键才把输入模式切回 Dpad。
 * 部分 2.4G 飞鼠与蓝牙鼠标会把位移或左键同时上报为 DPAD 键（source 含 SOURCE_MOUSE /
 * SOURCE_TOUCHPAD / SOURCE_STYLUS），若一律切回 Dpad，API 30+ 会把光标设为 TYPE_NULL，
 * 用户看到的就是「全局鼠标失灵」。source=0（未知输入）保持兼容按遥控器处理。
 */
internal fun isRemoteKeySource(source: Int): Boolean {
    val pointerSources = InputDevice.SOURCE_MOUSE or
        InputDevice.SOURCE_MOUSE_RELATIVE or
        InputDevice.SOURCE_TOUCHPAD or
        InputDevice.SOURCE_STYLUS
    return (source and pointerSources) == 0
}

/**
 * 规范 3.2 飞鼠 Deadzone 防抖（无 Android 依赖，便于单测）：
 * 静置/手持的 1~3px 传感器微抖不得打断遥控器操作；仅当相对锚点位移 >= [thresholdPx]
 * （连续位移或 [windowMs] 内累计位移）才判定为有效鼠标移动。
 */
internal class PointerDeadzone(
    private val thresholdPx: Float = 8f,
    private val windowMs: Long = 100L,
) {
    private var anchorX = Float.NaN
    private var anchorY = Float.NaN
    private var anchorTime = 0L

    fun onPointerMove(x: Float, y: Float, nowMs: Long): Boolean {
        if (anchorX.isNaN()) {
            anchorX = x
            anchorY = y
            anchorTime = nowMs
            return false
        }
        // 超过时间窗口 → 以当前点为新锚点重新累计，防止慢速漂移跨窗口误触发
        if (nowMs - anchorTime >= windowMs) {
            anchorX = x
            anchorY = y
            anchorTime = nowMs
            return false
        }
        val dx = x - anchorX
        val dy = y - anchorY
        if (sqrt(dx * dx + dy * dy) >= thresholdPx) {
            reset()
            return true
        }
        return false
    }

    fun reset() {
        anchorX = Float.NaN
        anchorY = Float.NaN
        anchorTime = 0L
    }
}

/**
 * 规范 3.3 焦点记忆：记录弹窗打开前最后持有系统焦点的控件 requester，
 * 弹窗关闭后按该 requester 精准还焦，杜绝焦点丢失或重置回左上角。
 */
internal class TvFocusAnchorStore {
    private var lastAnchor: FocusRequester? = null
    private var lastAnchorId: String? = null
    private val anchorsById = mutableMapOf<String, FocusRequester>()
    private var dialogAnchor: FocusRequester? = null
    private var _dialogOpen by mutableStateOf(false)
    val dialogOpen: Boolean get() = _dialogOpen
    /** R78：最近真正持有系统焦点的控件（还焦校验用，避免「请求成功但被抢走」判成成功） */
    var focusedRequester: FocusRequester? = null
        private set

    /**
     * liu 8242315930：覆盖层（Detail/Player/Account 等）打开期间冻结 lastAnchor 更新，
     * 使进入前那张卡片的锚点不被覆盖层内焦点覆盖；返回时由导航层精准还焦。
     * 与 dialogOpen 分离，避免与 DetailScreen/MarkSection 内部弹窗互相抢占。
     * 2.54-17 根因 C：状态化为 Compose State，组合期读取可正确订阅重组，杜绝粘滞吞键。
     */
    private var _overlayOpen by mutableStateOf(false)
    var overlayOpen: Boolean
        get() = _overlayOpen
        set(value) { _overlayOpen = value }

    fun currentAnchor(): FocusRequester? = lastAnchor

    /** R78：进入来源的语义 id（父级菜单项 / 触发控件 id），还焦优先按 id 解析而非坐标 */
    fun currentAnchorId(): String? = lastAnchorId

    fun rememberAnchor(requester: FocusRequester, focusId: String? = null) {
        if (dialogOpen || overlayOpen) return
        lastAnchor = requester
        lastAnchorId = focusId
        if (focusId != null) anchorsById[focusId] = requester
    }

    /** R78：按进入来源 id 解析还焦目标；同一 id 以最新注册 requester 为准，节点重建也不落空 */
    fun resolveAnchor(requester: FocusRequester?, focusId: String?): FocusRequester? =
        focusId?.let { anchorsById[it] } ?: requester

    fun markFocused(requester: FocusRequester) {
        focusedRequester = requester
    }

    fun markUnfocused(requester: FocusRequester) {
        if (focusedRequester === requester) focusedRequester = null
    }

    fun openDialog() {
        if (!_dialogOpen) {
            dialogAnchor = lastAnchor
            _dialogOpen = true
        }
    }

    fun closeDialog(): FocusRequester? {
        val target = dialogAnchor
        dialogAnchor = null
        _dialogOpen = false
        return target
    }

    /** 2.62-10：进入/退出覆盖层时强制复位弹窗态，杜绝 dialogOpen 粘滞吞方向键 */
    fun resetDialog() {
        dialogAnchor = null
        _dialogOpen = false
    }
}

internal val LocalTvFocusAnchor = compositionLocalOf { TvFocusAnchorStore() }

/** 显式焦点链空值兜底：可空 requester 一律降级为 Cancel，避免写入 null */
internal fun FocusRequester?.orCancel(): FocusRequester = this ?: FocusRequester.Cancel

/**
 * 铁律二的点击裁决（纯函数，便于单测）：
 * Pointer 首次左键只迁移唯一焦点；若迁移抛异常（覆盖层/弹窗锁焦、requester 未 attach），
 * 降级直接执行 onClick，杜绝「全局鼠标点死」。返回 true 表示焦点迁移成功，调用方置 pendingFocus。
 */
internal fun handleTvClick(
    pointerMode: Boolean,
    focused: Boolean,
    pendingFocus: Boolean,
    requestFocus: () -> Boolean,
    onClick: () -> Unit,
): Boolean {
    if (pointerMode && !focused && !pendingFocus) {
        val ok = runCatching(requestFocus).getOrDefault(false)
        if (ok) return true
        onClick()
        return false
    }
    runCatching(requestFocus)
    onClick()
    return false
}

/**
 * 铁律二 / 自检 2、3：全端唯一点击规则（全局唯一焦点状态机，无任何控件例外）。
 * - Dpad：方向键只移焦，OK 直接触发当前聚焦项（执行 onClick）；
 * - Pointer（鼠标/空鼠）：首次左键只把唯一焦点迁移到该控件，再次左键才执行 onClick；
 *   所有按钮/胶囊/选项/菜单项/卡片/弹窗内按钮一律同一套两段式（liu 8255248125 撤销 singleClick 例外）；
 * - Hover 绝不调用本方法，因此不会产生双焦点。
 */
@Composable
fun Modifier.clickableTvRequester(
    enabled: Boolean = true,
    // liu 8249117616（2.49-8）：左栏栏目不得成为覆盖层返回锚点，否则账户页返回后焦点环落回「我的」
    rememberAnchor: Boolean = true,
    // 2.62-2：显式焦点链场景由调用方注入统一 requester（与点击态共用同一焦点节点）
    requester: FocusRequester? = null,
    // R78：进入来源语义 id（父级菜单项 / 触发控件），覆盖层返回按 id 还焦不按坐标
    focusId: String? = null,
    onClick: () -> Unit,
): Modifier {
    val fallbackRequester = remember { FocusRequester() }
    val owner = requester ?: fallbackRequester
    val anchorStore = LocalTvFocusAnchor.current
    val pointerMode = LocalTvInputMode.current == TvInputMode.Pointer
    var focused by remember { mutableStateOf(false) }
    // 首次左键移焦成功但重组尚未完成时的即时标记：避免连点第二次仍走「只移焦」分支
    var pendingFocus by remember { mutableStateOf(false) }
    return this
        .focusRequester(owner)
        .onFocusChanged {
            focused = it.isFocused
            if (!it.isFocused) pendingFocus = false
            if (it.isFocused) {
                anchorStore.markFocused(owner)
                if (rememberAnchor) anchorStore.rememberAnchor(owner, focusId)
            } else {
                anchorStore.markUnfocused(owner)
            }
        }
        // 用户原则（2026-12-31 明确，liu 8255248125 定案）：鼠标/空鼠首次左键只把唯一焦点移到该控件，
        // 再次左键才是确认执行；D-Pad 模式 OK 仍是一次确认。全端所有控件同一套规则，禁止按控件分叉。
        // 防「全局点死」：若焦点迁移被弹窗/覆盖层锁住或 requester 未 attach 而失败，降级为单击直接执行。
        .clickable(enabled = enabled) {
            pendingFocus = handleTvClick(
                pointerMode = pointerMode,
                focused = focused,
                pendingFocus = pendingFocus,
                requestFocus = { owner.requestFocus(); true },
                onClick = onClick,
            )
        }
}

/**
 * 根节点仲裁器：方向键/键盘切 Dpad，鼠标有效位移/滚轮切 Pointer。
 * 返回 false 不拦截按键，继续分发给焦点树（规范 3.1 / 3.2）。
 */
fun Modifier.tvInputModeArbitrator(
    onDpad: () -> Unit,
    onPointerMove: (Float, Float) -> Unit,
    onPointerScroll: () -> Unit,
): Modifier = this
    .onPreviewKeyEvent { keyEvent ->
        val native = keyEvent.nativeKeyEvent
        if (native.action == AndroidKeyEvent.ACTION_DOWN && isDpadInputKey(native.keyCode)) onDpad()
        false
    }
    .pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                when (event.type) {
                    PointerEventType.Move -> {
                        val p = event.changes.firstOrNull()?.position
                        if (p != null) onPointerMove(p.x, p.y)
                    }
                    PointerEventType.Scroll -> onPointerScroll()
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
