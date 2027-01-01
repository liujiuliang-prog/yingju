package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.truegrid.pinwei.tvnative.data.ApiClient
import com.truegrid.pinwei.tvnative.data.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * TV 端口味测试（liu 8246465661 / 2.48-12 六步拍板规格重做）。
 *
 * 顺序：① 性别 → ② 年龄段 → ③ 喜欢的题材 → ④ 产地（国别/地区） →
 *       ⑤ 输入喜欢的电影、电视剧、演员、导演 → ⑥ 猜片与偏好评价。
 * - 所有选项来自后端 /v1/taste/options（genders / age_bands / genres / countries），
 *   候选与画像提交均走后端真实接口；原始自由文本不入画像。
 * - 已 calibrated=1 重测：回填性别 / 年龄段 / 题材 / 产地，直接从 ③ 题材开始，
 *   不必重填；返回可回看修改。
 * - 搜索归一化：NFKC 全角转半角 + 连续空白折叠 + 去首尾；支持逗号 / 顿号分隔批量搜索；
 *   结果严格按 kind 过滤分组（电影 / 电视剧 / 影人），影人按主身份自动归类。
 * - 电视剧 id 统一用 TMDB tv 正 id 进 spoken_likes.series，后端落 mark 时用 -tmdb_id。
 * - 猜片页与详情页共享同一评价语义（[GuessMarkChips] 复用 FourWayRating 四态）：
 *   偏好写 mark.state，看过写 user_watched；「跳过 / 没看过」= unknown 不写 mark；
 *   选中即确认（遥控器方向键移入即提交、鼠标单击即提交），取消二段式。
 */
