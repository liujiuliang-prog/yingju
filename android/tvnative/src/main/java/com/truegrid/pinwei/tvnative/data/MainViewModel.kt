package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.truegrid.pinwei.tvnative.platform.AppRoutingRules
import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import com.truegrid.pinwei.tvnative.ui.TvInputMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 首页 UI 状态 */
data class HomeState(
    val loading: Boolean = true,
    val rows: List<ContentRow> = emptyList(),
    val error: String? = null,
)

/** 浏览类栏目（搜索/发现/榜单/库）共用状态 */
data class BrowseState(
    val loading: Boolean = false,
    val works: List<WorkItem> = emptyList(),
    val people: List<PersonHit> = emptyList(),
    val charts: List<ChartEntry> = emptyList(),
    val hotGroups: List<HotGroup> = emptyList(),
    val total: Int = 0,
    val message: String? = null,   // 空态提示，如「榜单数据准备中」
) {
    val isEmpty get() = works.isEmpty() && people.isEmpty() && charts.isEmpty() && hotGroups.isEmpty()
}

/** 扫码登录状态：code 用于生成二维码与轮询 */
data class PairState(
    val loading: Boolean = false,
    val code: String = "",
    val expiresIn: Int = 600,
    val success: Boolean = false,
    val expired: Boolean = false,
    val error: String? = null,
)

/** APP 版本更新状态：info=null 表示未检查/无结果；checking 用于 UI 转圈 */
data class UpdateState(
    val checking: Boolean = false,
    val info: AppUpdateInfo? = null,
    val dismissed: Boolean = false,   // 用户关闭了非强制更新弹窗
)

class MainViewModel : ViewModel() {
    private val _home = MutableStateFlow(HomeState())
    val home: StateFlow<HomeState> = _home

    // ---------- 阶段 C：搜索 / 发现 / 榜单 / 库共用 ----------
    private val _browse = MutableStateFlow(BrowseState())
    val browse: StateFlow<BrowseState> = _browse

    /** BUG-006：详情页已喜欢的影人（name -> role），本地记忆，本轮点击态 */
    private val _likedCrew = MutableStateFlow<Set<String>>(emptySet())
    val likedCrew: StateFlow<Set<String>> = _likedCrew

    // ---------- 阶段 B：账户与登录 ----------
    private var tokenStore: TokenStore? = null
    private var pollJob: Job? = null

    private val _auth = MutableStateFlow(AuthState())
    val auth: StateFlow<AuthState> = _auth

    /** 扫码登录：配对码 + 状态文案。code 为空表示未开始 */
    private val _pair = MutableStateFlow(PairState())
    val pair: StateFlow<PairState> = _pair

    // ---------- APP 版本更新 ----------
    private val _update = MutableStateFlow(UpdateState())
    val update: StateFlow<UpdateState> = _update

    /** 自动检查更新开关（账户设置里切换，持久化） */
    private val _autoCheckUpdate = MutableStateFlow(true)
    val autoCheckUpdate: StateFlow<Boolean> = _autoCheckUpdate

