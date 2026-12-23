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

/** 首页 UI 状态（设计书 §11.1：主页＝纯推荐流；四栏平铺、各栏独立换批） */
data class HomeState(
    val loading: Boolean = true,
    val rows: List<ContentRow> = emptyList(),
    val error: String? = null,
    val switchingKey: String = "",    // 正在换批的栏目 key（空=未在换批）
)

/** 浏览类栏目（搜索/发现/榜单/库）共用状态 */
data class BrowseState(
    val loading: Boolean = false,
    val works: List<WorkItem> = emptyList(),
    val people: List<PersonHit> = emptyList(),
    val charts: List<ChartEntry> = emptyList(),
    val hotGroups: List<HotGroup> = emptyList(),
    val markedWorks: List<MarkedWork> = emptyList(),   // 库页：作品 + 标记态
    val total: Int = 0,
    val message: String? = null,   // 空态提示，如「榜单数据准备中」
) {
    val isEmpty get() = works.isEmpty() && people.isEmpty() && charts.isEmpty() && hotGroups.isEmpty() && markedWorks.isEmpty()
}

/** 趋势页状态（对齐网页版：热播/榜单可选 + 筛选 + 排序） */
data class TrendState(
    val loading: Boolean = true,
    val title: String = "",
    val works: List<WorkItem> = emptyList(),
    val total: Int = 0,
    val note: String = "",
    val message: String? = null,
)

/** 人物详情加载状态（独立 flow，避免污染浏览类 browse） */
data class PersonDetailState(
    val loading: Boolean = false,
    val detail: PersonDetail? = null,
    val error: String? = null,
)