@Composable
fun TasteQuizScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val lang = LocalUiLang.current
    val auth by vm.auth.collectAsState()
    val myMarks by vm.myMarks.collectAsState()
    val token = auth.token.orEmpty()
    val isRetake = auth.user?.calibrated == true
    // 1 性别 / 2 年龄 / 3 题材 / 4 产地 / 5 输入 / 6 猜片
    var step by remember { mutableIntStateOf(if (isRetake) 3 else 1) }
    var gender by remember { mutableStateOf("") }
    var ageBand by remember { mutableStateOf<String?>(null) }
    var genderOptions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var ageOptions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var genreOptions by remember { mutableStateOf<List<Pair<Int, String>>>(emptyList()) }
    var countryOptions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var genrePick by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    var countryPick by remember { mutableStateOf<Set<String>>(emptySet()) }
    val spokenMovies = remember { mutableStateListOf<Pair<Int, String>>() }
    val spokenSeries = remember { mutableStateListOf<Pair<Int, String>>() }
    val spokenActors = remember { mutableStateListOf<Pair<String, String>>() }
    val spokenDirectors = remember { mutableStateListOf<Pair<String, String>>() }
    val feedback = remember { mutableStateListOf<JSONObject>() }
    var candidates by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    /** 2.59-4：候选加载失败的错误文案（区别于「真的没有候选」），供 6/6 显式重试 */
    var candError by remember { mutableStateOf<String?>(null) }
    var candIdx by remember { mutableIntStateOf(0) }
    var inputTab by remember { mutableStateOf("movie") }   // movie / tv / actor / director
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val backReq = remember { FocusRequester() }
    val inputReq = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(false) }
    // 局部函数运行在协程/回调上下文中，文案先在 composable 作用域解析
    val labelLoading = t("loading")
    val labelNoContent = t("no_content")
    val labelSubmitting = t("submitting")
    val labelErrOpFailed = t("err_operation_failed")
    val labelTasteSaved = t("taste_saved")
    val labelTasteStepAge = t("taste_step_age")
    val labelSearchEmpty = t("taste_search_empty")
    val labelLoginHint = t("mark_login_hint")
    val labelRetry = t("retry")

    /** 2.62-11：已标记（四态 + 看过）与自填喜欢影片合并进 excluded_ids，候选不得含已标记作品 */
    fun excludedIds(): List<Int> {
        val out = LinkedHashSet<Int>()
        myMarks.values.forEach { m ->
            val id = m.work.id
            if (id > 0 && id <= Int.MAX_VALUE) out.add(id.toInt())
        }
        spokenMovies.forEach { out.add(it.first) }
        return out.toList()
    }

    fun body(): JSONObject = JSONObject().apply {
        put("token", token)
        put("profile_version", "taste_v1_1")
        put("demographics", JSONObject().apply {
            put("age_band", ageBand.orEmpty())
            put("gender", gender.ifBlank { "undisclosed" })
        })
        put("spoken_likes", JSONObject().apply {
            put("movies", JSONArray(spokenMovies.map { it.first }))
            put("series", JSONArray(spokenSeries.map { it.first }))
            val people = { list: List<Pair<String, String>> ->
                JSONArray(list.map { (id, name) ->
                    JSONObject().put("id", id).put("name", name).put("coverage", "partial")
                })
            }
            put("actors", people(spokenActors))
            put("directors", people(spokenDirectors))
        })
        put("preferred_directions", JSONObject().apply {
            put("genres", JSONArray(genrePick.map { (gid, st) ->
                JSONObject().put("genre_id", gid).put("strength", st)
            }))
            put("countries", JSONArray(countryPick.toList()))
        })
        put("guess_feedback", JSONArray(feedback.toList()))
        // 2.62-11：四态/看过标记 + 自填喜欢影片全部下推排除
        put("excluded_ids", JSONArray(excludedIds()))
        put("session_meta", JSONObject().apply {
            put("target_count", 10)
            put("feedback_count", feedback.size)
            put("unknown_count", feedback.count { it.optString("signal") == "unknown" })
        })
    }

    /**
     * 2.59-4：候选加载必须区分「请求失败」与「真的没候选」。
     * 原实现把 API 失败 / null 静默吞成空列表，导致 6/6 直接落到「提交（0）」的完成页假象，
     * 用户体感就是「缺少猜片环节」。现在失败给大白话错误 + 重试，不落到空态/提交页。
     */
    fun loadCandidates() {
        if (busy) return
        busy = true
        candError = null
        status = labelLoading
        val excluded = excludedIds().toSet()
        scope.launch(Dispatchers.IO) {
            val (d, err) = ApiClient.tasteCandidatesResult(body())
            launch(Dispatchers.Main) {
                busy = false
                if (err != null) {
                    candidates = emptyList()
                    candIdx = 0
                    candError = I18n.localizeMessage(lang, err)
                    status = null
                    return@launch
                }
                val arr = d?.optJSONArray("items")
                // 2.62-11：端上兜底再剔一次，即便后端未排除也不展示已标记作品
                val list = if (arr != null) {
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                        .filter { it.optInt("id") !in excluded }
                } else emptyList()
                candidates = list
                candIdx = 0
                candError = null
                status = if (candidates.isEmpty()) labelNoContent else null
            }
        }
    }

    fun searchKindFor(tab: String): String = when (tab) {
        "movie" -> "movie"
        "tv" -> "tv"
        "actor" -> "actor"
        "director" -> "director"
        else -> "all"
    }

    /** 2.48-4 / 2.48-5：归一化 + 逗号/顿号拆分批量搜索 + 严格按 kind 过滤分组 */
    fun doSearch() {
        val tokens = splitTasteQuery(query)
        if (tokens.isEmpty()) return
        val tab = inputTab
        val kind = searchKindFor(tab)
        searching = true
        status = labelLoading
        scope.launch(Dispatchers.IO) {
            val merged = LinkedHashMap<String, JSONObject>()
            for (tk in tokens.take(4)) {
                val d = ApiClient.tasteSearch(tk, kind, lang.api)
                filterTasteGroups(d, tab).forEach { item ->
                    val key = item.optString("id").ifBlank { item.optString("tmdb_id") }
                    if (key.isNotBlank()) merged.putIfAbsent(key, item)
                }
            }
            launch(Dispatchers.Main) {
                searching = false
                searchResults = merged.values.toList().take(24)
                status = if (searchResults.isEmpty()) labelSearchEmpty else null
            }
        }
    }

    /** 偏好与看过分开：同一候选可分别记录 signal 与 watched，互不覆盖；跳过 = unknown 不写 mark */
    fun recordAnswer(c: JSONObject, signal: String? = null, watched: Boolean? = null) {
        val mid = c.optInt("id")
        if (mid <= 0) return
        val idx = feedback.indexOfFirst { it.optInt("movie_id") == mid }
        val o = if (idx >= 0) feedback[idx] else JSONObject().apply {
            put("movie_id", mid)
            put("slot_type", c.optString("slot_type", "discovery"))
            put("in_list", c.optBoolean("in_list"))
            put("outside_trigger", c.optString("outside_trigger", ""))
            put("signal", "unknown")
            put("title", c.optString("title", ""))
        }
        if (signal != null) o.put("signal", signal)
        if (watched != null) o.put("watched", watched)
        if (idx < 0) feedback.add(o) else {
            feedback.removeAt(idx)
            feedback.add(idx, o)
        }
    }

    fun advance() {
        val c = candidates.getOrNull(candIdx)
        if (c != null && feedback.none { it.optInt("movie_id") == c.optInt("id") }) {
            recordAnswer(c, signal = "unknown")
        }
        candIdx += 1
    }

    fun submit() {
        if (busy) return
        // 2.50-4：守卫不再静默拦截；缺年龄段时明确提示并回退补填，避免「点了提交没反应/喜欢未入库」
        if (ageBand == null) {
            status = labelTasteStepAge
            step = 2
            return
        }
        val c = candidates.getOrNull(candIdx)
        if (c != null && feedback.none { it.optInt("movie_id") == c.optInt("id") }) {
            recordAnswer(c, signal = "unknown")
        }
        busy = true
        status = labelSubmitting
        scope.launch(Dispatchers.IO) {
            val err = runCatching {
                val d = ApiClient.submitTasteProfile(body())
                if (!d.optBoolean("ok")) d.optString("error").ifBlank { labelErrOpFailed } else null
            }.getOrElse { ApiClient.friendlyError(it) }
            launch(Dispatchers.Main) {
                busy = false
                if (err == null) {
                    saved = true
                    status = labelTasteSaved
                    vm.refreshAfterTasteQuiz { }
                } else {
                    status = I18n.localizeMessage(lang, err)
                }
            }
        }
    }

    fun clearSearch() {
        query = ""
        searchResults = emptyList()
    }

    fun goPrevStep() {
        if (step <= 1) return
        if (step == 6) {
            // 回输入步骤时清掉上次搜索结果，避免残留
            clearSearch()
        }
        step -= 1
        status = null
    }

    // 2.62-11：进入 6/6 与登录态/token 变化时自动重拉候选（避免沿用登录前旧列表）
    LaunchedEffect(step, token) {
        if (step == 6) loadCandidates()
    }

    LaunchedEffect(Unit) {
        // 2.59-3：重测直接从 3/6 进入时，首焦由 TasteOptionGrid 锚定首个题材选项，
        // 此处不再抢焦到顶栏返回，避免与 3/6 唯一焦点竞争
        if (step != 3) anchorFocus(backReq, isFocused = { backFocused })
        scope.launch(Dispatchers.IO) {
            val d = ApiClient.tasteOptions()
            val prof = if (token.isNotBlank()) ApiClient.tasteProfile(token) else null
            launch(Dispatchers.Main) {
                genderOptions = parseTasteOptions(d?.optJSONArray("genders"))
                ageOptions = parseTasteOptions(d?.optJSONArray("age_bands"))
                genreOptions = parseGenreOptions(d?.optJSONArray("genres"))
                countryOptions = parseTasteOptions(d?.optJSONArray("countries"))
                if (prof != null) applyTasteProfile(prof) { g, a, gp, cp ->
                    if (!g.isNullOrBlank()) {
                        if (gender.isBlank()) gender = g
                    }
                    if (ageBand == null && !a.isNullOrBlank()) ageBand = a
                    if (genrePick.isEmpty() && gp.isNotEmpty()) genrePick = gp
                    if (countryPick.isEmpty() && cp.isNotEmpty()) countryPick = cp
                }
                // 重测但画像缺年龄段（历史数据不完整）：回到第 1 步补填，避免提交被拒
                if (isRetake && ageBand == null) step = 1
            }
        }
    }

    // 子步骤先用返回键回退；第 1 步交还 MainActivity 全局返回键退出测试
    BackHandler(enabled = step > 1 && !saved) {
        goPrevStep()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TasteButton(
                    t("back"),
                    onClick = {
                        // 2.54-13：完成态（saved=true）任何返回入口都一次退出，不再回退子步骤
                        if (step > 1 && !saved) goPrevStep() else onBack()
                    },
                    focusRequester = backReq,
                    onFocusChanged = { backFocused = it },
                )
                Spacer(Modifier.width(20.dp))
                Text(t("taste_quiz_title"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(20.dp))
                Text(t("taste_quiz_guide"), color = TvSpec.Dim, fontSize = fs(16f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (isRetake && step <= 3) {
                Text(t("taste_retake_hint"), color = TvSpec.Dim, fontSize = fs(16f))
            }

            when (step) {
                1 -> GenderStep(
                    options = genderOptions,
                    selected = gender,
                    onPick = { gender = it },
                    onNext = { if (gender.isNotBlank()) { step = 2; status = null } else status = labelTasteStepAge },
                )
                2 -> AgeStep(
                    options = ageOptions,
                    selected = ageBand,
                    onPick = { ageBand = it },
                    onNext = { if (ageBand != null) { step = 3; status = null } else status = labelTasteStepAge },
                )
                3 -> GenreStep(
                    options = genreOptions,
                    pick = genrePick,
                    onCycle = { gid ->
                        val cur = genrePick[gid]
                        genrePick = when (cur) {
                            null -> genrePick + (gid to "love")
                            "love" -> genrePick + (gid to "dislike")
                            else -> genrePick - gid
                        }
                    },
                    onNext = {
                        clearSearch()
                        step = 4
                        status = null
                    },
                )
                4 -> CountryStep(
                    options = countryOptions,
                    picked = countryPick,
                    onToggle = { code ->
                        countryPick = if (code in countryPick) countryPick - code else countryPick + code
                    },
                    onNext = {
                        clearSearch()
                        step = 5
                        status = null
                    },
                )
                5 -> InputStep(
                    tab = inputTab,
                    onTab = { t0 ->
                        if (inputTab != t0) {
                            inputTab = t0
                            clearSearch()
                            status = null
                        }
                    },
                    query = query,
                    onQuery = { query = it },
                    onSearch = { doSearch() },
                    results = searchResults,
                    searching = searching,
                    movies = spokenMovies.toList(),
                    series = spokenSeries.toList(),
                    actors = spokenActors.toList(),
                    directors = spokenDirectors.toList(),
                    inputRequester = inputReq,
                    // 2.49-2/4：四类均支持多选；添加/取消后清空输入框与结果，并把焦点送回输入框，便于连续搜下一部
                    onToggleMedia = { item ->
                        val isTv = inputTab == "tv"
                        val id = kotlin.math.abs(item.optInt("tmdb_id").takeIf { it > 0 } ?: item.optInt("id"))
                        val name = item.optString("name").ifBlank { item.optString("title") }
                        if (id <= 0 || name.isBlank()) return@InputStep
                        val target = if (isTv) spokenSeries else spokenMovies
                        if (target.any { it.first == id }) target.removeAll { it.first == id }
                        else target.add(id to name)
                        clearSearch()
                        status = null
                        scope.launch {
                            kotlinx.coroutines.delay(60)
                            runCatching { inputReq.requestFocus() }
                        }
                    },
                    onTogglePerson = { item ->
                        val id = item.optString("id").ifBlank { item.optString("tmdb_id") }
                        val name = item.optString("name")
                        if (id.isBlank() || name.isBlank()) return@InputStep
                        val role = item.optString("role").ifBlank {
                            if (inputTab == "director") "director" else "actor"
                        }
                        val target = if (role == "director") spokenDirectors else spokenActors
                        if (target.any { it.first == id }) target.removeAll { it.first == id }
                        else target.add(id to name)
                        clearSearch()
                        status = null
                        scope.launch {
                            kotlinx.coroutines.delay(60)
                            runCatching { inputReq.requestFocus() }
                        }
                    },
                    onRemoveMovie = { id -> spokenMovies.removeAll { it.first == id } },
                    onRemoveSeries = { id -> spokenSeries.removeAll { it.first == id } },
                    onRemoveActor = { id -> spokenActors.removeAll { it.first == id } },
                    onRemoveDirector = { id -> spokenDirectors.removeAll { it.first == id } },
                    onNext = {
                        clearSearch()
                        step = 6
                    },
                )
                else -> GuessStep(
                    candidates = candidates,
                    index = candIdx,
                    feedback = feedback.toList(),
                    busy = busy,
                    saved = saved,
                    candError = candError,
                    retryLabel = labelRetry,
                    emptyLabel = labelNoContent,
                    onRetryCandidates = { loadCandidates() },
                    isLoggedIn = token.isNotBlank(),
                    onLoginRequired = { status = labelLoginHint },
                    onRating = { c, rating ->
                        val signal = when (rating) {
                            "favorite" -> "favorite"
                            "like" -> "like"
                            "so-so" -> "neutral"
                            "dislike" -> "dislike"
                            else -> "unknown"
                        }
                        recordAnswer(c, signal = signal)
                    },
                    onWatched = { c, w -> recordAnswer(c, watched = w) },
                    onSkip = { c -> recordAnswer(c, signal = "unknown") },
                    onAdvance = { advance() },
                    onSubmit = { submit() },
                    onPrev = if (candIdx > 0) {
                        {
                            // 2.54-11：回上一部候选，保留已记录答案；不自动清除当前部
                            candIdx -= 1
                        }
                    } else null,
                    onBack = onBack,
                )
            }

            if (status != null) {
                Text(status!!, color = TvSpec.Text, fontSize = fs(18f))
            }
        }
    }
}


/** 测试页统一按钮：选中即确认 / 单击即执行（liu 2.48-9 口径），遥控器 OK 同样生效 */
@Composable
private fun TasteButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    selected: Boolean = false,
    onFocused: (() -> Unit)? = null,
    stateTextColor: Color? = null,
) {
    TvButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        primary = primary,
        enabled = enabled,
        focusRequester = focusRequester,
        onFocusChanged = onFocusChanged,
        selected = selected,
        onFocused = onFocused,
        stateTextColor = stateTextColor,
    )
}

