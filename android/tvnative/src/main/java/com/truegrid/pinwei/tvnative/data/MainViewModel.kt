package com.truegrid.pinwei.tvnative.data

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.truegrid.pinwei.tvnative.platform.AppRoutingRules
import com.truegrid.pinwei.tvnative.platform.DefaultAppRules
import com.truegrid.pinwei.tvnative.ui.PointerDeadzone
import com.truegrid.pinwei.tvnative.ui.TvInputMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 首页 UI 状态（R24/R22：与手机版同源推荐，四类齐全、同口径换批） */
data class HomeState(
    val loading: Boolean = true,
    val rows: List<ContentRow> = emptyList(),
    val error: String? = null,
    val switchingKey: String = "",    // 正在换批的栏目 key（空=未在换批）
    val recoKind: String = "movie",   // movie / tv / variety / anime，与手机 RECO_KINDS 一致
    val recoBatch: Int = 0,           // 与手机 state.curatedBatch 一致
    val recoSort: String = "match",   // match / hot / rating / year（推荐页排序）
    val bucketCounts: Map<String, Int> = emptyMap(),
)

/** 浏览类栏目（搜索/发现/榜单/库）共用状态 */
data class BrowseState(
    val loading: Boolean = false,
    val works: List<WorkItem> = emptyList(),
    /** 2.62-19：related 相似片独立分组，绝不混入主结果海报墙 */
    val relatedWorks: List<WorkItem> = emptyList(),
    val people: List<PersonHit> = emptyList(),
    val charts: List<ChartEntry> = emptyList(),
    val hotGroups: List<HotGroup> = emptyList(),
    val markedWorks: List<MarkedWork> = emptyList(),   // 库页：作品 + 标记态
    val total: Int = 0,
    val message: String? = null,   // 空态提示，如「榜单数据准备中」
    val failed: Boolean = false,   // R47：请求失败（区别于「真的没数据」），可重试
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
    val failed: Boolean = false,   // R47：请求失败（区别于「真的没数据」），可重试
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

/** APP 版本更新状态：info=null 表示无可用更新；checking 用于 UI 转圈 */
data class UpdateState(
    val checking: Boolean = false,
    val info: AppUpdateInfo? = null,
    val dismissed: Boolean = false,   // 用户关闭了非强制更新弹窗
    val error: String? = null,        // R42：手动检查失败原因（大白话，不静默）
    val checkedOnce: Boolean = false, // 至少完成过一次手动/自动检查
    val upToDate: Boolean = false,    // 最近一次检查结果：已是最新（无需更新）
)

/** R38：扫码登录轮询间隔。首轮立即查询，之后每 800ms 一次（原固定 1.5s 首等导致体感延迟） */
internal const val PAIR_POLL_INTERVAL_MS = 800L

class MainViewModel : ViewModel() {
    private val _home = MutableStateFlow(HomeState())
    val home: StateFlow<HomeState> = _home

    /** 用户口味档案（v2 个性化推荐 + T10 喜欢明星/导演共用），null=游客/未加载 */
    private val _taste = MutableStateFlow<UserTaste?>(null)
    val taste: StateFlow<UserTaste?> = _taste
    private val _likedPeople = MutableStateFlow<Pair<List<String>, List<String>>>(emptyList<String>() to emptyList())
    val likedPeople: StateFlow<Pair<List<String>, List<String>>> = _likedPeople

    /** 2.62-15：画像/标记加载失败的错误文案（非静默；推荐页据此给错误态 + 重试） */
    private val _tasteError = MutableStateFlow<String?>(null)
    val tasteError: StateFlow<String?> = _tasteError

    /** 2.62-8：喜欢影人的真实头像与 id（仅来自后端 photo / 人物搜索，不编造；按姓名索引） */
    data class LikedPersonMeta(val photo: String? = null, val pid: String? = null)
    private val _likedPeopleMeta = MutableStateFlow<Map<String, LikedPersonMeta>>(emptyMap())
    val likedPeopleMeta: StateFlow<Map<String, LikedPersonMeta>> = _likedPeopleMeta

    // ---------- 阶段 C：搜索 / 发现 / 榜单 / 库共用 ----------
    private val _browse = MutableStateFlow(BrowseState())
    val browse: StateFlow<BrowseState> = _browse

    /** R87：库页来源分组跨覆盖层持久化，进详情返回必须回到原分组 */
    private val _libraryTab = MutableStateFlow("like_movie")
    val libraryTab: StateFlow<String> = _libraryTab
    fun selectLibraryTab(key: String) { if (key != _libraryTab.value) _libraryTab.value = key }

    /** R27：我的作品标记（/v1/user/marks/full，key = 作品 itemKey），供详情页双胶囊回显 */
    private val _myMarks = MutableStateFlow<Map<String, MarkedWork>>(emptyMap())
    val myMarks: StateFlow<Map<String, MarkedWork>> = _myMarks

    // 趋势页（二级菜单栏选栏目，独立 flow 避免污染 browse）
    private val _trend = MutableStateFlow(TrendState())
    val trend: StateFlow<TrendState> = _trend

    // 剧集/综艺题材选项（/v1/works/options?channel=，与网页版 genreOptions 同源）
    private val _genreOptions = MutableStateFlow<Map<String, List<FilterSpec.GenreOption>>>(emptyMap())
    val genreOptions: StateFlow<Map<String, List<FilterSpec.GenreOption>>> = _genreOptions

    fun ensureGenreOptions(channel: String) {
        if (skipNetworkForTest) return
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
    /** R89：影人喜欢请求进行中（点击后立即乐观反馈 + 幂等防连按） */
    private val _crewLikeBusy = MutableStateFlow<Set<String>>(emptySet())
    val crewLikeBusy: StateFlow<Set<String>> = _crewLikeBusy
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

    /** 搜索页搜索历史（本地持久化，最多 10 条，最新在前）；热搜由 /v1/hot/search 提供，不再使用静态种子 */
    private val _searchHistory = MutableStateFlow<List<String>>(emptyList())
    val searchHistory: StateFlow<List<String>> = _searchHistory

    /**
     * B4 / R76 热搜请求开关：**只表示「允许发起 /v1/hot/search 请求」，不代表渲染**。
     *
     * 2026-12-25 决策（liu）：热搜开关的真源移到服务端（KV `app:hot_search`），
     * 端上不再用编译期常量决定「开不开」。原因：热搜数据每日自动重建推送，
     * 若开关锁在 APK 里，某天数据污染时无法即时下线，只能等下一版本。
     * 现在改为服务端 `enabled` 字段决定渲染 → **开关秒级生效，且永远不用再出包**。
     *
     * 老版本（v2.42.0 及以前）此值恒为 false → 根本不请求 → 升级平滑，不受影响。
     */
    var hotSearchEnabled: Boolean = true

    data class HotSearchState(
        val ready: Boolean = false,
        val loading: Boolean = false,
        val failed: Boolean = false,
        val message: String? = null,
        val regionLabel: String? = null,
        val sections: List<HotSearchSection> = emptyList(),
        /** 服务端总闸（响应 enabled 字段）：false → 整块不渲染（服务端主动关停） */
        val enabled: Boolean = false,
    )

    private val _hotSearchState = MutableStateFlow(HotSearchState())
    val hotSearchState: StateFlow<HotSearchState> = _hotSearchState

    /**
     * 加载热搜：ready:false 或空组 → 整块不渲染；ready:true 但请求失败 → 红字 + 重试。
     * enabled:false（服务端总闸关停）→ 静默不渲染（不是错误，不显示红字）。
     */
    fun loadHotSearch(force: Boolean = false) {
        if (!hotSearchEnabled) return
        val cur = _hotSearchState.value
        if (!force && (cur.loading || cur.ready)) return
        viewModelScope.launch {
            _hotSearchState.value = cur.copy(loading = true, failed = false, message = null)
            try {
                val data = ApiClient.hotSearch()
                val sections = ApiClient.hotSearchSections(data)
                _hotSearchState.value = HotSearchState(
                    ready = data.ready && sections.isNotEmpty(),
                    enabled = data.enabled,
                    regionLabel = data.regionLabel.ifBlank { null },
                    sections = sections,
                )
            } catch (e: Exception) {
                _hotSearchState.value = HotSearchState(
                    failed = true,
                    message = "热搜加载失败：${e.message ?: "请稍后重试"}",
                )
            }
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

    /** 本机留底账户（切换账号用，Keystore 加密凭据，绝不明文存密码） */
    private val _savedAccounts = MutableStateFlow<List<TokenStore.SavedAccount>>(emptyList())
    val savedAccounts: StateFlow<List<TokenStore.SavedAccount>> = _savedAccounts

    fun setUiLang(code: String?) {
        _uiLangCode.value = code
        tokenStore?.uiLangCode = code
        applyApiLang(code)
        // 2.59-5：界面语言变更后清本机推荐已见记账，配合调用方立即重载
        curatedSeen.clear()
        lastRecoSignature = ""
    }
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
        // 端上 TMDB 直连 Key：只从本地配置/远端下发注入，绝不硬编码（liu #10 8177177934 红线）
        TmdbDirectClient.setApiKey(store.tmdbApiKey)
        tmdbRemoteKeyTried = false
        TasteGraph.load(context)
        store.ensureGuestId()
        _autoCheckUpdate.value = store.autoCheckUpdate
        _searchHistory.value = store.searchHistory
        _uiLangCode.value = store.uiLangCode
        _fontSizeKey.value = store.fontSizeKey
        _themeModeKey.value = store.themeModeKey
        _savedAccounts.value = store.savedAccounts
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
                    runCatching { loadTaste() }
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
            _savedAccounts.value = store.savedAccounts
            cachedPersonLevel = emptyMap()
            _auth.value = AuthState(user = result.user, token = result.token)
            viewModelScope.launch { runCatching { loadTaste() } }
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
        stopPairPolling()
        _pair.value = PairState()
        viewModelScope.launch {
            val token = _auth.value.token
            if (token != null) ApiClient.logout(token)
            tokenStore?.clearLogin()
            cachedPersonLevel = emptyMap()
            _taste.value = null
            _likedPeople.value = emptyList<String>() to emptyList()
            _auth.value = AuthState()
        }
    }

    /** 切换账号：用本机留底的安全凭据静默验票登录另一账号（与「登出」语义分清，绝不明文存密码） */
    fun switchSavedAccount(account: TokenStore.SavedAccount, onResult: (String?) -> Unit) {
        val store = tokenStore ?: return onResult("本地存储不可用")
        viewModelScope.launch {
            _auth.value = AuthState(loading = true)
            val user = ApiClient.session(account.token)
            if (user != null) {
                store.saveLogin(account.token, user)
                _savedAccounts.value = store.savedAccounts
                cachedPersonLevel = emptyMap()
                _auth.value = AuthState(user = user, token = account.token)
                runCatching { loadTaste() }
                onResult(null)
            } else {
                _auth.value = AuthState()
                onResult("该账号凭据已失效，请重新登录")
            }
        }
    }

    fun removeSavedAccount(account: TokenStore.SavedAccount) {
        val store = tokenStore ?: return
        store.savedAccounts = store.savedAccounts.filterNot { it.username == account.username && it.userId == account.userId }
        _savedAccounts.value = store.savedAccounts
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
                val info = createPair("login")
                if (info.code.isBlank()) {
                    _pair.value = PairState(error = "获取二维码失败，请重试")
                    return@launch
                }
                _pair.value = PairState(code = info.code, expiresIn = info.expiresIn)
                startPolling(info.code)
            } catch (e: Exception) {
                // 030 / 2.62-9：登录场景保留登录文案，不裸露英文堆栈
                _pair.value = PairState(error = ApiClient.friendlyLoginError(e))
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
                val info = createPair("input", ownerId = uid)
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
                val msgs = pollPair(code)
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
            val maxAttempts = ((10 * 60 * 1000L) / PAIR_POLL_INTERVAL_MS).toInt()  // ~10 分钟，与 PAIR_TTL 一致
            while (isActive && attempts < maxAttempts && !_auth.value.isLoggedIn) {
                // R38：首轮立即查询，不再固定空等 1.5s；之后按 PAIR_POLL_INTERVAL_MS 轮询
                val msgs = pollPair(code)
                val login = msgs.firstOrNull { it.type == "login" && !it.token.isNullOrBlank() }
                if (login != null) {
                    val token = login.token!!
                    val store = tokenStore
                    if (store == null) {
                        // tokenStore 未就绪：不放弃，等待下一轮再试
                        attempts++
                        delay(PAIR_POLL_INTERVAL_MS)
                        continue
                    }
                    // 登录态立即生效：user 缺失时先用留底/占位资料，后台再用 token 补全（不阻塞 UI）
                    val user = login.user
                        ?: store.savedAccounts.firstOrNull { it.token == token }
                            ?.let { UserProfile(userId = it.userId, username = it.username) }
                        ?: UserProfile(userId = "", username = "品味用户")
                    cachedPersonLevel = emptyMap()
                    _auth.value = AuthState(user = user, token = token)
                    _pair.value = PairState(code = code, success = true)
                    // 落盘涉及 Android Keystore 加解密，放 IO 线程，避免低端盒子卡住主线程导致状态刷新迟滞
                    viewModelScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            store.saveLogin(token, user)
                            store.savedAccounts
                        }
                        _savedAccounts.value = saved
                        if (login.user == null) {
                            val real = fetchSession(token)
                            if (real != null && _auth.value.token == token) {
                                val saved2 = withContext(Dispatchers.IO) {
                                    store.saveLogin(token, real)
                                    store.savedAccounts
                                }
                                _savedAccounts.value = saved2
                                _auth.value = _auth.value.copy(user = real)
                            }
                        }
                    }
                    viewModelScope.launch { runCatching { loadTaste() } }
                    break   // 登录态已确立，停止轮询
                }
                attempts++
                if (isActive && attempts < maxAttempts) delay(PAIR_POLL_INTERVAL_MS)
            }
            if (!_auth.value.isLoggedIn && !_pair.value.success) {
                _pair.value = _pair.value.copy(expired = true)
            }
        }
    }

    /** 离开扫码登录页：取消轮询并清掉旧配对码，避免下次进入残留 success/过期态 */
    fun cancelPairLogin() {
        stopPairPolling()
        _pair.value = PairState()
    }

    private suspend fun createPair(type: String, ownerId: String = ""): PairCodeInfo =
        pairCreateForTest?.invoke(type, ownerId) ?: ApiClient.pairCreate(type, ownerId)

    private suspend fun pollPair(code: String): List<PairMessage> =
        pairPollForTest?.invoke(code) ?: ApiClient.pairPoll(code)

    private suspend fun fetchSession(token: String): UserProfile? =
        sessionForTest?.invoke(token) ?: ApiClient.session(token)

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
        val store = tokenStore
        if (auto && (store == null || !store.autoCheckUpdate)) return
        val now = System.currentTimeMillis()
        if (auto && store != null && now - store.lastUpdateCheckMs < 6 * 60 * 60 * 1000L) return
        if (_update.value.checking) return
        _update.value = _update.value.copy(checking = true, error = null)
        viewModelScope.launch {
            try {
                val info = updateFetchForTest?.invoke(now) ?: ApiClient.appVersion(
                    currentCode = com.truegrid.pinwei.tvnative.BuildConfig.VERSION_CODE,
                    platform = "tv",
                )
                if (!info.fromServer) {
                    // R42：服务端不可达/未部署时不再静默当成"无更新"；手动检查给明确失败反馈
                    _update.value = if (auto) UpdateState(checking = false)
                    else UpdateState(checking = false, error = info.error ?: "更新服务暂不可用，请稍后重试")
                    return@launch
                }
                store?.lastUpdateCheckMs = now
                // 非强制 + 用户已忽略该版本 → 不弹
                val suppressed = !info.isForced && info.latestCode == store?.ignoredVersionCode
                val need = info.needUpdate && !suppressed
                _update.value = UpdateState(
                    checking = false,
                    info = info.takeIf { need },
                    dismissed = false,
                    checkedOnce = true,
                    upToDate = !need,
                )
            } catch (e: Exception) {
                _update.value = if (auto) UpdateState(checking = false)
                else UpdateState(checking = false, error = "检查更新失败：${e.message ?: "请稍后重试"}")
            }
        }
    }

    fun dismissUpdate() {
        val info = _update.value.info
        if (info != null && !info.isForced) {
            tokenStore?.ignoredVersionCode = info.latestCode
        }
        _update.value = _update.value.copy(dismissed = true)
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

    /** 规范 3.2：飞鼠位移防抖，所有输入入口共用同一累计基准 */
    private val pointerDeadzone = PointerDeadzone()

    /** 由 Activity 全局仲裁器 / 根节点仲裁器调用；切入 Dpad 时清 Hover 与微抖累计 */
    fun setInputMode(mode: TvInputMode) {
        if (mode == TvInputMode.Dpad) pointerDeadzone.reset()
        if (_inputMode.value != mode) _inputMode.value = mode
    }

    /** 规范 3.2：仅有效位移才切入 MOUSE_MODE；返回是否真正切换 */
    fun reportPointerMove(x: Float, y: Float, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!pointerDeadzone.onPointerMove(x, y, nowMs)) return false
        setInputMode(TvInputMode.Pointer)
        return true
    }

    /** 与手机版同源的推荐类别（R22：电影/电视剧/综艺/动画四类齐全，可自由来回切换） */
    /** 本机会话内已推荐 id（与手机 state.curatedSeen 同口径，换批时累积、作为 exclude 传入） */
    private val curatedSeen = mutableMapOf<String, MutableList<Int>>()

    /** 2.59-5：最近一次推荐条目签名，用于端上兜底检测「换一批返回同一批」 */
    private var lastRecoSignature: String = ""
    private var switchRepeat = 0

    private fun recoSeenKey(kind: String): String = when (kind) {
        "tv" -> "tv"
        "variety" -> "variety"
        "anime" -> "anime"
        else -> "movie"
    }

    private fun recoExclude(kind: String): List<Int> {
        // R100①：按频道严格隔离 + 仅保留最近 2 批（48 条），不累积 300 条把约束内池子挖空
        val box = when (kind) { "tv" -> "series"; "variety" -> "variety"; "anime" -> "anime"; else -> "movie" }
        val seen = curatedSeen[recoSeenKey(kind)].orEmpty().takeLast(48)
        val marked = _browse.value.markedWorks
            .filter { it.workTypeBucket() == box }
            .mapNotNull { it.work.itemKey.toLongOrNull() }
            .map { kotlin.math.abs(it).toInt() }
        return (seen + marked).distinct().takeLast(48)
    }

    /**
     * R24 内容同源一致：TV 端推荐直接调用与手机版完全相同的后端接口与参数，
     * 端上只做排版渲染，不再另起 filter/query + 端上三级算法，杜绝双端漂移。
     * 相同条件（同为未登录 / 同一类型 / 同一换一批轮次 / 同一 exclude）下条目集合、顺序、数量一致。
     */
    /** 单测/回归专用：关闭真实网络加载，允许注入首页数据（正式运行恒为 false / 不调用） */
    @VisibleForTesting
    internal var skipNetworkForTest: Boolean = false

    /** 单测/回归专用：注入配对与更新请求，离线验证 R38/R42（正式运行恒为 null） */
    @VisibleForTesting
    internal var pairCreateForTest: (suspend (String, String) -> PairCodeInfo)? = null
    @VisibleForTesting
    internal var pairPollForTest: (suspend (String) -> List<PairMessage>)? = null
    @VisibleForTesting
    internal var sessionForTest: (suspend (String) -> UserProfile?)? = null
    @VisibleForTesting
    internal var updateFetchForTest: (suspend (Long) -> AppUpdateInfo)? = null

    /** 单测/回归专用：注入推荐拉取（R47：区分真没数据 / 请求失败） */
    @VisibleForTesting
    internal var curatedForTest: (suspend (kind: String, batch: Int, userId: String, lang: String, exclude: List<Int>) -> ApiClient.CuratedResult)? = null

    @VisibleForTesting
    internal fun seedUpdateForTest(state: UpdateState) { _update.value = state }

    @androidx.annotation.VisibleForTesting
    internal fun seedHomeForTest(state: HomeState) {
        rawHomeRows = state.rows
        _home.value = state
    }

    @androidx.annotation.VisibleForTesting
    internal fun seedRemoteQueryForTest(q: String?) { _remoteQuery.value = q }

    @androidx.annotation.VisibleForTesting
    internal fun seedBrowseForTest(state: BrowseState) { _browse.value = state }

    @androidx.annotation.VisibleForTesting
    internal fun seedTrendForTest(state: TrendState) { _trend.value = state }

    @androidx.annotation.VisibleForTesting
    internal fun seedAuthForTest(state: AuthState) { _auth.value = state }

    @androidx.annotation.VisibleForTesting
    internal fun seedLikedPeopleForTest(actors: List<String>, directors: List<String> = emptyList()) {
        _likedPeople.value = actors to directors
    }

    @androidx.annotation.VisibleForTesting
    internal fun seedHotSearchForTest(state: HotSearchState) { _hotSearchState.value = state }

    @androidx.annotation.VisibleForTesting
    internal fun seedGeoForTest(g: GeoInfo) { _geo.value = g }

    @androidx.annotation.VisibleForTesting
    internal fun seedMarksForTest(items: List<MarkedWork>) {
        _myMarks.value = items.associateBy { it.work.itemKey }
    }

    /** 单测专用：注入标记写入（返回写入后的完整标记列表；null=失败） */
    @androidx.annotation.VisibleForTesting
    internal var markWriterForTest: (suspend (movieId: Long, rating: String?, clearRating: Boolean, watched: Boolean?) -> List<MarkedWork>?)? = null

    /** R99：分频道个性化门槛——某频道无任何偏好信号时统一给该频道空态，不拿通用热榜充数 */
    internal fun hasRecommendPreference(kind: String): Boolean {
        // 2.62-36：综艺/动画为「热门 · 非个性化」公开榜单（生产 /v1/filter/query 有数据），
        // 不得被个人偏好门槛拦成空态；R99 偏好门槛仅对电影/电视剧个性化策展生效。
        if (kind == "variety" || kind == "anime") return true
        if (!_auth.value.isLoggedIn) return true
        val box = when (kind) { "tv" -> "series"; "variety" -> "variety"; "anime" -> "anime"; else -> "movie" }
        val markHit = _myMarks.value.values.any { mw ->
            mw.state in setOf("favorite", "want_watch", "neutral", "not_watch") &&
                mw.workTypeBucket() == box
        }
        // 显式口味画像仅对具备后端策展接口的电影/剧集生效；综艺/动画无策展时不冒充个性化
        val tasteHit = kind in setOf("movie", "tv") && (_taste.value?.hasSignals == true ||
            _likedPeople.value.first.isNotEmpty() || _likedPeople.value.second.isNotEmpty())
        return markHit || tasteHit
    }
    internal fun hasRecommendPreference(): Boolean = hasRecommendPreference(_home.value.recoKind)

    /** 后端策展原始行（未端上重排），供推荐页切换排序时即时重排、无需重拉网络 */
    private var rawHomeRows: List<ContentRow> = emptyList()

    /** 2.62-15：按类别缓存已成功获取的推荐行，切到空类别后切回仍可立即看到 */
    private val recoRowsByKind = mutableMapOf<String, Pair<List<ContentRow>, Map<String, Int>>>()

    /** 2.62-35：推荐批次按类型各自保存，切类型不重置、切回维持原批次原内容；仅「换一批」推进 */
    private val recoBatchByKind = mutableMapOf<String, Int>()

    /** M8：无偏好时清空推荐态，不请求策展 24 部，交由空态引导 */
    internal fun clearHomeForNoPreference() {
        rawHomeRows = emptyList()
        recoRowsByKind.clear()
        recoBatchByKind.clear()
        _tasteError.value = null
        curatedSeen.clear()
        lastRecoSignature = ""
        _home.value = HomeState(loading = false, rows = emptyList())
    }

    /** 2.62-15：画像加载失败后的显式重试入口 */
    fun retryLoadTaste() {
        viewModelScope.launch {
            loadTaste()
            if (hasRecommendPreference()) loadHome()
        }
    }

    fun loadHome() {
        if (skipNetworkForTest) return
        val cur = _home.value
        val kind = cur.recoKind
        val batch = cur.recoBatch
        viewModelScope.launch {
            // R99：分频道偏好门槛（登录态某频道无信号 → 该频道空态，四栏规则一致）
            if (!hasRecommendPreference(kind)) {
                if (_home.value.recoKind == kind) {
                    _home.value = _home.value.copy(loading = false, rows = emptyList(), error = null, switchingKey = "")
                }
                return@launch
            }
            // 2.59-5：保留 switchingKey，让「换批中…」在整次请求期间持续可见
            _home.value = cur.copy(loading = true, error = null)
            // IP 归属 / 唤起规则表并行加载（失败有兜底，不阻塞推荐流）
            launch { _geo.value = ApiClient.geo() }
            launch { ApiClient.appRoutingRules()?.let { _routingRules.value = it } }
            try {
                withTimeout(25_000L) {
                    val uid = if (_auth.value.isLoggedIn) _auth.value.user!!.userId else "guest"
                    val excl = recoExclude(kind)
                    // 2.54-5：按用户 preferred_directions 下推国家/语言硬约束；游客或空偏好仍为 all
                    val taste = _taste.value
                    val regParam = if (_auth.value.isLoggedIn) taste?.regionParam ?: "all" else "all"
                    val langParam = if (_auth.value.isLoggedIn) taste?.langTagsParam ?: "all" else "all"
                    var res = curatedForTest?.invoke(kind, batch, uid, ApiClient.uiLang, excl)
                        ?: ApiClient.curatedRecommend(
                            kind = kind, batch = batch, userId = uid,
                            lang = ApiClient.uiLang, exclude = excl,
                            region = regParam, langTags = langParam,
                        )
                    // 2.61-1：端上二次闸门复检（与后端 _region_group_match 同源，region=null 以 countries 兜底）
                    var gated = RecoGate.filterHardConstraints(res.items, regParam, langParam)
                    var relaxed = false
                    // R100②：闸门只剔除不合约束条目，不足 24 时逐级放宽约束重取，不把整批砍到 0
                    if (curatedForTest == null && gated.size < 24 && (regParam != "all" || langParam != "all")) {
                        val tries = buildList {
                            if (regParam != "all" && langParam != "all") add(regParam to "all")
                            if (regParam != "all") add("all" to langParam)
                            add("all" to "all")
                        }
                        for ((r, l) in tries) {
                            if (gated.size >= 24) break
                            if (r == regParam && l == langParam) continue
                            val retry = ApiClient.curatedRecommend(
                                kind = kind, batch = batch, userId = uid,
                                lang = ApiClient.uiLang, exclude = excl, region = r, langTags = l,
                            )
                            val rg = RecoGate.filterHardConstraints(retry.items, r, l)
                            if (rg.size > gated.size) {
                                res = retry; gated = rg; relaxed = true
                            }
                        }
                    }
                    val uiLangApi = com.truegrid.pinwei.tvnative.ui.UiLang.fromApi(ApiClient.uiLang)
                    val i18n = com.truegrid.pinwei.tvnative.ui.I18n
                    // R98：variety/anime 无后端策展接口，标题如实标「热门」，不冒充「我猜你喜欢」
                    val title = i18n.t(uiLangApi, when (kind) {
                        "tv" -> "guess_series"; "variety" -> "hot_variety_only"
                        "anime" -> "hot_anime_only"; else -> "guess_movie"
                    })
                    val subtitle = buildList<String> {
                        if (kind in setOf("variety", "anime")) add(i18n.t(uiLangApi, "reco_non_personal_sub"))
                        if (relaxed) add(i18n.t(uiLangApi, "reco_relaxed_hint"))
                        if (gated.size < 24) add(i18n.t(uiLangApi, "reco_count_hint").replace("%s", gated.size.toString()))
                    }.joinToString(" · ")
                    val seenKey = recoSeenKey(kind)
                    val list = curatedSeen.getOrPut(seenKey) { mutableListOf() }
                    list.addAll(gated.mapNotNull { it.itemKey.toLongOrNull() }.map { kotlin.math.abs(it).toInt() })
                    while (list.size > 200) list.removeAt(0)
                    val rows = if (gated.isNotEmpty()) {
                        listOf(ContentRow(title = title, subtitle = subtitle, items = gated, key = "reco_$kind", offset = batch))
                    } else emptyList()
                    recoRowsByKind[kind] = rows to res.bucketCounts
                    recoBatchByKind[kind] = batch
                    // 2.69.0：切类别竞态——旧类别的迟到响应只写入缓存，绝不覆盖当前已切换的类别界面
                    if (_home.value.recoKind != kind) return@withTimeout
                    rawHomeRows = rows
                    val sort = _home.value.recoSort
                    // 2.59-5：换一批若命中缓存/相同 exclude 导致返回同一批，端上自动再推进一次 batch，
                    // 确保用户每次「换一批」都确有不同条目（最多补拉 2 次，避免死循环）
                    val sig = rows.firstOrNull()?.items?.joinToString(",") { it.itemKey } ?: ""
                    val isSwitching = _home.value.switchingKey.isNotBlank()
                    if (isSwitching && sig.isNotEmpty() && sig == lastRecoSignature && switchRepeat < 2) {
                        switchRepeat++
                        _home.value = _home.value.copy(recoBatch = batch + 1)
                        loadHome()
                        return@withTimeout
                    }
                    lastRecoSignature = sig
                    switchRepeat = 0
                    _home.value = HomeState(
                        loading = false, rows = sortRecoRows(rows, sort), recoKind = kind,
                        recoBatch = batch, recoSort = sort, bucketCounts = res.bucketCounts,
                        switchingKey = "",
                    )
                }
            } catch (e: TimeoutCancellationException) {
                switchRepeat = 0
                val now = _home.value
                if (now.recoKind == kind) {
                    // 2.69.0：失败必须进入可见错误态，清掉旧类别/旧批次 rows，避免错误被内容分支吞掉
                    _home.value = now.copy(loading = false, error = "连接超时，请检查网络后重试", rows = emptyList(), switchingKey = "")
                }
            } catch (e: Exception) {
                // R47：请求失败走错误态（含重试），不再与「暂无推荐内容」混淆
                switchRepeat = 0
                val now = _home.value
                if (now.recoKind == kind) {
                    _home.value = now.copy(loading = false, error = "推荐加载失败：${e.message ?: "请稍后重试"}", rows = emptyList(), switchingKey = "")
                }
            }
        }
    }

    /** 2.62-35：切换推荐类别（电影/电视剧/综艺/动画），按类型回填各自保存的批次与缓存，不重置批次 */
    fun selectRecoKind(kind: String) {
        if (kind !in RECO_KINDS.map { it.first }) return
        val cur = _home.value
        if (cur.recoKind == kind) return
        // 2.69.0：切换类别只展示该类别自身缓存；无缓存时 rows 置空走加载态，
        // 绝不再拿旧类别 rows 冒充新类别（曾导致「点电影却显示电视剧」且失败态被吞）
        val cached = recoRowsByKind[kind]
        _home.value = cur.copy(
            recoKind = kind,
            recoBatch = recoBatchByKind[kind] ?: 0,
            loading = true,
            error = null,
            rows = sortRecoRows(cached?.first ?: emptyList(), cur.recoSort),
            bucketCounts = cached?.second ?: emptyMap(),
            switchingKey = "",
        )
        loadHome()
    }

    /** 推荐页排序：匹配度 / 热度 / 评分 / 新旧；端上即时重排，不重拉网络 */
    fun selectRecoSort(sort: String) {
        if (sort !in RECO_SORTS.map { it.first }) return
        val cur = _home.value
        if (cur.recoSort == sort) return
        _home.value = cur.copy(recoSort = sort, rows = sortRecoRows(rawHomeRows, sort))
    }

    internal fun sortRecoRows(rows: List<ContentRow>, sort: String): List<ContentRow> =
        rows.map { it.copy(items = sortRecoItems(it.items, sort)) }

    /** 稳定排序：同分项保持后端原序；match 暂沿用后端策展顺序（匹配算法优化留下一版） */
    internal fun sortRecoItems(items: List<WorkItem>, sort: String): List<WorkItem> = when (sort) {
        "hot" -> items.sortedByDescending { it.voteCount ?: 0 }
        "rating" -> items.sortedByDescending { it.douban ?: it.voteAvg ?: 0.0 }
        "year" -> items.sortedByDescending { it.year ?: 0 }
        else -> items
    }

    /** 换一批：batch_seed 递进，与手机端 state.curatedBatch 同口径；给出明确「换批中…」反馈 */
    fun nextRecoBatch() {
        val cur = _home.value
        if (cur.loading) return
        switchRepeat = 0
        val nextBatch = cur.recoBatch + 1
        recoBatchByKind[cur.recoKind] = nextBatch
        _home.value = cur.copy(recoBatch = nextBatch, error = null, switchingKey = "reco")
        loadHome()
    }

    /**
     * 2.59-5：偏好 / 账号 / 画像变更后清空本机 curatedSeen 与 recoExclude 记账，
     * 立即重载推荐，避免旧 exclude 把约束内候选池越攒越窄。
     */
    private fun resetRecoSeenAndReload() {
        if (skipNetworkForTest) return
        curatedSeen.clear()
        lastRecoSignature = ""
        switchRepeat = 0
        recoBatchByKind[_home.value.recoKind] = 0
        _home.value = _home.value.copy(recoBatch = 0, loading = false, error = null, switchingKey = "")
        loadHome()
    }

    /** 兼容原「换一批」入口 */
    fun switchRow(key: String) = nextRecoBatch()


    /** 加载用户显式画像 + 标记闸门 + 喜欢影人名单（T10 同源） */
    private suspend fun loadTaste(): UserTaste {
        if (skipNetworkForTest) return UserTaste()
        val token = _auth.value.token
        val uid = _auth.value.user?.userId
        if (token == null || uid == null) {
            val hadPref = _taste.value != null || _myMarks.value.isNotEmpty()
            _taste.value = null
            _likedPeople.value = emptyList<String>() to emptyList()
            _myMarks.value = emptyMap()
            // 2.59-5：退出登录后偏好清空，立即清记账重载游客推荐
            if (hadPref) resetRecoSeenAndReload()
            return UserTaste()
        }
        try {
        val marks = ApiClient.marksFull(token, uid)
        val marksMap = marks.associateBy { it.work.itemKey }
        val profile = ApiClient.tasteProfile(token)
        val up = ApiClient.userProfile(token)
        val taste = UserTaste.build(profile, up, marks)
        val metaMap = mutableMapOf<String, LikedPersonMeta>()
        fun names(key: String): List<String> {
            val arr = profile?.optJSONObject("spoken_likes")?.optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val n = o.optString("name").ifBlank { o.optString("id") }.takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                // 2.62-8：后端补齐 {name,photo,id} 时直接消费真实头像与 id；id 等于 name 时不当 pid
                val photo = o.optString("photo").ifBlank { o.optString("image") }.ifBlank { null }
                val rawPid = (o.opt("id") as? Number)?.toString()
                    ?: o.optString("id").ifBlank { o.optString("person_id") }.ifBlank { o.optString("tmdb_id") }
                val pid = rawPid.takeUnless { it.isNullOrBlank() || it.equals(n, ignoreCase = true) }
                if (photo != null || pid != null) {
                    val prev = metaMap[n]
                    metaMap[n] = LikedPersonMeta(photo ?: prev?.photo, pid ?: prev?.pid)
                }
                n
            }
        }
        val liked = names("actors") to names("directors")
        _likedPeopleMeta.value = metaMap
        // 2.62-8：画像未带 photo 时，异步用真实人物搜索按姓名精确匹配补头像/id；失败静默降级首字占位
        val missingPhotos = (liked.first + liked.second).distinct().filter { metaMap[it]?.photo.isNullOrBlank() }
        if (missingPhotos.isNotEmpty()) {
            viewModelScope.launch {
                val resolved = ApiClient.resolveLikedPersonMetas(missingPhotos)
                if (resolved.isNotEmpty()) _likedPeopleMeta.value = _likedPeopleMeta.value + resolved
            }
        }
        // 2.59-5：画像 / 标记 / 喜欢影人发生变化时，清 curatedSeen 与 recoExclude 立即重载
        val changed = _taste.value != taste || _myMarks.value != marksMap || _likedPeople.value != liked
        // R27：详情页评价/观看胶囊回显数据源（与库页同源）
        _myMarks.value = marksMap
        _taste.value = taste
        _likedPeople.value = liked
        _tasteError.value = null
        if (changed) resetRecoSeenAndReload()
        return taste
        } catch (e: Exception) {
            // 2.62-15：不得静默吞掉；记录错误供推荐页显示「加载失败 + 重试」，并保留已有推荐
            _tasteError.value = ApiClient.friendlyError(e)
            return _taste.value ?: UserTaste()
        }
    }

    private var cachedPersonLevel: Map<String, Int> = emptyMap()

    /** 喜欢演员/导演及其平替的真实作品映射（1 级 / 3 级），最多 14 人，单人 2.5s 超时 */
    private suspend fun personLevel(taste: UserTaste): Map<String, Int> {
        if (!taste.hasSignals) return emptyMap()
        if (cachedPersonLevel.isNotEmpty()) return cachedPersonLevel
        val out = mutableMapOf<String, Int>()
        val subs = TasteGraph.substituteActors(taste.likedActors, 6)
        val targets = ((taste.likedActors.take(8) + taste.likedDirectors.take(8)).map { it to 1 }) +
            subs.map { it to 3 }
        targets.distinctBy { it.first }.take(14).forEach { (name, level) ->
            val pid = TasteGraph.personId(name) ?: return@forEach
            val d = runCatching { withTimeout(2_500L) { ApiClient.personDetail(pid) } }.getOrNull() ?: return@forEach
            (d.movies + d.series + d.variety).forEach { w ->
                listOf(w.itemKey, w.title).forEach { k ->
                    if (k.isNotBlank() && level < (out[k] ?: 9)) out[k] = level
                }
            }
        }
        cachedPersonLevel = out
        return out
    }

    // ---------- BUG-006：影人喜欢 ----------

    /** 切换影人喜欢：未登录返回提示；成功更新本地选中态 */
    fun toggleCrewLike(name: String, role: String, onResult: (String?) -> Unit) {
        val token = _auth.value.token
        if (token.isNullOrBlank()) { onResult("请先登录后再评价影人"); return }
        val key = "$role:$name"
        // R89：立即置忙碌并乐观标记，重复点击直接吞掉（幂等），消除「无反馈 → 连按 → 反向取消」
        if (_crewLikeBusy.value.contains(key)) return
        val wasLiked = _likedCrew.value.contains(key)
        val nextLiked = !wasLiked
        _crewLikeBusy.value = _crewLikeBusy.value + key
        _likedCrew.value = if (nextLiked) _likedCrew.value + key else _likedCrew.value - key
        viewModelScope.launch {
            val err = ApiClient.likePerson(token, name, role, nextLiked)
            _crewLikeBusy.value = _crewLikeBusy.value - key
            if (err == null) {
                cachedPersonLevel = emptyMap()
                runCatching { loadTaste() }   // T10 喜欢明星/导演与首页三级算法同步刷新
                runCatching { loadLibrary() } // R88：影人分组即时回显
                resetRecoSeenAndReload()      // R90：偏好立即计入推荐
                onResult(if (nextLiked) "已记录喜欢：$name" else "已取消喜欢：$name")
            } else {
                _likedCrew.value = if (wasLiked) _likedCrew.value + key else _likedCrew.value - key
                onResult(err)
            }
        }
    }

    /** T11：提交反馈和投诉，自动附带当前登录用户 id（与手机端同源） */
    fun submitFeedback(content: String, contact: String = "", onResult: (String?) -> Unit) {
        if (content.isBlank()) { onResult("请填写反馈内容"); return }
        val uid = _auth.value.user?.userId ?: ""
        viewModelScope.launch {
            val err = ApiClient.submitFeedback(content, uid, contact = contact, page = "tv")
            onResult(err)
        }
    }

    // ---------- 阶段 C：浏览类栏目加载 ----------

    /** 最近一次搜索实际走的通道（direct / fallback），供验收与埋点读取 */
    @Volatile var lastSearchChannel: String = "fallback"
        private set

    /** 单测注入：替代真实 TMDB 直连（返回 null 表示走默认实现） */
    @VisibleForTesting
    internal var directSearchForTest: (suspend (String, String, String, Boolean) -> TmdbDirectClient.Outcome?)? = null

    /** 2.62-19 单测注入：替代 /v1/search 网络调用（返回 null 表示走真实 ApiClient） */
    @VisibleForTesting
    internal var searchApiForTest: (suspend (String, String) -> SearchResult)? = null

    private var tmdbRemoteKeyTried = false

    /**
     * CN 合规门禁（liu #10 8177177934）：只有 geo 明确非大陆才允许端上直连；
     * CN / geo 未返回 / 探测失败一律走 /v1/search（保留服务端 IP 归属判定，不绕过隐藏名单）。
     */
    internal fun tmdbDirectAllowed(): Boolean {
        if (!TmdbDirectClient.isConfigured()) return false
        val g = _geo.value
        g.mainlandOverride?.let { return !it }
        if (g.isMainland) return false
        return !g.country.isNullOrBlank() || !g.region.isNullOrBlank()
    }

    /** 没有本地 key 时，首次搜索尝试拉一次远端配置下发（失败静默，不影响本次搜索） */
    private fun maybeRefreshTmdbRemoteKey() {
        if (tmdbRemoteKeyTried) return
        tmdbRemoteKeyTried = true
        if (skipNetworkForTest || TmdbDirectClient.isConfigured()) return
        viewModelScope.launch {
            val k = TmdbDirectClient.fetchRemoteApiKey()
            if (!k.isNullOrBlank()) {
                tokenStore?.tmdbApiKey = k
                TmdbDirectClient.setApiKey(k)
            }
        }
    }

    /** 2.62-19：主结果严格 exact+title+people，related 独立分组且与主结果去重 */
    private fun searchBrowseState(
        q: String,
        primary: List<WorkItem>,
        people: List<PersonHit>,
        related: List<WorkItem> = emptyList(),
    ): BrowseState {
        val works = primary.distinctBy { Pair(it.id, it.extId) }
        val keys = works.map { Pair(it.id, it.extId) }.toSet()
        val relatedOnly = related
            .distinctBy { Pair(it.id, it.extId) }
            .filterNot { Pair(it.id, it.extId) in keys }
        return BrowseState(
            works = works,
            relatedWorks = relatedOnly,
            people = people,
            message = if (works.isEmpty() && people.isEmpty() && relatedOnly.isEmpty()) "没有找到「$q」相关作品" else null,
        )
    }

    /**
     * 搜索：scope=all/movie/series/variety/anime，或人名（传 personMode=true）。
     * 端上直连优先（TmdbDirectClient）→ 超时 / 429 / 无网 / 空结果自动降级回 ApiClient(/v1/search)。
     * 2.62-19：5xx / 超时自动重试最多 2 次（指数退避 300ms→600ms），错误文案统一走 friendlyBrowseError，
     * 绝不裸露 URL / 参数 / 英文堆栈；主结果只收 exact+title(+people)，related 独立分组。
     */
    fun doSearch(q: String, scope: String = "all") {
        if (q.isBlank()) { _browse.value = BrowseState(message = "请输入搜索词"); return }
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            var lastErr: Throwable? = null
            var done = false
            // 0=首次，1/2=重试；仅瞬时故障（5xx / 超时 / IO）进入下一轮，4xx 业务错误不重试
            for (attempt in 0..2) {
                try {
                    val state = withTimeout(20_000L) {
                        maybeRefreshTmdbRemoteKey()
                        val outcome = if (skipNetworkForTest) null else runCatching {
                            val allow = tmdbDirectAllowed()
                            directSearchForTest?.invoke(q, scope, ApiClient.uiLang, allow)
                                ?: TmdbDirectClient.searchOutcome(q, scope, ApiClient.uiLang, allow)
                        }.getOrNull()
                        val direct = outcome?.result
                        lastSearchChannel = outcome?.channel ?: "fallback"
                        when {
                            direct != null -> if (scope == "person") {
                                BrowseState(
                                    people = direct.people,
                                    message = if (direct.people.isEmpty()) "没找到匹配的人名" else null,
                                )
                            } else {
                                searchBrowseState(q, direct.primaryWorks, direct.people, direct.related)
                            }
                            scope == "person" -> {
                                val people = ApiClient.searchPeople(q)
                                BrowseState(people = people, message = if (people.isEmpty()) "没找到匹配的人名" else null)
                            }
                            else -> {
                                val r = searchApiForTest?.invoke(q, scope)
                                    ?: ApiClient.search(q, scope, retryTransient = false)
                                searchBrowseState(q, r.primaryWorks, r.people, r.related)
                            }
                        }
                    }
                    _browse.value = state
                    done = true
                    break
                } catch (e: TimeoutCancellationException) {
                    lastErr = e
                } catch (e: ApiClient.RetryableServerException) {
                    lastErr = e
                } catch (e: java.io.IOException) {
                    lastErr = e
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 4xx / 解析异常等非瞬时故障不重试
                    lastErr = e
                    break
                }
                if (attempt < 2) delay(300L shl attempt) // 指数退避：300ms、600ms
            }
            if (!done) {
                // R52 / 2.62-19：区分「搜索请求失败」与「没有匹配结果」，提供重试入口且文案不露 HTTP/URL
                _browse.value = BrowseState(
                    message = "搜索失败：${ApiClient.friendlyBrowseError(lastErr ?: Exception())}",
                    failed = true,
                )
            }
        }
    }

    /** 发现筛选竞态保护（对齐网页版 state.filterSeq）：只接受最后一次筛选请求的结果 */
    private var filterSeq = 0

    /** 发现筛选：filters 为维度条件（由 FilterSpec.buildDiscoverBody 统一组装） */
    /** H10：动画独立分类——非 anime 频道结果防御剔除动画作品（后端数据侧迁移前的端上兜底） */
    internal fun isAnimeWork(item: WorkItem): Boolean =
        item.workType.equals("anime", ignoreCase = true) ||
            item.genres?.any { it.contains("动画", ignoreCase = true) } == true

    internal fun excludeAnimeWorks(items: List<WorkItem>, total: Int, channel: String): Pair<List<WorkItem>, Int> {
        if (channel.equals("anime", ignoreCase = true)) return items to total
        val filtered = items.filterNot { isAnimeWork(it) }
        return filtered to if (filtered.size == items.size) total else filtered.size
    }

    fun doFilter(filters: org.json.JSONObject) {
        if (skipNetworkForTest) return
        val seq = ++filterSeq
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            // 2.54-4：延长超时（30s→60s/次）并对只读查询自动重试一次；仅两次确实失败才出失败态
            var lastErr: Throwable? = null
            var result: FilterResult? = null
            for (attempt in 0 until 2) {
                try {
                    result = withTimeout(60_000L) { ApiClient.filterQuery(filters) }
                    lastErr = null
                    break
                } catch (e: TimeoutCancellationException) {
                    lastErr = e
                    if (seq != filterSeq) return@launch
                    if (attempt == 0) delay(400)
                } catch (e: ApiClient.ApiException) {
                    // 后端明确 4xx 业务错误（如参数非法/403）不重试
                    lastErr = e
                    break
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    if (seq != filterSeq) return@launch
                    if (attempt == 0) delay(400)
                }
            }
            if (seq != filterSeq) return@launch
            val r = result
            if (r != null) {
                val (rawItems, total) = excludeAnimeWorks(r.items, r.total, filters.optString("channel"))
                // R94③：评分排序与用户可见角标严格同源同序（豆瓣优先 → 缺失才 TMDB），
                // 后端按同池分位 q 排序会出现 9.0 排在 8.6 前的错序
                val items = if (filters.optString("sort") == "rating") {
                    rawItems.sortedByDescending { it.douban?.takeIf { v -> v > 0 } ?: it.voteAvg ?: 0.0 }
                } else rawItems
                _browse.value = BrowseState(
                    works = items, total = total,
                    message = if (items.isEmpty()) "没有找到符合条件的作品" else null,
                )
            } else {
                _browse.value = BrowseState(
                    // H9：中文大白话，绝不裸露英文 Connection closed by peer
                    message = "筛选加载失败：${ApiClient.friendlyBrowseError(lastErr ?: Exception())}",
                    failed = true,
                )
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
                _browse.value = BrowseState(message = "榜单加载失败，请重试", failed = true)
            }
        }
    }

    /**
     * 趋势页（定稿 v2 第三章）：热播与榜单浏览，绝非筛选。
     * - 大类型：电影 / 电视剧 / 综艺 / 动画；国别筛选保留（中文），不含语言维度；
     * - 排序：热播 hot/rating/year，榜单 default/rating/hot/year；
     * - 榜单：电影/电视剧/综艺各有多个榜单并设默认；动画无独立榜单，仅在热播动画提供
     *   「热度/评分/新旧」排序 + 地区筛选（后端对 anime 的 genres/score_min 无效，不提供题材等筛选）。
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
        if (skipNetworkForTest) return
        val baseTab = FilterSpec.TREND_TABS.firstOrNull { it.key == tabKey } ?: FilterSpec.TREND_TABS.first()
        // T2：综艺「国内」= IP 所在国，不再写死「国内口碑综艺榜」
        val tab = if (baseTab.key == "chart_variety") {
            baseTab.copy(picks = FilterSpec.varietyChartPicks(_geo.value.country.orEmpty()))
        } else baseTab
        val effSort = sort.ifBlank { if (tab.kind == "chart") "default" else "hot" }
        val effChart = if (tab.kind == "chart") chartKey.ifBlank { tab.picks.first().first } else ""
        // R23：趋势页标题（热播 tab 名 / 榜单名）按当前界面语言渲染
        val uiLang = com.truegrid.pinwei.tvnative.ui.UiLang.fromApi(ApiClient.uiLang)
        val title = if (tab.kind == "chart") {
            FilterSpec.chartLabel(
                uiLang, effChart,
                tab.picks.firstOrNull { it.first == effChart }?.second ?: tab.label,
            )
        } else FilterSpec.trendTabLabel(uiLang, tab.key, tab.label)
        val seq = ++trendSeq
        viewModelScope.launch {
            _trend.value = TrendState(loading = true, title = title)
            try {
                withTimeout(30_000L) {
                    val reg = FilterSpec.recoRegionParam(region, tab.typeKey)
                    val r = if (tab.kind == "hot") {
                        // v2 第三章：不含语言维度，langTags 固定 all；动画仅热度/评分/新旧 + 地区
                        val sortHot = effSort.takeIf { it in setOf("hot", "rating", "year") } ?: "hot"
                        ApiClient.hotBoard(tab.group, region = reg, langTags = "all",
                            minScore = "0", yearFrom = "0", sort = sortHot)
                    } else if (FilterSpec.isIpFallbackChart(effChart)) {
                        // T2 兜底：该国无现成综艺/剧集榜 → 用 origin_country=IP国 聚合 TMDB 本地作品，按热度/评分排
                        val cc = FilterSpec.ipFallbackCountry(effChart).lowercase()
                        val body = org.json.JSONObject().apply {
                            put("channel", "variety")
                            put("regions", org.json.JSONArray().put(cc))
                            put("sort", effSort.takeIf { it == "rating" } ?: "hot")
                            put("limit", 60)
                        }
                        ApiClient.filterQuery(body)
                    } else {
                        val raw = ApiClient.chartDetail(effChart, sort = effSort)
                        // 电影榜归类保护：只保留 workType == movie
                        val items = if (effChart in FilterSpec.CHART_MOVIE_KEYS) {
                            // H10：电影榜同样排除动画作品
                            raw.items.filter { (it.workType.isNullOrBlank() || it.workType == "movie") && !isAnimeWork(it) }
                        } else raw.items
                        raw.copy(items = items, total = items.size)
                    }
                    if (seq != trendSeq) return@withTimeout
                    _trend.value = TrendState(
                        loading = false,
                        title = title,
                        works = r.items,
                        total = r.total,
                        message = if (r.items.isEmpty()) "暂无内容，可换一个榜单或地区" else null,
                    )
                }
            } catch (e: TimeoutCancellationException) {
                if (seq != trendSeq) return@launch
                _trend.value = TrendState(
                    loading = false, title = title, message = "连接超时，请检查网络后重试", failed = true,
                )
            } catch (e: Exception) {
                if (seq != trendSeq) return@launch
                _trend.value = TrendState(
                    loading = false, title = title, message = "加载失败：${ApiClient.friendlyBrowseError(e)}", failed = true,
                )
            }
        }
    }

    private var trendSeq = 0
    val trendTabs: List<FilterSpec.TrendTab> get() = FilterSpec.TREND_TABS
    /** T2：综艺榜单按 IP 国动态生成，其余沿用静态清单 */
    fun trendPicksFor(tabKey: String): List<Pair<String, String>> =
        if (tabKey == "chart_variety") FilterSpec.varietyChartPicks(_geo.value.country.orEmpty())
        else FilterSpec.TREND_TABS.firstOrNull { it.key == tabKey }?.picks.orEmpty()
    fun trendRegionsFor(typeKey: String): List<Pair<String, String>> =
        listOf("all" to "all") + FilterSpec.regionMatrixFor(typeKey.removePrefix("type_").let {
            if (it == "series" || it == "variety") "series" else "movie"
        })
    val trendRegions: List<Pair<String, String>> get() = listOf("all" to "all") + FilterSpec.REGION_MATRIX_MOVIE
    val trendScores: List<Pair<String, String>> get() = FilterSpec.BOARD_SCORES
    val trendSortsHot: List<Pair<String, String>> get() = FilterSpec.BOARD_SORTS
    val trendSortsChart: List<Pair<String, String>> get() = FilterSpec.CHART_SORTS
    val trendYears: List<Pair<String, String>> get() = FilterSpec.BOARD_YEARS

    /** R27：详情页进入时确保标记已加载（未登录或已加载则跳过，不覆盖浏览/搜索状态） */
    fun ensureMarksLoaded() {
        if (skipNetworkForTest) return
        val token = _auth.value.token
        val uid = _auth.value.user?.userId
        if (token.isNullOrBlank() || uid.isNullOrBlank()) return
        if (_myMarks.value.isNotEmpty()) return
        viewModelScope.launch { runCatching { loadTaste() } }
    }

    /**
     * R27 + liu 8223879346：提交作品标记（评价 / 观看状态两维度独立，互不干扰）。
     * rating: "favorite" / "like" / "so-so" / "dislike"，clearRating=true 取消评价；watched: true / false。
     * 成功即时刷新 myMarks 与库页 markedWorks，并刷新口味画像（推荐随之更新）；未登录回调提示登录。
     */
    fun submitMark(
        work: WorkItem,
        rating: String? = null,
        clearRating: Boolean = false,
        watched: Boolean? = null,
        onResult: (String?) -> Unit = {},
    ) {
        val token = _auth.value.token
        val uid = _auth.value.user?.userId
        if (token.isNullOrBlank() || uid.isNullOrBlank()) { onResult("请先登录后再评价"); return }
        viewModelScope.launch {
            val updated = markWriterForTest?.invoke(work.id, rating, clearRating, watched)
                ?: ApiClient.setMarkFull(token, uid, work.id, rating, clearRating, watched)
            if (updated == null) { onResult("操作失败"); return@launch }
            _myMarks.value = updated.associateBy { it.work.itemKey }
            // 库页同源数据即时对齐（含后端未回传 card 时的兜底由后端保证）
            _browse.value = _browse.value.copy(markedWorks = updated)
            cachedPersonLevel = emptyMap()
            // 先回执关闭弹窗/还焦，口味档案在后台静默刷新（不阻塞交互）
            onResult(null)
            // R90：标记成功后立即清本机会话记账并重载推荐，确保偏好计入结果
            resetRecoSeenAndReload()
            runCatching { loadTaste() }
        }
    }

    /** 口味测试提交后：刷新会话（calibrated 状态）、显式画像、标记与首页推荐 */
    fun refreshAfterTasteQuiz(onResult: (String?) -> Unit) {
        val token = _auth.value.token
        if (token.isNullOrBlank()) { onResult("请先登录后再测试"); return }
        viewModelScope.launch {
            val user = ApiClient.session(token)
            if (user != null) {
                tokenStore?.saveLogin(token, user)
                _auth.value = AuthState(user = user, token = token)
            }
            cachedPersonLevel = emptyMap()
            _tasteError.value = null
            // 2.62-15：session 刷新后强制重载 taste/marks（内部已捕获错误并落 tasteError）
            runCatching { loadTaste() }
            // 2.50-4：口味测试提交会把 spoken_likes 写入 mark；同步刷新库页/详情标记，避免「喜欢未入库」
            // 2.59-5：loadTaste() 已清记账并重载首页，无需再重复拉一次
            runCatching { loadLibrary() }
            onResult(null)
        }
    }

    /** 库：加载用户标记（游客态显示登录引导，由 UI 层判断）。同时刷新 T10 喜欢明星/导演与三级算法画像。 */
    fun loadLibrary() {
        if (skipNetworkForTest) return
        val u = _auth.value.user
        val token = _auth.value.token
        if (u == null || token == null) { _browse.value = BrowseState(message = "登录后查看你的标记与口味档案"); return }
        viewModelScope.launch {
            _browse.value = BrowseState(loading = true)
            try {
                withTimeout(30_000L) {
                    val items = ApiClient.marksFull(token, u.userId)
                    _myMarks.value = items.associateBy { it.work.itemKey }
                    runCatching { loadTaste() }
                    _browse.value = BrowseState(
                        markedWorks = items,
                        message = if (items.isEmpty()) "还没有标记，去筛选页挑几部吧" else null,
                    )
                    // R86：card 缺失导致标题/类型占位时异步回查补齐，不阻塞首屏、不显示编号占位
                    val missing = items.filter { it.work.title == "未知作品" || it.work.workType.isNullOrBlank() }.take(12)
                    if (missing.isNotEmpty()) launch {
                        val patched = items.toMutableList()
                        missing.forEach { mw ->
                            val d = runCatching { ApiClient.detail(kotlin.math.abs(mw.work.id)) }.getOrNull() ?: return@forEach
                            val title = d.optString("title_cn").takeIf { it.isNotBlank() }
                                ?: d.optString("title").takeIf { it.isNotBlank() }
                                ?: d.optString("title_orig").takeIf { it.isNotBlank() }
                            val wt = d.optString("work_type").takeIf { it.isNotBlank() }
                                ?: d.optString("type").takeIf { it.isNotBlank() }
                            if (title != null || wt != null) {
                                val idx = patched.indexOfFirst { it.work.itemKey == mw.work.itemKey }
                                if (idx >= 0) patched[idx] = mw.copy(work = mw.work.copy(
                                    title = title ?: mw.work.title,
                                    workType = wt ?: mw.work.workType,
                                ))
                            }
                        }
                        if (_browse.value.markedWorks.isNotEmpty()) {
                            _browse.value = _browse.value.copy(markedWorks = patched)
                            _myMarks.value = patched.associateBy { it.work.itemKey }
                        }
                    }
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
    companion object {
        /** 与手机版 RECO_KINDS 完全一致的四类推荐 */
        val RECO_KINDS = listOf("movie" to "电影", "tv" to "电视剧", "variety" to "综艺", "anime" to "动画")

        /** 推荐页排序项（值 → i18n key） */
        val RECO_SORTS = listOf(
            "match" to "sort_match",
            "hot" to "sort_hot",
            "rating" to "sort_rating",
            "year" to "sort_year",
        )
        fun recoSortLabelKey(sort: String): String =
            RECO_SORTS.firstOrNull { it.first == sort }?.second ?: "sort_match"

        /** R23：推荐类型胶囊五语词条 key（复用 I18nOptions type_*） */
        fun recoKindLabelKey(kind: String): String = when (kind) {
            "tv" -> "type_series"
            "variety" -> "type_variety"
            "anime" -> "type_anime"
            else -> "type_movie"
        }
    }
}