/** 扫码登录状态：code 用于生成二维码与轮询 */
data class PairState(
    val loading: Boolean = false,
    val code: String = "",
    val expiresIn: Int = 600,
    val success: Boolean = false,
    val expired: Boolean = false,
    val error: String? = null,
    val statusMsg: String = "",   // 远程录入：最近一次同步的搜词提示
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

    // 趋势页（二级菜单栏选栏目，独立 flow 避免污染 browse）
    private val _trend = MutableStateFlow(TrendState())
    val trend: StateFlow<TrendState> = _trend

    // 剧集/综艺题材选项（/v1/works/options?channel=，与网页版 genreOptions 同源）
    private val _genreOptions = MutableStateFlow<Map<String, List<FilterSpec.GenreOption>>>(emptyMap())
    val genreOptions: StateFlow<Map<String, List<FilterSpec.GenreOption>>> = _genreOptions

    fun ensureGenreOptions(channel: String) {
        if (_genreOptions.value.containsKey(channel)) return
        viewModelScope.launch {
            val opts = ApiClient.worksOptions(channel)
            if (opts.isNotEmpty()) _genreOptions.value = _genreOptions.value + (channel to opts)
        }
    }

    // 人物详情（点搜索结果人名进入）
    private val _personDetail = MutableStateFlow(PersonDetailState())
    val personDetail: StateFlow<PersonDetailState> = _personDetail

    /** BUG-006：详情页已喜欢的影人（name -> role），本地记忆，本轮点击态 */
    private val _likedCrew = MutableStateFlow<Set<String>>(emptySet())
    val likedCrew: StateFlow<Set<String>> = _likedCrew

    // ---------- 阶段 B：账户与登录 ----------
    private var tokenStore: TokenStore? = null
    private var pollJob: Job? = null

    private val _auth = MutableStateFlow(AuthState())
    val auth: StateFlow<AuthState> = _auth

    /** 扫码登录 / 远程录入：配对码 + 状态文案。code 为空表示未开始 */
    private val _pair = MutableStateFlow(PairState())
    val pair: StateFlow<PairState> = _pair

    /** 远程录入：手机推来的搜词队列（一次性消费）。SearchScreen 观察后触发 doSearch。 */
    private val _remoteQuery = MutableStateFlow<String?>(null)
    val remoteQuery: StateFlow<String?> = _remoteQuery
    fun consumeRemoteQuery() { _remoteQuery.value = null }

    /**
     * 搜索页三部分之一（FB-044/D3）：搜索历史（本地持久化，最多 10 条，最新在前）。
     * 热搜初始值使用静态种子热榜（冷启动即有，避免空等；后续可接后端聚合真实搜索词）。
     */
    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory
    val hotSearches: List<String> = listOf(
        "科幻", "悬疑", "喜剧", "动作", "爱情", "动画", "纪录片", "经典", "高分", "剧集",
    )

    /** T9 热搜：按电影/剧集/综艺/动画分组的真实热播作品（不编造题材词，缺数据留空） */
    data class HotSearchGroup(val labelKey: String, val items: List<WorkItem>)
    private val _hotSearchGroups = MutableStateFlow<List<HotSearchGroup>>(emptyList())
    val hotSearchGroups: StateFlow<List<HotSearchGroup>> = _hotSearchGroups
    fun loadHotSearches() {
        if (_hotSearchGroups.value.isNotEmpty()) return
        viewModelScope.launch {
            val defs = listOf(
                "hot_movies" to "movie_hot", "hot_series" to "series_hot",
                "hot_variety" to "variety_hot", "hot_anime" to "anime_hot",
            )
            val groups = defs.mapNotNull { (labelKey, group) ->
                runCatching { ApiClient.hotBoard(group, sort = "hot").items.take(4) }
                    .getOrNull()?.takeIf { it.isNotEmpty() }?.let { HotSearchGroup(labelKey, it) }
            }
            _hotSearchGroups.value = groups
        }
    }
    fun addSearchHistory(q: String) {
        val term = q.trim()
        if (term.isBlank()) return
        val next = (listOf(term) + _searchHistory.value.filter { it != term }).take(10)
        _searchHistory.value = next
        tokenStore?.searchHistory = next
    }
    fun clearSearchHistory() {
        _searchHistory.value = emptyList()
        tokenStore?.searchHistory = emptyList()
    }

    private var remoteJob: Job? = null

    // ---------- APP 版本更新 ----------
    private val _update = MutableStateFlow(UpdateState())
    val update: StateFlow<UpdateState> = _update

    /** 自动检查更新开关（账户设置里切换，持久化） */
    private val _autoCheckUpdate = MutableStateFlow(true)
    val autoCheckUpdate: StateFlow<Boolean> = _autoCheckUpdate

    // ---------- 界面偏好（FB-054/056/058：语言/字号/背景色） ----------
    /** 界面语言代码；null=首次缺省取系统语言，非 null=用户强制切换 */
    private val _uiLangCode = MutableStateFlow<String?>(null)
    val uiLangCode: StateFlow<String?> = _uiLangCode
    private val _fontSizeKey = MutableStateFlow("standard")
    val fontSizeKey: StateFlow<String> = _fontSizeKey
    private val _themeModeKey = MutableStateFlow("dark")
    val themeModeKey: StateFlow<String> = _themeModeKey

    fun setUiLang(code: String?) { _uiLangCode.value = code; tokenStore?.uiLangCode = code; applyApiLang(code) }
    fun setFontSize(key: String) { _fontSizeKey.value = key; tokenStore?.fontSizeKey = key }
    fun setThemeMode(key: String) { _themeModeKey.value = key; tokenStore?.themeModeKey = key }

    /** 界面语言 → 后端 lang 参数（zh / zh-Hant / en / ja / ko） */
    private fun applyApiLang(code: String?) {
        ApiClient.uiLang = when (code) {
            "hant" -> "zh-Hant"
            "en" -> "en"
            "ja" -> "ja"
            "ko" -> "ko"
            else -> "zh"
        }
    }

    /** 应用启动：注入 TokenStore 并尝试用本地 token 恢复登录态 */
    fun init(context: Context) {
        val store = TokenStore(context).also { tokenStore = it }
        store.ensureGuestId()
        _autoCheckUpdate.value = store.autoCheckUpdate
        _searchHistory.value = store.searchHistory
        _uiLangCode.value = store.uiLangCode
        _fontSizeKey.value = store.fontSizeKey
        _themeModeKey.value = store.themeModeKey
        applyApiLang(store.uiLangCode)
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

    /**
     * 游客态进入：生成「扫码登录码」并开始轮询等待手机授权。
     * mode=LOGIN。手机扫码后在配对页点「同意登录电视」push token+user。
     */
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
                // 030：网络异常统一中文大白话，不裸露英文堆栈
                _pair.value = PairState(error = ApiClient.friendlyError(e))
            }
        }
    }

    /**
     * v2.16.0 远程录入：已登录态生成「远程录入码」，把 TV 当前账号 user_id 作为
     * owner_id 写入会话；手机扫码后只有同账号才能推搜词。轮询 search 消息 → 触发搜索。
     */
    fun startRemoteInput() {
        val uid = _auth.value.user?.userId
        if (uid.isNullOrBlank()) return
        viewModelScope.launch {
            _pair.value = PairState(loading = true)
            try {
                val info = ApiClient.pairCreate("input", ownerId = uid)
                if (info.code.isBlank()) {
                    _pair.value = PairState(error = "获取二维码失败，请重试")
                    return@launch
                }
                _pair.value = PairState(code = info.code, expiresIn = info.expiresIn)
                startRemotePolling(info.code)
            } catch (e: Exception) {
                // 030：网络异常统一中文大白话，不裸露英文堆栈
                _pair.value = PairState(error = ApiClient.friendlyError(e))
            }
        }
    }

    private fun startRemotePolling(code: String) {
        remoteJob?.cancel()
        remoteJob = viewModelScope.launch {
            var attempts = 0
            val maxAttempts = 400
            var lastStatus = ""
            while (isActive && attempts < maxAttempts && !_pair.value.expired) {
                delay(1200)
                val msgs = ApiClient.pairPoll(code)
                msgs.filter { it.type == "search" && !it.text.isNullOrBlank() }.forEach { m ->
                    _remoteQuery.value = m.text
                    lastStatus = "已同步：${m.text}"
                    _pair.value = _pair.value.copy(statusMsg = lastStatus)
                }
                attempts++
            }
            if (attempts >= maxAttempts) _pair.value = _pair.value.copy(expired = true)
        }
    }

    /**
     * 登录码轮询（加固 v2.16.0）：
     * - 拿到 login 消息后，即便 user 解析失败也绝不直接 break——先尽力用 token 调
     *   session 补用户信息；严格落库成功后才停轮询。修复"手机已同意、TV 没登录"。
     * - 登录成功后 _auth 更新会触发 MainActivity 的自动返回首页逻辑。
     */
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
                    val token = login.token!!
                    val store = tokenStore
                    if (store == null) {
                        // tokenStore 未就绪：不放弃，下一轮再试
                        attempts++
                        continue
                    }
                    // 兜底：user 缺失时用 token 向后端 session 取；仍失败用最小资料，保证能落地
                    val user = login.user
                        ?: ApiClient.session(token)
                        ?: runCatching {
                            com.truegrid.pinwei.tvnative.data.UserProfile(
                                userId = "",
                                username = "品味用户",
                            )
                        }.getOrNull()
                    if (user != null) {
                        store.saveLogin(token, user)
                        _auth.value = AuthState(user = user, token = token)
                        _pair.value = PairState(code = code, success = true)
                        break   // 仅成功落库后才停
                    }
                    // user==null 极端情况：继续轮询，不 break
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
        remoteJob?.cancel()
        remoteJob = null
    }

    /** 重新生成配对码（过期后重试）：按当前 mode 决定重新 login 还是 remote */
    fun refreshPairCode() {
        stopPairPolling()
        if (_auth.value.isLoggedIn) startRemoteInput() else startPairLogin()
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

    /**
     * 首页推荐流（D1 拍板：四栏平铺，电影/电视剧/综艺/动画推荐，各栏独立换一批）。
     * 四行统一走实测可用的 channel+sort 口径，保证名副其实（每栏只出对应类型），
     * 用 offset 游标按栏目各自换批；并发拉取、单行失败静默跳过，绝不空着。
     */
    fun loadHome() {
        viewModelScope.launch {
            _home.value = HomeState(loading = true)
            // IP 归属 / 唤起规则表并行加载（失败有兜底，不阻塞推荐流）
            launch { _geo.value = ApiClient.geo() }
            launch { ApiClient.appRoutingRules()?.let { _routingRules.value = it } }
            try {
                withTimeout(30_000L) {
                    val rows = HOME_ROW_DEFS.mapNotNull { (key, title, channel) ->
                        try {
                            withTimeout(12_000L) {
                                val items = ApiClient.filterQuery(
                                    org.json.JSONObject().apply {
                                        put("channel", channel)
                                        put("sort", "hot")
                                    }
                                ).items
                                if (items.isNotEmpty()) ContentRow(title, items, key = key, offset = 0) else null
                            }
                        } catch (e: Exception) { null }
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

    /** 四栏定义（FB-040 改名 + D1 口径）：key / 显示标题 / 后端 channel */
    private val HOME_ROW_DEFS = listOf(
        Triple("movie", "电影推荐", "movie"),
        Triple("series", "电视剧推荐", "series"),
        Triple("variety", "综艺推荐", "variety"),
        Triple("anime", "动画推荐", "anime"),
    )

    /**
     * 按栏目换一批（FB-039/D1）：只有指定行用 offset 拉下一批，其它行保持不变。
     * 到底后 offset 归零从头再来；单行失败静默回落，不影响其它栏目。
     */
    fun switchRow(key: String) {
        val cur = _home.value
        if (cur.switchingKey.isNotBlank() || cur.loading) return
        val target = cur.rows.firstOrNull { it.key == key } ?: return
        val def = HOME_ROW_DEFS.firstOrNull { it.first == key } ?: return
        viewModelScope.launch {
            _home.value = cur.copy(switchingKey = key)
            var newOffset = target.offset + 24
            try {
                withTimeout(20_000L) {
                    var items = fetchHomeRow(def.third, newOffset)
                    if (items.isEmpty() && newOffset > 0) {
                        newOffset = 0 // 到底重头
                        items = fetchHomeRow(def.third, newOffset)
                    }
                    val updated = if (items.isNotEmpty()) {
                        cur.rows.map {
                            if (it.key == key) it.copy(items = items, offset = newOffset) else it
                        }
                    } else cur.rows
                    _home.value = HomeState(loading = false, rows = updated)
                }
            } catch (e: Exception) {
                _home.value = cur.copy(switchingKey = "")
            }
        }
    }

    private suspend fun fetchHomeRow(channel: String, offset: Int): List<WorkItem> =
        ApiClient.filterQuery(
            org.json.JSONObject().apply {
                put("channel", channel)
                put("sort", "hot")
                put("offset", offset)
                put("limit", 24)
            }
        ).items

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

    /** T11：提交反馈和投诉，自动附带当前登录用户 id（与手机端同源） */
    fun submitFeedback(content: String, onResult: (String?) -> Unit) {
        if (content.isBlank()) { onResult("请填写反馈内容"); return }
        val uid = _auth.value.user?.userId ?: ""
        viewModelScope.launch {
            val err = ApiClient.submitFeedback(content, uid, page = "tv")
            onResult(err)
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

    /** 发现筛选竞态保护（对齐网页版 state.filterSeq）：只接受最后一次筛选请求的结果 */
    private var filterSeq = 0

    /** 发现筛选：filters 为维度条件（由 FilterSpec.buildDiscoverBody 统一组装） */
    fun doFilter(filters: org.json.JSONObject) {
        val seq = ++filterSeq
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val r = ApiClient.filterQuery(filters)
                    if (seq != filterSeq) return@withTimeout
                    _browse.value = BrowseState(
                        works = r.items, total = r.total,
                        message = if (r.items.isEmpty()) "没有找到符合条件的作品" else null,
                    )
                }
            } catch (e: Exception) {
                if (seq != filterSeq) return@launch
                _browse.value = BrowseState(message = e.message ?: "筛选失败，请重试")
            }
        }
    }

    /**
     * 榜单：内置榜单目录（电影/剧集/综艺/动漫各热度+口碑榜）为主，永不空白。
     * 2026-12-22 实测后端 /v1/filter/query 的 chart 参数失效、/v1/hot 只给计数，
     * 故按"客户端先按合理格式实现、数据格式不一致让数据侧对齐"的指示，
     * 直接用内置 BUILTIN_CHARTS 渲染榜单入口；热播分组仅兼容旧格式时追加。
     */
    fun loadCharts() {
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    // 内置榜单目录：分组 + 标题，始终可用
                    val charts = BUILTIN_CHARTS.map { ChartEntry(it.key, it.title, 0, it.group) }
                    // 热播分组：后端旧格式才返回作品数组；新计数格式返回空，不影响榜单
                    val hot = ApiClient.hotGroups()
                    _browse.value = BrowseState(
                        charts = charts, hotGroups = hot,
                        message = null,
                    )
                }
            } catch (e: Exception) {
                // 即使发生异常，内置榜单也不依赖网络，仍要显示
                val charts = BUILTIN_CHARTS.map { ChartEntry(it.key, it.title, 0, it.group) }
                _browse.value = BrowseState(charts = charts, message = null)
            }
        }
    }

    /** 加载某个榜单的作品：按 key 命中内置榜单，走 channel+sort（数据侧修好后切 chart 口径即可） */
    fun loadChartWorks(chartKey: String) {
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val builtin = BUILTIN_CHARTS.firstOrNull { it.key == chartKey }
                    val r = if (builtin != null) {
                        ApiClient.chartWorks(builtin)
                    } else {
                        // 兼容：非内置 key（如未来后端 charts 元数据 key）仍按 chart 下推
                        ApiClient.filterQuery(org.json.JSONObject().apply { put("chart", chartKey) })
                    }
                    _browse.value = BrowseState(
                        works = r.items, total = r.total,
                        message = if (r.items.isEmpty()) "该榜单暂无内容，可换一个榜单看看" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = "榜单加载失败，请重试")
            }
        }
    }

    /**
     * 趋势页按「标签 + 榜单/筛选 + 排序」加载，严格委托 FilterSpec / ApiClient（对齐网页版 loadBoard）：
     * - 热播类：movie_hot / series_hot / variety_hot，可下推时间/地区/语言/评分/排序（hot/rating/year）
     * - 榜单类：电影/电视剧/综艺各自具体榜单，可下推排序（default/rating/hot/year）
     * - 电影榜读取层归类保护：过滤 work_type != movie（动漫/剧集不混进电影榜，对齐网页版 v1.31）
     */
    fun loadTrend(
        tabKey: String,
        region: String = "all",
        langTags: String = "all",
        minScore: String = "0",
        yearFrom: String = "0",
        sort: String = "",
        chartKey: String = "",
    ) {
        val tab = FilterSpec.TREND_TABS.firstOrNull { it.key == tabKey } ?: FilterSpec.TREND_TABS.first()
        val effSort = sort.ifBlank { if (tab.kind == "chart") "default" else "hot" }
        val effChart = if (tab.kind == "chart") chartKey.ifBlank { tab.picks.first().first } else ""
        val title = if (tab.kind == "chart") {
            tab.picks.firstOrNull { it.first == effChart }?.second ?: tab.label
        } else tab.label
        val seq = ++trendSeq
        viewModelScope.launch {
            _trend.value = TrendState(loading = true, title = title)
            try {
                withTimeout(30_000L) {
                    val r = if (tab.kind == "hot") {
                        val reg = FilterSpec.recoRegionParam(region)
                        val lang = FilterSpec.recoLangParam(langTags)
                        ApiClient.hotBoard(tab.group, region = reg, langTags = lang,
                            minScore = minScore, yearFrom = yearFrom, sort = effSort)
                    } else {
                        val raw = ApiClient.chartDetail(effChart, sort = effSort)
                        // 电影榜归类保护：只保留 workType == movie（与网页版 CHART_PICKS 读取层一致）
                        val items = if (effChart in FilterSpec.CHART_MOVIE_KEYS) {
                            raw.items.filter { it.workType.isNullOrBlank() || it.workType == "movie" }
                        } else raw.items
                        raw.copy(items = items, total = items.size)
                    }
                    if (seq != trendSeq) return@withTimeout
                    _trend.value = TrendState(
                        loading = false,
                        title = title,
                        works = r.items,
                        total = r.total,
                        message = if (r.items.isEmpty()) "暂无内容，可换一个榜单或筛选条件" else null,
                    )
                }
            } catch (e: TimeoutCancellationException) {
                if (seq != trendSeq) return@launch
                _trend.value = TrendState(loading = false, title = title, message = "连接超时，请检查网络后重试")
            } catch (e: Exception) {
                if (seq != trendSeq) return@launch
                _trend.value = TrendState(loading = false, title = title, message = e.message ?: "加载失败")
            }
        }
    }

    private var trendSeq = 0
    val trendTabs: List<FilterSpec.TrendTab> get() = FilterSpec.TREND_TABS
    val trendRegions: List<Pair<String, String>> get() = listOf("all" to "all") + FilterSpec.REGION_MATRIX_MOVIE
    val trendLangs: List<Pair<String, String>> get() = listOf("all" to "all_lang") + FilterSpec.LANG_OPTS
    val trendScores: List<Pair<String, String>> get() = FilterSpec.BOARD_SCORES
    val trendSortsHot: List<Pair<String, String>> get() = FilterSpec.BOARD_SORTS
    val trendSortsChart: List<Pair<String, String>> get() = FilterSpec.CHART_SORTS
    val trendYears: List<Pair<String, String>> get() = FilterSpec.BOARD_YEARS

    /** 库：加载用户标记（游客态显示登录引导，由 UI 层判断）。用 marksFull 一次拿作品+三态。 */
    fun loadLibrary() {
        val u = _auth.value.user
        val token = _auth.value.token
        if (u == null || token == null) { _browse.value = BrowseState(message = "登录后查看你的标记与口味档案"); return }
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val items = ApiClient.marksFull(token, u.userId)
                    _browse.value = BrowseState(
                        markedWorks = items,
                        message = if (items.isEmpty()) "还没有标记，去发现页挑几部吧" else null,
                    )
                }
            } catch (e: Exception) {
                _browse.value = BrowseState(message = e.message ?: "加载失败")
            }
        }
    }

    /** 人物详情：点搜索结果人名进入。 */
    fun loadPerson(id: String) {
        viewModelScope.launch {
            _personDetail.value = PersonDetailState(loading = true)
            try {
                withTimeout(30_000L) {
                    val d = ApiClient.personDetail(id)
                    _personDetail.value = if (d.hasContent) {
                        PersonDetailState(detail = d)
                    } else {
                        PersonDetailState(error = "人物信息暂不可用")
                    }
                }
            } catch (e: Exception) {
                _personDetail.value = PersonDetailState(error = e.message ?: "加载失败")
            }
        }
    }

    override fun onCleared() {
        pollJob?.cancel()
        remoteJob?.cancel()
        super.onCleared()
    }
}