/** 搜索词归一化（2.48-4）：NFKC 全角转半角 + 连续空白（含全角空格）折叠为单空格 + 去首尾 */
internal fun normalizeTasteQuery(raw: String): String {
    val nfkc = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC)
    return nfkc.replace(Regex("[\\s\\u3000]+"), " ").trim()
}

/** 2.48-5：逗号 / 顿号 / 分号分隔的批量输入拆词 */
internal fun splitTasteQuery(raw: String): List<String> =
    normalizeTasteQuery(raw)
        .split(Regex("\\s*[,，、;；]\\s*"))
        .map { it.trim() }
        .filter { it.isNotEmpty() }

/**
 * 2.59-2：影人结果头像字段兜底（后端 /v1/search person 可能给 image 或 profile）。
 * 供「演员 / 导演」搜索项显示 46×64 头像 + 姓名，便于重名辨认；影片仍走 poster 字段。
 */
internal fun tastePersonPoster(item: JSONObject): String =
    item.optString("image").ifBlank { item.optString("profile") }

/** 2.48-7：严格按 kind 过滤 groups，避免把电影结果摊进演员/导演列表 */
internal fun filterTasteGroups(d: JSONObject?, tab: String): List<JSONObject> {
    val want = when (tab) {
        "movie" -> "movie"
        "tv" -> "tv"
        "actor", "director" -> "person"
        else -> return emptyList()
    }
    val groups = d?.optJSONArray("groups") ?: return emptyList()
    val out = LinkedHashMap<String, JSONObject>()
    for (i in 0 until groups.length()) {
        val g = groups.optJSONObject(i) ?: continue
        if (g.optString("type") != want) continue
        val items = g.optJSONArray("items") ?: continue
        for (j in 0 until items.length()) {
            val it = items.optJSONObject(j) ?: continue
            val key = it.optString("id").ifBlank { it.optString("tmdb_id") }
            if (key.isNotBlank()) out.putIfAbsent(key, it)
        }
    }
    return out.values.toList()
}