    /** 应用启动：注入 TokenStore 并尝试用本地 token 恢复登录态 */
    fun init(context: Context) {
        val store = TokenStore(context).also { tokenStore = it }
        store.ensureGuestId()
        _autoCheckUpdate.value = store.autoCheckUpdate
        // 自动检查更新（默认开）：启动 1.5s 后错峰检查，避免和首页请求抢带宽
        if (store.autoCheckUpdate) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(1500)
                checkUpdate(auto = true)
            }
        }
        val cached = store.token
        if (cached != null) {
            viewModelScope.launch {
                _auth.value = AuthState(loading = true)
                val user = ApiClient.session(cached)
                if (user != null) {
                    _auth.value = AuthState(user = user, token = cached)
                } else {
                    // token 失效，清本地，回落游客
                    store.clearLogin()
                    _auth.value = AuthState()
                }
            }
        }
    }

    /** 键鼠登录 / 注册成功后统一落库 */
    fun acceptLogin(result: AuthResult) {
        val store = tokenStore ?: return
        if (result.ok && result.token != null && result.user != null) {
            store.saveLogin(result.token!!, result.user!!)
            _auth.value = AuthState(user = result.user, token = result.token)
            stopPairPolling()
        } else {
            _auth.value = _auth.value.copy(error = result.error ?: "操作失败")
        }
    }

    fun clearAuthError() {
        if (_auth.value.error != null) _auth.value = _auth.value.copy(error = null)
    }

    /** 键鼠登录（协程内调用后端） */
    fun login(username: String, password: String) {
        viewModelScope.launch {
            _auth.value = _auth.value.copy(loading = true, error = null)
            acceptLogin(ApiClient.login(username, password, tokenStore?.guestId))
        }
    }

    /** 键鼠注册（协程内调用后端） */
    fun register(
        username: String,
        password: String,
        password2: String,
        email: String,
        securityKey: String,
        securityAnswer: String,
    ) {
        viewModelScope.launch {
            _auth.value = _auth.value.copy(loading = true, error = null)
            acceptLogin(
                ApiClient.register(
                    username = username,
                    password = password,
                    password2 = password2,
                    email = email,
                    securityKey = securityKey,
                    securityAnswer = securityAnswer,
                    anonId = tokenStore?.guestId,
                )
            )
        }
    }

    /** 修改密码：结果用回调回传（null=成功） */
    fun changePassword(oldPw: String, newPw: String, onResult: (String?) -> Unit) {
        viewModelScope.launch {
            val token = _auth.value.token
            if (token == null) {
                onResult("会话无效，请重新登录")
                return@launch
            }
            onResult(ApiClient.changePassword(token, oldPw, newPw))
        }
    }

    fun logout() {
        viewModelScope.launch {
            val token = _auth.value.token
            if (token != null) ApiClient.logout(token)
            tokenStore?.clearLogin()
            _auth.value = AuthState()
        }
    }

    /** 游客态进入：生成配对码并开始轮询等待手机授权 */
    fun startPairLogin() {
        if (_auth.value.isLoggedIn) return
        viewModelScope.launch {
            _pair.value = PairState(loading = true)
            try {
                val info = ApiClient.pairCreate("login")
                if (info.code.isBlank()) {
                    _pair.value = PairState(error = "获取二维码失败，请重试")
                    return@launch
                }
                _pair.value = PairState(code = info.code, expiresIn = info.expiresIn)
                startPolling(info.code)
            } catch (e: Exception) {
                _pair.value = PairState(error = e.message ?: "网络连接失败")
            }
        }
    }

    private fun startPolling(code: String) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            var attempts = 0
            val maxAttempts = 400   // 1.5s * 400 = 10 分钟（与后端 PAIR_TTL 一致）
            while (isActive && attempts < maxAttempts && !_auth.value.isLoggedIn) {
                delay(1500)
                val msgs = ApiClient.pairPoll(code)
                val login = msgs.firstOrNull { it.type == "login" && !it.token.isNullOrBlank() }
                if (login != null) {
                    val store = tokenStore ?: break
                    val user = login.user ?: ApiClient.session(login.token!!)
                    if (user != null) {
                        store.saveLogin(login.token!!, user)
                        _auth.value = AuthState(user = user, token = login.token)
                        _pair.value = PairState(code = code, success = true)
                    }
                    break
                }
                attempts++
            }
            if (!_auth.value.isLoggedIn && !_pair.value.success) {
                _pair.value = _pair.value.copy(expired = true)
            }
        }
    }

    fun stopPairPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    /** 重新生成配对码（过期后重试） */
    fun refreshPairCode() {
        stopPairPolling()
        startPairLogin()
    }

    // ---------- APP 版本更新 ----------

    /**
     * 检查更新。auto=true 时遵守"自动开关 + 6 小时内不重复 + 已忽略版本不重复弹"；
     * 手动点击（auto=false）则无视节流，每次真查。强制更新永远弹。
     */
    fun checkUpdate(auto: Boolean = false) {
        val store = tokenStore ?: return
        if (auto && !store.autoCheckUpdate) return
        val now = System.currentTimeMillis()
        if (auto && now - store.lastUpdateCheckMs < 6 * 60 * 60 * 1000L) return
        viewModelScope.launch {
            _update.value = _update.value.copy(checking = true)
            try {
                val info = ApiClient.appVersion(
                    currentCode = com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE,
                    platform = "tv",
                )
                store.lastUpdateCheckMs = now
                // 非强制 + 用户已忽略该版本 → 不弹
                val suppressed = !info.isForced && info.latestCode == store.ignoredVersionCode
                _update.value = UpdateState(
                    checking = false,
                    info = info.takeIf { it.needUpdate && !suppressed },
                    dismissed = false,
                )
            } catch (e: Exception) {
                _update.value = UpdateState(checking = false)
            }
        }
    }

    /** 关闭非强制更新弹窗：本次会话不再弹，并记录忽略版本（下次不再自动弹） */
    fun dismissUpdate() {
        val info = _update.value.info
        if (info != null && !info.isForced) {
            tokenStore?.ignoredVersionCode = info.latestCode
        }
        _update.value = _update.value.copy(dismissed = true, info = null)
    }

    /** 账户设置里切换自动检查更新 */
    fun setAutoCheckUpdate(enabled: Boolean) {
        tokenStore?.autoCheckUpdate = enabled
        _autoCheckUpdate.value = enabled
        if (enabled) checkUpdate(auto = true)
    }

    // 页面级单一输入模式数据源（所有卡片共享同一判定，杜绝双高亮）——对应方案补充点3
    private val _inputMode = MutableStateFlow(TvInputMode.Dpad)
    val inputMode: StateFlow<TvInputMode> = _inputMode

    // 用户 IP 归属（启动时加载一次，详情/播放共享）：大陆墙内 → 片花用 B站源
    private val _geo = MutableStateFlow(GeoInfo())
    val geo: StateFlow<GeoInfo> = _geo

    // 跨应用唤起规则表：默认内置全量，服务端下发成功则覆盖（设计书 A10 v2.9）
    private val _routingRules = MutableStateFlow(DefaultAppRules.rules)
    val routingRules: StateFlow<AppRoutingRules> = _routingRules

    /** 由根节点仲裁器 / Activity 层 hover 兜底调用；去重避免无谓重组 */
    fun setInputMode(mode: TvInputMode) {
        if (_inputMode.value != mode) _inputMode.value = mode
    }

    fun loadHome() {
        viewModelScope.launch {
            _home.value = HomeState(loading = true)
            // IP 归属 / 唤起规则表 / 首页数据并行加载（失败有兜底，不阻塞海报墙）
            launch { _geo.value = ApiClient.geo() }
            launch { ApiClient.appRoutingRules()?.let { _routingRules.value = it } }
            // 整体看门狗：国产电视 DNS 解析可能卡住（OkHttp connectTimeout 不含 DNS 解析），
            // 30s 仍未出结果则主动落到错误态，杜绝"无限转圈"，用户可点重试。
            try {
                withTimeout(30_000L) {
                    // 首页精选 24 部作为主海报墙；再按 home/grid 的 slot 分一行"近期佳作"
                    val curated = ApiClient.curated()
                    val rows = mutableListOf<ContentRow>()
                    if (curated.isNotEmpty()) {
                        rows += ContentRow("为你精选", curated)
                    }
                    try {
                        val grid = ApiClient.homeGrid()
                        val recent = grid.filter { it.slotKey == "recent" || it.slot?.contains("近期") == true }
                        if (recent.isNotEmpty()) rows += ContentRow("近期佳作", recent.take(24))
                    } catch (_: Exception) {
                        // 第二行失败不影响主海报墙
                    }
                    _home.value = HomeState(loading = false, rows = rows)
                }
            } catch (e: TimeoutCancellationException) {
                _home.value = HomeState(loading = false, error = "连接超时，请检查网络后重试")
            } catch (e: Exception) {
                _home.value = HomeState(loading = false, error = e.message ?: "加载失败")
            }
        }
    }

    // ---------- BUG-006：影人喜欢 ----------

    /** 切换影人喜欢：未登录返回提示；成功更新本地选中态 */
    fun toggleCrewLike(name: String, role: String, onResult: (String?) -> Unit) {
        val token = _auth.value.token
        if (token.isNullOrBlank()) { onResult("请先登录后再评价影人"); return }
        val key = "$role:$name"
        val wasLiked = _likedCrew.value.contains(key)
        viewModelScope.launch {
            val err = ApiClient.likePerson(token, name, role, !wasLiked)
            if (err == null) {
                _likedCrew.value = if (wasLiked) _likedCrew.value - key else _likedCrew.value + key
                onResult(if (wasLiked) "已取消喜欢：$name" else "已记录喜欢：$name")
            } else {
                onResult(err)
            }
        }
    }

    // ---------- 阶段 C：浏览类栏目加载 ----------

    /** 搜索：scope=all/movie/series/variety/anime，或人名（传 personMode=true） */
    fun doSearch(q: String, scope: String = "all") {
        if (q.isBlank()) { _browse.value = BrowseState(message = "请输入搜索词"); return }
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val r = ApiClient.search(q, scope)
                    if (scope == "person") {
                        val people = ApiClient.searchPeople(q)
                        _browse.value = BrowseState(people = people, message = if (people.isEmpty()) "没找到匹配的人名" else null)
                    } else {
                        _browse.value = BrowseState(
                            works = r.works, people = r.people,
                            message = if (r.works.isEmpty() && r.people.isEmpty()) "没有找到「$q」相关作品" else null,
                        )
                    }
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = e.message ?: "搜索失败，请重试")
            }
        }
    }

    /** 发现筛选：filters 为维度条件（scope/type/region/lang/genre/decade/sort 等） */
    fun doFilter(filters: org.json.JSONObject) {
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val r = ApiClient.filterQuery(filters)
                    _browse.value = BrowseState(
                        works = r.items, total = r.total,
                        message = if (r.items.isEmpty()) "没有找到符合条件的作品" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = e.message ?: "筛选失败，请重试")
            }
        }
    }

    /** 榜单：加载榜单元数据 + 热播分组 */
    fun loadCharts() {
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val charts = ApiClient.charts().values.sortedBy { it.title }
                    val hot = ApiClient.hotGroups()
                    _browse.value = BrowseState(
                        charts = charts, hotGroups = hot,
                        message = if (charts.isEmpty() && hot.isEmpty()) "榜单数据准备中" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = "榜单数据准备中")
            }
        }
    }

    /** 加载某个榜单的作品（走 filter/query，按榜单 key 下推） */
    fun loadChartWorks(chartKey: String) {
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val f = org.json.JSONObject().apply { put("chart", chartKey) }
                    val r = ApiClient.filterQuery(f)
                    _browse.value = BrowseState(
                        works = r.items, total = r.total,
                        message = if (r.items.isEmpty()) "榜单数据准备中" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = "榜单数据准备中")
            }
        }
    }

    /** 库：加载用户标记（游客态显示登录引导，由 UI 层判断） */
    fun loadLibrary() {
        val u = _auth.value.user
        if (u == null) { _browse.value = BrowseState(message = "登录后查看你的标记与口味档案"); return }
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val items = ApiClient.marks(u.userId)
                    _browse.value = BrowseState(
                        works = items,
                        message = if (items.isEmpty()) "还没有标记，去发现页挑几部吧" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = e.message ?: "加载失败")
            }
        }
    }

    override fun onCleared() {
        pollJob?.cancel()
        super.onCleared()
    }
}
