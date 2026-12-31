package com.truegrid.pinwei.tvnative.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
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
 * TV 端口味测试（liu 8223950217 + 偏好与看过分开定稿）。
 *
 * 四步：1/4 年龄段 → 2/4 喜欢的电影 → 3/4 喜欢的演员/导演 → 4/4 猜片与偏好评价。
 * - 所有候选/搜索结果来自后端真实接口（/v1/taste/options、/search、/candidates、/profile），
 *   原始输入文本绝不直接入画像；
 * - 猜片卡片与简介页共用 [MarkSection]：海报 + 简介 + 导演/编剧/演员 + 「喜欢吗？」四向四态 +
 *   「看过吗？」独立布尔，唯一差异是不显示播放/片花/影评跳转链接；
 * - 偏好写 mark.state（favorite / want_watch / neutral / not_watch），看过写 user_watched；
 *   BACK /「跳过（不认识 / 不评价）」= signal unknown 不写 mark，看过与否可单独回答；
 * - 提交走 POST /v1/taste/profile，后端写 spoken_likes=movie favorite、watched 同步、calibrated=1 并失效推荐库；
 * - 不做冷启动强制拦截，推荐空态仅给轻量引导。
 */
@Composable
fun TasteQuizScreen(vm: MainViewModel, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val lang = LocalUiLang.current
    val auth by vm.auth.collectAsState()
    val token = auth.token.orEmpty()
    var step by remember { mutableIntStateOf(1) }
    var ageBand by remember { mutableStateOf<String?>(null) }
    var ageOptions by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val spokenMovies = remember { mutableStateListOf<Pair<Int, String>>() }
    val spokenActors = remember { mutableStateListOf<Pair<String, String>>() }
    val spokenDirectors = remember { mutableStateListOf<Pair<String, String>>() }
    val feedback = remember { mutableStateListOf<JSONObject>() }
    var candidates by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var candIdx by remember { mutableIntStateOf(0) }
    var markDialogOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val backReq = remember { FocusRequester() }
    var backFocused by remember { mutableStateOf(false) }
    // 局部函数运行在协程/回调上下文中，文案先在 composable 作用域解析
    val labelLoading = t("loading")
    val labelNoContent = t("no_content")
    val labelSubmitting = t("submitting")
    val labelErrOpFailed = t("err_operation_failed")
    val labelTasteSaved = t("taste_saved")
    val labelTasteStepAge = t("taste_step_age")
    val labelLoginHint = t("mark_login_hint")

    fun body(): JSONObject = JSONObject().apply {
        put("token", token)
        put("profile_version", "taste_v1_1")
        put("demographics", JSONObject().apply {
            put("age_band", ageBand.orEmpty())
            put("gender", "undisclosed")
        })
        put("spoken_likes", JSONObject().apply {
            put("movies", JSONArray(spokenMovies.map { it.first }))
            put("series", JSONArray(emptyList<Int>()))
            val people = { list: List<Pair<String, String>> ->
                JSONArray(list.map { (id, name) ->
                    JSONObject().put("id", id).put("name", name).put("coverage", "partial")
                })
            }
            put("actors", people(spokenActors))
            put("directors", people(spokenDirectors))
        })
        put("guess_feedback", JSONArray(feedback.toList()))
        put("excluded_ids", JSONArray(emptyList<Int>()))
        put("session_meta", JSONObject().apply {
            put("target_count", 10)
            put("feedback_count", feedback.size)
            put("unknown_count", feedback.count { it.optString("signal") == "unknown" })
        })
    }

    fun loadCandidates() {
        if (busy) return
        busy = true
        status = labelLoading
        scope.launch(Dispatchers.IO) {
            val d = ApiClient.tasteCandidates(body())
            launch(Dispatchers.Main) {
                busy = false
                val arr = d?.optJSONArray("items")
                candidates = if (arr != null) (0 until arr.length()).mapNotNull { arr.optJSONObject(it) } else emptyList()
                candIdx = 0
                status = if (candidates.isEmpty()) labelNoContent else null
            }
        }
    }

    fun doSearch(kind: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true
        status = labelLoading
        scope.launch(Dispatchers.IO) {
            val d = ApiClient.tasteSearch(q, kind)
            launch(Dispatchers.Main) {
                searching = false
                val groups = d?.optJSONArray("groups")
                val out = mutableListOf<JSONObject>()
                if (groups != null) {
                    for (i in 0 until groups.length()) {
                        val g = groups.optJSONObject(i) ?: continue
                        val items = g.optJSONArray("items") ?: continue
                        for (j in 0 until items.length()) {
                            items.optJSONObject(j)?.let { out.add(it) }
                        }
                    }
                }
                searchResults = out.take(24)
                status = if (out.isEmpty()) labelNoContent else null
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
        if (busy || ageBand == null) return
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

    LaunchedEffect(Unit) {
        anchorFocus(backReq, isFocused = { backFocused })
        scope.launch(Dispatchers.IO) {
            val d = ApiClient.tasteOptions()
            launch(Dispatchers.Main) {
                val arr = d?.optJSONArray("age_bands")
                ageOptions = if (arr != null) {
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val v = o.optString("value")
                        v.takeIf { it.isNotBlank() }?.let { v to o.optString("name") }
                    }
                } else emptyList()
            }
        }
    }

    // 子步骤先用返回键回退；弹层打开时由弹层自身消费 BACK，第 1 步交还 MainActivity 全局返回键退出测试
    BackHandler(enabled = step > 1 && !markDialogOpen && !saved) {
        step -= 1
        status = null
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(TvSpec.Bg)
            .padding(horizontal = TvSpec.SafeHorizontal, vertical = TvSpec.SafeVertical),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvButton(
                    t("back"),
                    onClick = {
                        if (markDialogOpen) return@TvButton
                        if (step > 1) { step -= 1; status = null } else onBack()
                    },
                    focusRequester = backReq,
                    onFocusChanged = { backFocused = it },
                )
                Spacer(Modifier.width(20.dp))
                Text(t("taste_quiz_title"), color = TvSpec.Text, fontSize = fs(30f), fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(20.dp))
                Text(t("taste_quiz_guide"), color = TvSpec.Dim, fontSize = fs(16f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }

            when (step) {
                1 -> AgeStep(
                    options = ageOptions,
                    selected = ageBand,
                    onPick = { ageBand = it },
                    onNext = { if (ageBand != null) { step = 2; status = null } else status = labelTasteStepAge },
                )
                2 -> MediaStep(
                    kindLabel = t("taste_step_movies"),
                    query = query,
                    onQuery = { query = it },
                    onSearch = { doSearch("movie") },
                    results = searchResults,
                    selected = spokenMovies.toSet(),
                    searching = searching,
                    onToggle = { item ->
                        val id = item.optInt("tmdb_id").takeIf { it > 0 } ?: item.optInt("id")
                        val name = item.optString("name").ifBlank { item.optString("title") }
                        if (id <= 0 || name.isBlank()) return@MediaStep
                        val pair = id to name
                        if (spokenMovies.any { it.first == id }) spokenMovies.removeAll { it.first == id }
                        else spokenMovies.add(pair)
                    },
                    onNext = { step = 3; status = null },
                )
                3 -> PeopleStep(
                    kindLabel = t("taste_step_people"),
                    query = query,
                    onQuery = { query = it },
                    onSearch = { doSearch("person") },
                    results = searchResults,
                    actors = spokenActors.toList(),
                    directors = spokenDirectors.toList(),
                    searching = searching,
                    onAdd = { item, role ->
                        val id = item.optString("id").ifBlank { item.optString("local_id") }
                        val name = item.optString("name")
                        if (id.isBlank() || name.isBlank()) return@PeopleStep
                        val target = if (role == "director") spokenDirectors else spokenActors
                        if (target.any { it.first == id }) target.removeAll { it.first == id }
                        else target.add(id to name)
                    },
                    onNext = { step = 4; query = ""; searchResults = emptyList(); loadCandidates() },
                )
                else -> GuessStep(
                    candidates = candidates,
                    index = candIdx,
                    feedback = feedback.toList(),
                    busy = busy,
                    saved = saved,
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
                    onDialogOpenChanged = { markDialogOpen = it },
                    onAdvance = { advance() },
                    onSubmit = { submit() },
                )
            }

            if (status != null) {
                Text(status!!, color = TvSpec.AccentLight, fontSize = fs(18f))
            }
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
    Text(t("taste_step_age"), color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(options, key = { it.first }) { (value, fallback) ->
            val label = opt("age_$value").takeIf { it != "age_$value" } ?: fallback
            TvButton(label, selected = value == selected, onClick = { onPick(value) })
        }
        item {
            Spacer(Modifier.height(8.dp))
            TvButton(t("taste_continue"), primary = true, enabled = selected != null, onClick = onNext)
        }
    }
}

@Composable
private fun MediaStep(
    kindLabel: String,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<JSONObject>,
    selected: Set<Pair<Int, String>>,
    searching: Boolean,
    onToggle: (JSONObject) -> Unit,
    onNext: () -> Unit,
) {
    Text(kindLabel, color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = query,
            onValueChange = onQuery,
            label = { Text(t("search_placeholder")) },
            modifier = Modifier.width(420.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TvSpec.Card,
                unfocusedContainerColor = TvSpec.Card,
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                focusedIndicatorColor = TvSpec.Accent,
                cursorColor = TvSpec.Accent,
            ),
        )
        TvButton(t("search_go"), primary = true, enabled = query.isNotBlank() && !searching, onClick = onSearch)
        TvButton(t("taste_continue"), enabled = !searching, onClick = onNext)
    }
    if (selected.isNotEmpty()) {
        Text(
            "${t("taste_added")}：${selected.joinToString(" · ") { it.second }}",
            color = TvSpec.AccentLight, fontSize = fs(16f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(results, key = { it.optString("id") + it.optString("name") }) { item ->
            val id = item.optInt("tmdb_id").takeIf { it > 0 } ?: item.optInt("id")
            val name = item.optString("name").ifBlank { item.optString("title") }
            val added = selected.any { it.first == id }
            QuizOptionRow(
                title = name,
                sub = listOfNotNull(item.optInt("year").takeIf { it > 0 }?.toString(),
                    item.optDouble("score").takeIf { it > 0 }?.let { String.format("%.1f", it) }).joinToString(" · "),
                action = if (added) "✓ ${t("taste_added")}" else "＋ ${t("like")}",
                selected = added,
                onClick = { onToggle(item) },
            )
        }
    }
}

@Composable
private fun PeopleStep(
    kindLabel: String,
    query: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    results: List<JSONObject>,
    actors: List<Pair<String, String>>,
    directors: List<Pair<String, String>>,
    searching: Boolean,
    onAdd: (JSONObject, String) -> Unit,
    onNext: () -> Unit,
) {
    Text(kindLabel, color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(
            value = query,
            onValueChange = onQuery,
            label = { Text(t("search_placeholder")) },
            modifier = Modifier.width(420.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = TvSpec.Card,
                unfocusedContainerColor = TvSpec.Card,
                focusedTextColor = TvSpec.Text,
                unfocusedTextColor = TvSpec.Text,
                focusedIndicatorColor = TvSpec.Accent,
                cursorColor = TvSpec.Accent,
            ),
        )
        TvButton(t("search_go"), primary = true, enabled = query.isNotBlank() && !searching, onClick = onSearch)
        TvButton(t("taste_continue"), enabled = !searching, onClick = onNext)
    }
    if (actors.isNotEmpty() || directors.isNotEmpty()) {
        Text(
            "${t("actor")}：${actors.joinToString("、") { it.second }}  ${t("director")}：${directors.joinToString("、") { it.second }}",
            color = TvSpec.AccentLight, fontSize = fs(16f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(results, key = { it.optString("id") + "p" }) { item ->
            val id = item.optString("id").ifBlank { item.optString("local_id") }
            val name = item.optString("name")
            val inActors = actors.any { it.first == id }
            val inDirectors = directors.any { it.first == id }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                QuizOptionRow(
                    title = name,
                    sub = item.optString("known_for"),
                    action = "",
                    selected = inActors || inDirectors,
                    modifier = Modifier.weight(1f),
                    onClick = {},
                )
                TvButton(
                    "＋${t("actor")}",
                    selected = inActors,
                    onClick = { onAdd(item, "actor") },
                )
                TvButton(
                    "＋${t("director")}",
                    selected = inDirectors,
                    onClick = { onAdd(item, "director") },
                )
            }
        }
    }
}

/**
 * 猜片卡片：与简介页共用 [MarkSection]，补足简介与导演/编剧/演员辅助评价；
 * 唯一差异是不显示播放 / 片花 / 影评跳转链接（避免测试流程被内容消费打断）。
 */
@Composable
private fun GuessStep(
    candidates: List<JSONObject>,
    index: Int,
    feedback: List<JSONObject>,
    busy: Boolean,
    saved: Boolean,
    isLoggedIn: Boolean,
    onLoginRequired: () -> Unit,
    onRating: (JSONObject, String) -> Unit,
    onWatched: (JSONObject, Boolean) -> Unit,
    onSkip: (JSONObject) -> Unit,
    onDialogOpenChanged: (Boolean) -> Unit,
    onAdvance: () -> Unit,
    onSubmit: () -> Unit,
) {
    Text(t("taste_step_guess"), color = TvSpec.AccentLight, fontSize = fs(24f), fontWeight = FontWeight.Bold)
    if (busy) {
        Text(t("loading"), color = TvSpec.Dim, fontSize = fs(18f))
        return
    }
    if (saved) {
        Text(t("taste_saved"), color = TvSpec.AccentLight, fontSize = fs(22f))
        return
    }
    if (index >= candidates.size) {
        Text(
            "${t("taste_submit")}（${feedback.size}）",
            color = TvSpec.Text, fontSize = fs(20f),
        )
        TvButton(t("taste_submit"), primary = true, onClick = onSubmit)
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
        item {
            MarkSection(
                state = state,
                watched = watched,
                isLoggedIn = isLoggedIn,
                onRating = { r -> onRating(c, r) },
                onWatched = { w -> onWatched(c, w) },
                onLoginRequired = onLoginRequired,
                showSkip = true,
                backMeansSkip = true,
                onSkip = { onSkip(c) },
                onDialogOpenChanged = onDialogOpenChanged,
                sectionKey = "guess_${mid}_$index",
            )
        }
        item {
            TvButton(
                if (index + 1 >= candidates.size) t("taste_submit") else t("taste_next"),
                primary = true,
                onClick = if (index + 1 >= candidates.size) onSubmit else onAdvance,
            )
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
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (focused) TvSpec.FocusBg else TvSpec.Card)
            .border(if (focused) 2.dp else 1.dp, if (focused) TvSpec.FocusOutline else if (selected) TvSpec.Accent else TvSpec.Border, RoundedCornerShape(10.dp))
            .graphicsLayer { val s = if (focused) 1.02f else 1f; scaleX = s; scaleY = s }
            .focusable()
            .clickableTvRequester(onClick = onClick)
            .onFocusChanged { focused = it.isFocused }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (focused) TvSpec.FocusText else TvSpec.Text, fontSize = fs(20f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) Text(sub, color = TvSpec.Dim, fontSize = fs(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (action.isNotBlank()) {
            Text(action, color = if (selected) TvSpec.AccentLight else TvSpec.Dim, fontSize = fs(18f))
        }
    }
}