private fun parseTasteOptions(arr: JSONArray?): List<Pair<String, String>> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val v = o.optString("value")
        v.takeIf { it.isNotBlank() }?.let { it to o.optString("name") }
    }
}

private fun parseGenreOptions(arr: JSONArray?): List<Pair<Int, String>> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optInt("id")
        val name = o.optString("name")
        if (id > 0 && name.isNotBlank()) id to name else null
    }
}

/** 2.48-2：重测回填上次画像中的性别 / 年龄段 / 题材 / 产地 */
private fun applyTasteProfile(
    prof: JSONObject,
    apply: (String?, String?, Map<Int, String>, Set<String>) -> Unit,
) {
    val demo = prof.optJSONObject("demographics")
    val g = demo?.optString("gender")?.takeIf {
        it in setOf("male", "female", "non_binary", "undisclosed")
    }
    val age = demo?.optString("age_band")?.takeIf { it.isNotBlank() }
    val gp = LinkedHashMap<Int, String>()
    val dirs = prof.optJSONObject("preferred_directions")
    val genres = dirs?.optJSONArray("genres")
    if (genres != null) {
        for (i in 0 until genres.length()) {
            val o = genres.optJSONObject(i) ?: continue
            val gid = o.optInt("genre_id")
            val st = o.optString("strength")
            if (gid > 0 && st in setOf("love", "ok", "dislike")) {
                gp[gid] = if (st == "dislike") "dislike" else "love"
            }
        }
    }
    val cp = LinkedHashSet<String>()
    val cars = dirs?.optJSONArray("countries")
    if (cars != null) {
        for (i in 0 until cars.length()) {
            cars.optString(i).takeIf { it.isNotBlank() }?.let { cp.add(it) }
        }
    }
    apply(g, age, gp, cp)
}

@Composable
private fun StepHeader(titleKey: String, hintKey: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(t(titleKey), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
        if (hintKey != null) Text(t(hintKey), color = TvSpec.Dim, fontSize = fs(16f))
    }
}

@Composable
private fun GenderStep(
    options: List<Pair<String, String>>,
    selected: String,
    onPick: (String) -> Unit,
    onNext: () -> Unit,
) {
    StepHeader("taste_step_gender")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(options, key = { it.first }) { (value, fallback) ->
            val key = "taste_gender_$value"
            val label = opt(key).takeIf { it != key } ?: fallback
            TasteButton(label, selected = value == selected, onClick = { onPick(value) })
        }
        item {
            Spacer(Modifier.height(8.dp))
            TasteButton(t("taste_continue"), primary = true, enabled = selected.isNotBlank(), onClick = onNext)
        }
    }
}

@Composable
private fun AgeStep(
    options: List<Pair<String, String>>,
    selected: String?,
    onPick: (String) -> Unit,
    onNext: () -> Unit,
) {
    StepHeader("taste_step_age")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(options, key = { it.first }) { (value, fallback) ->
            val label = opt("age_$value").takeIf { it != "age_$value" } ?: fallback
            TasteButton(label, selected = value == selected, onClick = { onPick(value) })
        }
        item {
            Spacer(Modifier.height(8.dp))
            TasteButton(t("taste_continue"), primary = true, enabled = selected != null, onClick = onNext)
        }
    }
}

private fun genreLabel(id: Int, fallback: String): String {
    val table = mapOf(
        28 to "动作", 12 to "冒险", 16 to "动画", 35 to "喜剧", 80 to "犯罪",
        99 to "纪录片", 9648 to "悬疑", 18 to "剧情", 10751 to "家庭", 14 to "奇幻",
        36 to "历史", 27 to "恐怖", 10402 to "音乐", 10749 to "爱情", 878 to "科幻",
        10770 to "电视电影", 53 to "惊悚", 10752 to "战争", 37 to "西部",
    )
    return table[id] ?: fallback
}

@Composable
private fun GenreStep(
    options: List<Pair<Int, String>>,
    pick: Map<Int, String>,
    onCycle: (Int) -> Unit,
    onNext: () -> Unit,
) {
    StepHeader("taste_step_genre", "taste_genre_hint")
    val likeLabel = t("taste_genre_love")
    val dislikeLabel = t("taste_genre_dislike")
    val requesters = remember(options.size) { List(options.size) { FocusRequester() } }
    val labels = options.map { (id, fallback) ->
        val st = pick[id]
        val prefix = when (st) {
            "love" -> "♥ "
            "dislike" -> "✕ "
            else -> ""
        }
        val suffix = when (st) {
            "love" -> " · $likeLabel"
            "dislike" -> " · $dislikeLabel"
            else -> ""
        }
        prefix + genreLabel(id, fallback) + suffix
    }
    // 2.59-3：三层状态仅文字色区分（喜欢=主文字色，不喜欢=警示色，未选=次级文字色），
    // 底色恒为 Card、描边仅焦点 2dp 白环，焦点态统一 FocusText
    val textColors = options.map { (id, _) ->
        when (pick[id]) {
            "love" -> TvSpec.Text
            "dislike" -> TvSpec.Danger
            else -> TvSpec.Dim
        }
    }
    TasteOptionGrid(
        labels = labels,
        textColors = textColors,
        selectedFlags = options.map { pick[it.first] != null },
        requesters = requesters,
        onPick = { onCycle(options[it].first) },
        onContinue = onNext,
        continueText = t("taste_continue"),
    )
}

@Composable
private fun CountryStep(
    options: List<Pair<String, String>>,
    picked: Set<String>,
    onToggle: (String) -> Unit,
    onNext: () -> Unit,
) {
    StepHeader("taste_step_country", "taste_country_hint")
    val requesters = remember(options.size) { List(options.size) { FocusRequester() } }
    val labels = options.map { (value, fallback) ->
        val key = "country_$value"
        opt(key).takeIf { it != key } ?: fallback
    }
    TasteOptionGrid(
        labels = labels,
        textColors = options.map { if (it.first in picked) TvSpec.Text else TvSpec.Dim },
        selectedFlags = options.map { it.first in picked },
        requesters = requesters,
        onPick = { onToggle(options[it].first) },
        onContinue = onNext,
        continueText = t("taste_continue"),
    )
}

/** 2.59-3：3/6、4/6 选项网格——显式首焦锚定 + 左右/上下双向 D-Pad 链 + 顺畅到「继续」 */
@Composable
private fun TasteOptionGrid(
    labels: List<String>,
    textColors: List<Color>,
    selectedFlags: List<Boolean>,
    requesters: List<FocusRequester>,
    onPick: (Int) -> Unit,
    onContinue: () -> Unit,
    continueText: String,
    columns: Int = 4,
) {
    val focusedFlags = remember(labels.size) {
        mutableStateListOf<Boolean>().apply { repeat(labels.size) { add(false) } }
    }
    val continueReq = remember { FocusRequester() }
    var continueFocused by remember { mutableStateOf(false) }
    // 2.59-3：进入 3/6 即把唯一焦点锚定到首个题材选项，不再停在顶栏返回按钮
    LaunchedEffect(Unit) {
        if (requesters.isNotEmpty()) {
            anchorFocus(requesters.first(), isFocused = { focusedFlags[0] }, attempts = 20, intervalMs = 40L)
        }
    }
    val rows = remember(labels.size, columns) { labels.indices.chunked(columns) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { i ->
                    val nextIdx = i + 1
                    val prevIdx = i - 1
                    val downIdx = i + columns
                    val upIdx = i - columns
                    TasteButton(
                        text = labels[i],
                        selected = selectedFlags[i],
                        stateTextColor = textColors[i],
                        focusRequester = requesters[i],
                        onFocusChanged = { focusedFlags[i] = it },
                        modifier = Modifier.focusProperties {
                            if (nextIdx < labels.size) right = requesters[nextIdx]
                            if (prevIdx >= 0) left = requesters[prevIdx]
                            if (downIdx < labels.size) down = requesters[downIdx]
                            else down = continueReq
                            if (upIdx >= 0) up = requesters[upIdx]
                        },
                        onClick = { onPick(i) },
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        TasteButton(
            continueText,
            primary = true,
            focusRequester = continueReq,
            onFocusChanged = { continueFocused = it },
            modifier = Modifier.focusProperties {
                up = requesters.getOrNull((rows.size - 1) * columns).orCancel()
            },
            onClick = onContinue,
        )
    }
}

private fun inputFieldKey(tab: String): String = when (tab) {
    "movie" -> "taste_field_movie"
    "tv" -> "taste_field_tv"
    "actor" -> "taste_field_actor"
    "director" -> "taste_field_director"
    else -> "taste_field_movie"
}

private fun inputTabLabel(tab: String): String = when (tab) {
    "movie" -> "taste_input_movie"
    "tv" -> "taste_input_tv"
    "actor" -> "taste_input_actor"
    else -> "taste_input_director"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InputStep(
    tab: String,
    onTab: (String) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<JSONObject>,
    searching: Boolean,
    movies: List<Pair<Int, String>>,
    series: List<Pair<Int, String>>,
    actors: List<Pair<String, String>>,
    directors: List<Pair<String, String>>,
    inputRequester: FocusRequester,
    onToggleMedia: (JSONObject) -> Unit,
    onTogglePerson: (JSONObject) -> Unit,
    onRemoveMovie: (Int) -> Unit,
    onRemoveSeries: (Int) -> Unit,
    onRemoveActor: (String) -> Unit,
    onRemoveDirector: (String) -> Unit,
    onNext: () -> Unit,
) {
    StepHeader("taste_step_input", "taste_multi_hint")
    var inputFocused by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf("movie", "tv", "actor", "director").forEach { key ->
            // 2.49-1：词条定义在 I18n 五语表，必须经 t() 解析后再显示，不能把内部 key 直接当文案
            TasteButton(
                t(inputTabLabel(key)),
                selected = tab == key,
                primary = tab == key,
                onClick = { onTab(key) },
            )
        }
        Spacer(Modifier.width(8.dp))
        TasteButton(t("taste_continue"), primary = true, enabled = !searching, onClick = onNext)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = query,
            onValueChange = onQuery,
            label = { Text(t(inputFieldKey(tab))) },
            modifier = Modifier
                .width(420.dp)
                .focusRequester(inputRequester)
                .onFocusChanged { inputFocused = it.isFocused }
                // 2.50-5：全端唯一 2dp FocusOutline 焦点环，不用金色下划线
                .border(
                    width = if (inputFocused) 2.dp else 1.dp,
                    color = if (inputFocused) TvSpec.FocusOutline else TvSpec.Border,
                    shape = RoundedCornerShape(10.dp),
                ),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TvSpec.Card,
                unfocusedContainerColor = TvSpec.Card,
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                cursorColor = TvSpec.Text,
            ),
        )
        TasteButton(t("search_go"), primary = true, enabled = query.isNotBlank() && !searching, onClick = onSearch)
    }
    // 2.49-2：已选清单可见且可点掉取消（四类均多选）
    if (movies.isNotEmpty() || series.isNotEmpty() || actors.isNotEmpty() || directors.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (movies.isNotEmpty()) {
                Text(t("taste_input_movie"), color = TvSpec.Text, fontSize = fs(15f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    movies.forEach { (id, name) ->
                        TasteButton("$name ✕", selected = true, onClick = { onRemoveMovie(id) })
                    }
                }
            }
            if (series.isNotEmpty()) {
                Text(t("taste_input_tv"), color = TvSpec.Text, fontSize = fs(15f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    series.forEach { (id, name) ->
                        TasteButton("$name ✕", selected = true, onClick = { onRemoveSeries(id) })
                    }
                }
            }
            if (actors.isNotEmpty() || directors.isNotEmpty()) {
                if (actors.isNotEmpty()) {
                    Text(t("taste_input_actor"), color = TvSpec.Text, fontSize = fs(15f))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        actors.forEach { (id, name) ->
                            TasteButton("$name ✕", selected = true, onClick = { onRemoveActor(id) })
                        }
                    }
                }
                if (directors.isNotEmpty()) {
                    Text(t("taste_input_director"), color = TvSpec.Text, fontSize = fs(15f))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        directors.forEach { (id, name) ->
                            TasteButton("$name ✕", selected = true, onClick = { onRemoveDirector(id) })
                        }
                    }
                }
            }
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(results, key = { it.optString("id") + it.optString("name") + it.optString("tmdb_id") }) { item ->
            val isPerson = tab == "actor" || tab == "director"
            if (isPerson) {
                val id = item.optString("id").ifBlank { item.optString("tmdb_id") }
                val name = item.optString("name")
                val added = actors.any { it.first == id } || directors.any { it.first == id }
                val role = item.optString("role").ifBlank { if (tab == "director") "director" else "actor" }
                val roleLabel = if (role == "director") t("taste_input_director") else t("taste_input_actor")
                val sub = listOfNotNull(roleLabel, item.optString("known_for").takeIf { it.isNotBlank() })
                    .joinToString(" · ")
                QuizOptionRow(
                    title = name,
                    sub = sub,
                    action = if (added) "✓ ${t("taste_selected")}" else "＋ $roleLabel",
                    selected = added,
                    poster = tastePersonPoster(item),
                    overview = item.optString("known_for"),
                    onClick = { onTogglePerson(item) },
                )
            } else {
                val id = kotlin.math.abs(item.optInt("tmdb_id").takeIf { it > 0 } ?: item.optInt("id"))
                val name = item.optString("name").ifBlank { item.optString("title") }
                val selectedList = if (tab == "tv") series else movies
                val added = selectedList.any { it.first == id }
                val year = item.optInt("year")
                val score = item.optDouble("score")
                // 2.49-3：结果行带海报 + 一句简介，重名/同名片可辨认
                // 2.49-5：未添加显示「＋添加」，已添加显示「✓已选中」
                QuizOptionRow(
                    title = name,
                    sub = listOfNotNull(
                        year.takeIf { it > 0 }?.toString(),
                        score.takeIf { it > 0 }?.let { String.format("%.1f", it) },
                    ).joinToString(" · "),
                    action = if (added) "✓ ${t("taste_selected")}" else "＋ ${t("taste_add")}",
                    selected = added,
                    poster = item.optString("poster"),
                    overview = item.optString("overview"),
                    onClick = { onToggleMedia(item) },
                )
            }
        }
    }
}

/**
 * 猜片卡片：与简介页共用评价语义（[GuessMarkChips] 复用 FourWayRating），
 * 补足简介与导演/编剧/演员辅助评价；不显示播放 / 片花 / 影评跳转链接。
 */
@Composable
private fun GuessStep(
    candidates: List<JSONObject>,
    index: Int,
    feedback: List<JSONObject>,
    busy: Boolean,
    saved: Boolean,
    candError: String? = null,
    retryLabel: String = "",
    emptyLabel: String = "",
    onRetryCandidates: () -> Unit = {},
    isLoggedIn: Boolean,
    onLoginRequired: () -> Unit,
    onRating: (JSONObject, String) -> Unit,
    onWatched: (JSONObject, Boolean) -> Unit,
    onSkip: (JSONObject) -> Unit,
    onAdvance: () -> Unit,
    onSubmit: () -> Unit,
    // 2.54-11：显式「上一部」回退（candIdx > 0 才可见），与 BACK / 顶栏返回完全分离
    onPrev: (() -> Unit)? = null,
    // 2.54-13：完成态一次退出
    onBack: () -> Unit = {},
) {
    Text(t("taste_step_guess"), color = TvSpec.Text, fontSize = fs(24f), fontWeight = FontWeight.Bold)
    Text(t("taste_instant_hint"), color = TvSpec.Dim, fontSize = fs(16f))
    if (busy) {
        Text(t("loading"), color = TvSpec.Dim, fontSize = fs(18f))
        return
    }
    if (saved) {
        // 2.54-13：完成态提供显式「完成 / 返回」按钮并锚定焦点，与 BACK / 顶栏返回同义，一次退出
        val doneReq = remember { FocusRequester() }
        val doneFocused = remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            anchorFocus(doneReq, isFocused = { doneFocused.value }, attempts = 12, intervalMs = 40L)
        }
        Text(t("taste_saved"), color = TvSpec.Text, fontSize = fs(22f))
        Spacer(Modifier.height(8.dp))
        TasteButton(
            t("back"),
            onClick = onBack,
            primary = true,
            focusRequester = doneReq,
            onFocusChanged = { doneFocused.value = it },
        )
        return
    }
    // 2.59-4：候选加载失败 → 明确错误 + 重试，绝不等同于「没候选」直接落到提交/完成页
    if (candError != null) {
        val retryReq = remember { FocusRequester() }
        var retryFocused by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            anchorFocus(retryReq, isFocused = { retryFocused }, attempts = 12, intervalMs = 40L)
        }
        Text(candError!!, color = TvSpec.Danger, fontSize = fs(20f))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TasteButton(
                retryLabel.ifBlank { t("retry") },
                primary = true,
                focusRequester = retryReq,
                onFocusChanged = { retryFocused = it },
                onClick = onRetryCandidates,
            )
            TasteButton(t("back"), onClick = onBack)
        }
        return
    }
    if (candidates.isEmpty()) {
        // 真的没有候选：给明确空态与重试入口，焦点锚定可见按钮，不悬空
        val retryReq = remember { FocusRequester() }
        var retryFocused by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            anchorFocus(retryReq, isFocused = { retryFocused }, attempts = 12, intervalMs = 40L)
        }
        Text(emptyLabel.ifBlank { t("no_content") }, color = TvSpec.Dim, fontSize = fs(20f))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TasteButton(
                retryLabel.ifBlank { t("retry") },
                primary = true,
                focusRequester = retryReq,
                onFocusChanged = { retryFocused = it },
                onClick = onRetryCandidates,
            )
            TasteButton(t("taste_submit"), onClick = onSubmit)
        }
        return
    }
    if (index >= candidates.size) {
        val submitReq = remember { FocusRequester() }
        var submitFocused by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            anchorFocus(submitReq, isFocused = { submitFocused }, attempts = 12, intervalMs = 40L)
        }
        Text(
            "${t("taste_submit")}（${feedback.size}）",
            color = TvSpec.Text, fontSize = fs(20f),
        )
        TasteButton(
            t("taste_submit"),
            primary = true,
            focusRequester = submitReq,
            onFocusChanged = { submitFocused = it },
            onClick = onSubmit,
        )
        return
    }
    val c = candidates[index]
    val mid = c.optInt("id")
    val fb = feedback.firstOrNull { it.optInt("movie_id") == mid }
    val state = when (fb?.optString("signal")) {
        "favorite" -> "favorite"
        "like" -> "want_watch"
        "neutral" -> "neutral"
        "dislike" -> "not_watch"
        else -> null
    }
    val watched = if (fb != null && fb.has("watched")) fb.optBoolean("watched") else null
    val title = c.optString("title")
    val poster = c.optString("poster")
    val overview = c.optString("overview")
    val credits = c.optJSONObject("credits")
    val crew = listOfNotNull(
        credits?.let { crewLine(t("director"), it.optJSONArray("director")) },
        credits?.let { crewLine(t("writer"), it.optJSONArray("writer")) },
        credits?.let { crewLine(t("actor"), it.optJSONArray("actor")) },
    ).joinToString("  ·  ")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(TvSpec.Panel)
                    .border(1.dp, TvSpec.Border, RoundedCornerShape(14.dp))
                    .padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    Modifier
                        .width(120.dp)
                        .height(170.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(TvSpec.FocusBg),
                ) {
                    if (poster.isNotBlank()) {
                        AsyncImage(poster, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, color = TvSpec.Text, fontSize = fs(26f), fontWeight = FontWeight.Bold, maxLines = 2)
                    val sub = listOfNotNull(
                        c.optInt("year").takeIf { it > 0 }?.toString(),
                        c.optDouble("score").takeIf { it > 0 }?.let { String.format("%.1f", it) },
                        c.optString("slot_type").takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    Text(sub, color = TvSpec.Dim, fontSize = fs(16f))
                    Text("${index + 1} / ${candidates.size}", color = TvSpec.Dim, fontSize = fs(16f))
                    if (overview.isNotBlank()) {
                        Text(overview, color = TvSpec.Text, fontSize = fs(18f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    if (crew.isNotBlank()) {
                        Text(crew, color = TvSpec.Dim, fontSize = fs(16f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        item(key = "chips_$mid") {
            // 2.54-11：进入 / 切换候选（sectionKey 随 mid+index 重建）必锚定当前候选「喜欢吗」胶囊，
            // 焦点不得掉回顶栏返回或悬空
            GuessMarkChips(
                state = state,
                watched = watched,
                isLoggedIn = isLoggedIn,
                onRating = { r -> onRating(c, r) },
                onWatched = { w -> onWatched(c, w) },
                onSkip = { onSkip(c) },
                onLoginRequired = onLoginRequired,
                sectionKey = "guess_${mid}_$index",
                initialFocus = true,
            )
        }
        item(key = "actions_$mid") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // 2.54-11：显式「上一部」，保留 feedback 已记录答案；candIdx==0 隐藏
                if (onPrev != null) {
                    TasteButton(t("taste_prev_movie"), onClick = onPrev)
                }
                TasteButton(
                    if (index + 1 >= candidates.size) t("taste_submit") else t("taste_next"),
                    primary = true,
                    onClick = if (index + 1 >= candidates.size) onSubmit else onAdvance,
                )
            }
        }
    }
}

private fun JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
}

private fun crewLine(label: String, arr: JSONArray?): String? {
    val names = arr.strings()
    return if (names.isEmpty()) null else "$label：${names.joinToString("、")}"
}

@Composable
private fun QuizOptionRow(
    title: String,
    sub: String,
    action: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    poster: String = "",
    overview: String = "",
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.04f else 1f; scaleX = s; scaleY = s }
            .clickableTvRequester(onClick = onClick)
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 2.49-3：海报 / 头像缩略图，便于辨认重名与同名片
        Box(
            Modifier
                .width(46.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(TvSpec.FocusBg),
        ) {
            if (poster.isNotBlank()) {
                AsyncImage(
                    poster,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(20f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, color = TvSpec.Dim, fontSize = fs(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (overview.isNotBlank()) {
                Text(overview, color = TvSpec.Dim, fontSize = fs(14f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (action.isNotBlank()) {
            Text(action, color = if (selected) TvSpec.Text else TvSpec.Dim, fontSize = fs(18f))
        }
    }
}
