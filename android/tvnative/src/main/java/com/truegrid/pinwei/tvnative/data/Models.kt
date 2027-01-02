package com.truegrid.pinwei.tvnative.data

import org.json.JSONObject
import com.truegrid.pinwei.tvnative.ui.I18n
import com.truegrid.pinwei.tvnative.ui.UiLang

/**
 * 后端 API 数据模型。
 * 契约来源：api.truegrid.cc.cd 实测（2026-12-20）
 * - /v1/recommend/curated  → CuratedResponse
 * - /v1/home/grid          → GridResponse
 * - /v1/videos/embed       → EmbedResponse
 */

/** 一部作品（curated / home-grid / charts 通用核心字段） */
data class WorkItem(
    val id: Long,
    val title: String,
    /** 作品原名（多为英文）——Stremio 等按英文原名索引的播放器用，中文片名搜不到。后端 brief 已返回 title_orig。 */
    val titleOrig: String? = null,
    val poster: String?,
    val workType: String?,
    val year: Int?,
    val douban: Double?,
    val voteAvg: Double?,
    val scoreSrc: String?,
    val genres: List<String>?,
    val reason: String?,
    val runtime: Int?,
    val region: String?,
    val slot: String?,          // home/grid 分区名，如"近期佳作"
    val slotKey: String?,
    /** 非数字 id（榜单项如 db1292052 / m1600421 / imdbtt0111161），数字 id 时为 null */
    val extId: String? = null,
    /** 语言桶码（lang_tags，如 hans/ja/en），供个性化推荐三级算法做语言交集 */
    val langTags: List<String>? = null,
    /** 国家 ISO 码（countries，如 CN/JP/US），供个性化推荐三级算法做国家交集 */
    val countryCodes: List<String>? = null,
    /** 后端 vote_count（热度代理指标；推荐页「热度」排序使用） */
    val voteCount: Int? = null,
    /** 2.52-4：一句话简介（热播 / 榜单 / 推荐 brief 的 overview / synopsis），卡片展示用 */
    val overview: String? = null,
) {
    /** 列表 key：兼容数字与字符串 id，避免榜单卡片 id 全为 0 导致 key 重复 */
    val itemKey: String get() = extId ?: id.toString()

    /** 评分展示（简体中文默认；UI 层请用 [scoreTextFor] 按当前 UiLang 渲染） */
    val scoreText: String
        get() = scoreTextFor(UiLang.ZH)

    /** R94②：来源诚实标注——后端 composite/综合 实为 TMDB 单源降级分，不再冒充多源综合 */
    fun scoreTextFor(lang: UiLang): String = when {
        douban != null && douban > 0 ->
            "${I18n.t(lang, "score_src_douban")} ${String.format(java.util.Locale.ROOT, "%.1f", douban)}"
        voteAvg != null && voteAvg > 0 -> {
            val src = when {
                scoreSrc.isNullOrBlank() ||
                    scoreSrc.equals("composite", true) || scoreSrc == "综合" -> I18n.t(lang, "score_src_tmdb")
                scoreSrc.equals("douban", true) -> I18n.t(lang, "score_src_douban")
                else -> I18n.t(lang, "score_src_tmdb")
            }
            "$src ${String.format(java.util.Locale.ROOT, "%.1f", voteAvg)}"
        }
        else -> ""
    }

    /** 卡片副标题（简体中文默认；UI 层请用 [metaLineFor]） */
    val metaLine: String
        get() = metaLineFor(UiLang.ZH)

    /** R23：按界面语言渲染「年份 · 类型 · 分钟」 */
    fun metaLineFor(lang: UiLang): String = buildList {
        year?.let { add(it.toString()) }
        workType?.let { add(typeLabel(lang, it)) }
        runtime?.let { if (it > 0) add("${it}${I18n.t(lang, "minute_unit")}") }
    }.joinToString(" · ")

    private fun typeLabel(lang: UiLang, t: String) = when (t) {
        "movie" -> I18n.t(lang, "meta_type_movie")
        "series" -> I18n.t(lang, "meta_type_series")
        "anime" -> I18n.t(lang, "meta_type_anime")
        "variety" -> I18n.t(lang, "meta_type_variety")
        else -> t
    }
}

/**
 * 作品详情补充（/v1/movies/{id}）：列表 brief() 不含这些字段，详情页单独加载。
 * 后端已返回 overview / directors / cast / tags / backdrop / poster_hd（散人 2026-12-21 核实）。
 */
/**
 * 演职员条目（FB-028/031）：名字 + 头像 + 可点开简介 id。
 * - name：显示名（按用户语言，后端暂无多语言字段时为中文名）
 * - photo：头像 URL（后端暂无，null 时 UI 用首字圆形占位）
 * - id：person 库 id（可点开简介的判断依据；null 时按钮点击给"资料整理中"提示）
 * - canLike：是否可加❤️（后端 like-person 按名字即可，默认 true）
 */
data class CrewMember(
    val name: String,
    val photo: String? = null,
    val id: String? = null,
    val canLike: Boolean = true,
) {
    /** 是否可点开简介：有 person id 才能进详情（数据就绪后自动点亮） */
    val canOpen: Boolean get() = !id.isNullOrBlank()
}

/** FB-036：单集（后端 content_model.seasons[].episodes[] 每集仅 episode 号 + 可能为空的 title） */
data class Episode(
    val number: Int,
    val title: String = "",
)

/** FB-036：一季（season 号 + 集列表） */
data class Season(
    val number: Int,
    val episodes: List<Episode> = emptyList(),
)

data class WorkDetail(
    val overview: String? = null,
    val directors: List<CrewMember> = emptyList(),
    val writers: List<CrewMember> = emptyList(),   // 2.54-8：编剧（writers / crew.writer）
    val cast: List<CrewMember> = emptyList(),
    val tags: List<String> = emptyList(),      // 维度标签值（扁平，供 chips 展示）
    val backdrop: String? = null,              // 顶部横幅大图 w1280
    val posterHd: String? = null,              // 详情竖版高清海报 w500
    val seasons: List<Season> = emptyList(),   // FB-036：剧集分季分集（电影为单季单集，UI 据此隐藏选集区）
    /** 2.54-7：产地（/v1/movies/{id} 的 domain_name；缺失按 countries[0] 映射本地化国名） */
    val originLabel: String? = null,
    /** 2.54-16：本地化题材数组（tr_label.genres / genres），供简介头部「国别 · 年代 · 题材」使用 */
    val genres: List<String> = emptyList(),
) {
    val hasContent: Boolean
        get() = !overview.isNullOrBlank() || directors.isNotEmpty() || writers.isNotEmpty() || cast.isNotEmpty() ||
            tags.isNotEmpty() || seasons.isNotEmpty()

    /** 是否为多季剧集（选集区仅对多季/多集显示；电影单季单集不显示） */
    val hasEpisodes: Boolean
        get() = seasons.size > 1 || seasons.firstOrNull()?.episodes?.size?.let { it > 1 } == true
}

data class CuratedResponse(
    val items: List<WorkItem>,
    val meta: Map<String, Any?>?,
    val batch: Int?,
    val version: String?,
)

data class GridResponse(
    val items: List<WorkItem>,
    val hasMore: Boolean?,
    val buckets: Map<String, Any?>?,
)

/** 搜索结果（/v1/search?scope=all）：后端按 exact/title/related 分组返回 */
data class SearchResult(
    val query: String = "",
    val exact: List<WorkItem> = emptyList(),
    val title: List<WorkItem> = emptyList(),
    val related: List<WorkItem> = emptyList(),
    val people: List<PersonHit> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val hasMore: Boolean = false,
) {
    /** 合并作品结果（精确+标题+相关，去重），供"全部"tab 展示；R52：按 (id, extId) 去重，保留字符串 id 榜单项 */
    val works: List<WorkItem>
        get() = (exact + title + related).distinctBy { Pair(it.id, it.extId) }

    /** 2.62-19：主结果只含 exact + title（去重）；related 绝不混入主结果海报墙 */
    val primaryWorks: List<WorkItem>
        get() = (exact + title).distinctBy { Pair(it.id, it.extId) }
}

/** 人物搜索命中（/v1/person/search） */
data class PersonHit(
    val id: String,
    val name: String,
    val image: String? = null,
    val knownFor: String? = null,
)

/** B4 热搜条目（GET /v1/hot/search）：id 沿用 movie 正数 / 其余负数，tmdb_id 恒为正数 */
data class HotSearchItem(
    val keyword: String,
    val title: String,
    val titleOrig: String? = null,
    val workType: String? = null,
    val tmdbId: Long = 0,
    val id: Long = 0,
    val rank: Int = 0,
    val score: Double? = null,
    val source: String? = null,
    val poster: String? = null,
    /** 动画条目并入「热搜电视剧」组时标注「动画」 */
    val isAnime: Boolean = false,
) {
    /** 有 work_type + tmdb_id 时跳详情页，否则以 keyword 执行搜索 */
    val canOpenDetail: Boolean get() = !workType.isNullOrBlank() && tmdbId > 0

    fun toWorkItem(): WorkItem = WorkItem(
        id = tmdbId,
        title = title,
        titleOrig = titleOrig,
        poster = poster,
        workType = workType,
        year = null,
        douban = null,
        voteAvg = score,
        scoreSrc = null,
        genres = null,
        reason = null,
        runtime = null,
        region = null,
        slot = null,
        slotKey = null,
    )
}

/** B4 热搜响应（region_label 由后端下发，端上不维护 region↔文案映射） */
data class HotSearchData(
    val ready: Boolean = false,
    /**
     * 服务端总闸（2026-12-25 起）：false → 服务端主动关停热搜，整块不渲染。
     * 老服务端不返回该字段时按「未显式开启」处理（fail-closed），保证不误显示。
     */
    val enabled: Boolean = false,
    val date: String = "",
    val lang: String = "zh",
    val region: String = "",
    val regionLabel: String = "",
    val staleDays: Int = 0,
    val groups: Map<String, List<HotSearchItem>> = emptyMap(),
)

/** 前台三组口径（R75）：热搜电影 / 热搜电视剧（含动画标注）/ 热搜综艺 */
data class HotSearchSection(
    val labelKey: String,
    val items: List<HotSearchItem>,
)

/**
 * 人物详情（/v1/person/detail）：个人信息 + 简介 + 代表作（按 movie/series/variety 分类）。
 * 后端返回结构见 worker_entry.py::person_detail；字段缺失时全部降级为空，UI 显示空态不崩。
 */
data class PersonDetail(
    val id: String = "",
    val name: String = "",
    val image: String? = null,
    val biography: String? = null,
    val birthday: String? = null,
    val placeOfBirth: String? = null,
    val knownFor: String? = null,
    val movies: List<WorkItem> = emptyList(),
    val series: List<WorkItem> = emptyList(),
    val variety: List<WorkItem> = emptyList(),
) {
    val hasContent get() = name.isNotBlank()
}

/**
 * 库标记条目（/v1/user/marks/full）：作品 + 三态标记 + 已观看。
 * state: want_watch(想看) / watched(看过) / not_watch(不喜欢) / neutral(一般) / null(仅观看)。
 */
data class MarkedWork(
    val work: WorkItem,
    val state: String? = null,
    val watched: Boolean = false,
) {
    /** R86：库页「喜欢」四组硬隔离（movie / series / variety / anime），tv 兼容为 series */
    fun workTypeBucket(): String = when (work.workType?.lowercase()) {
        "series", "tv" -> "series"
        "variety" -> "variety"
        "anime" -> "anime"
        "movie" -> "movie"
        else -> work.workType?.lowercase() ?: ""
    }
}

/** 发现筛选结果（/v1/filter/query） */
data class FilterResult(
    val items: List<WorkItem> = emptyList(),
    val total: Int = 0,
)

/** 首页推荐结果（/v1/recommend）：items + 游标换批 */
data class RecommendResult(
    val items: List<WorkItem> = emptyList(),
    val nextCursor: String = "",
    val hasMore: Boolean = false,
)

/** 榜单条目（/v1/charts 只有元数据，作品列表走 filter/query） */
data class ChartEntry(
    val key: String,
    val title: String,
    val count: Int = 0,
    /** 内容类型分组：电影/剧集/综艺/动漫，用于榜单页分栏展示 */
    val group: String = "",
)

/**
 * 内置缺省榜单目录（客户端定义，不依赖后端 /v1/charts 是否就绪）。
 * 背景（2026-12-22 实测）：
 * - /v1/charts 正常返回元数据，但 /v1/filter/query 的 chart 参数已失效——
 *   任意 chart key 都返回同一电影总榜（肖申克救赎…），剧集/综艺榜名不副实。
 * - /v1/hot 只返回分组计数（series_hot:54…），不是作品数组，无法直接渲染。
 * 故按用户"客户端先按合理格式实现、数据格式不一致让数据侧对齐"的指示，
 * 用后端实测可用的 channel+sort 组合重建榜单定义；待散人数据格式就位后，
 * 只需把 [queryKey] 切换为 chart key、或保持 channel 口径即可，UI 无需改。
 */
data class BuiltinChart(
    val key: String,          // 榜单稳定 key
    val title: String,        // 展示标题（中文）
    val group: String,        // 分组：电影/剧集/综艺/动漫
    val channel: String,      // /v1/filter/query channel 参数
    val sort: String = "hot", // hot / score / new
) {
    /** 下推给 filter/query 的条件；数据侧修好 chart 后可在此切换为 chart 口径 */
    val query: JSONObject
        get() = JSONObject().apply {
            put("channel", channel)
            put("sort", sort)
        }
}

/** 内置榜单：覆盖四大类型，每类「热度 + 口碑」两榜，永不空白。 */
val BUILTIN_CHARTS = listOf(
    // 电影
    BuiltinChart("hot_movie", "实时热门电影", "电影", "movie", "hot"),
    BuiltinChart("score_movie", "高分电影榜", "电影", "movie", "score"),
    // 剧集
    BuiltinChart("hot_series", "实时热门剧集", "剧集", "series", "hot"),
    BuiltinChart("score_series", "高分剧集榜", "剧集", "series", "score"),
    // 综艺
    BuiltinChart("hot_variety", "实时热门综艺", "综艺", "variety", "hot"),
    BuiltinChart("score_variety", "高分综艺榜", "综艺", "variety", "score"),
    // 动漫
    BuiltinChart("hot_anime", "热门动画", "动漫", "anime", "hot"),
    BuiltinChart("score_anime", "高分动画榜", "动漫", "anime", "score"),
)

/** 热播分组（/v1/hot?groups） */
data class HotGroup(
    val key: String,
    val title: String,
    val items: List<WorkItem> = emptyList(),
)

/** 筛选维度选项（/v1/filter/facets） */
data class FilterFacets(
    val genres: List<String> = emptyList(),
    val regions: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val decades: List<String> = emptyList(),
    val sorts: List<String> = emptyList(),
)

/** 视频（预告片/影评），来自 /v1/videos/embed */
data class VideoItem(
    val videoid: String,
    val kind: String,           // youtube / 影评(bilibili) 等；以 bvid/embed 域名判别更可靠
    val title: String,
    val thumb: String?,
    val url: String?,           // 网页播放地址（deep link 兜底）
    val embed: String?,
    val category: String?,      // trailer / review
    val type: String?,
    val bvid: String? = null,   // bilibili 视频 id（散人 2026-12-21 实测：国产盒子可达源）
) {
    /** 片源类型：B站（有 bvid 或 embed 为 bilibili 域名）*/
    val isBilibili: Boolean
        get() = !bvid.isNullOrBlank() || embed?.contains("bilibili", ignoreCase = true) == true
}

data class EmbedResponse(
    val videos: List<VideoItem> = emptyList(),
    val trailers: List<VideoItem>? = null,
    val reviews: List<VideoItem>? = null,
    val video: VideoItem? = null,
    val url: String? = null,
)

/**
 * 用户 IP 归属（后端 /v1/geo，服务端按请求源 IP 判定）。
 * 用途：国际版内容口径不变，但片花/影评按归属选源——大陆墙内用 B站、海外用 YouTube。
 * - source=geo：来自后端权威判定；
 * - source=probe-mainland / probe-overseas：geo 失败时用 YouTube 域名可达性兜底探测。
 */
data class GeoInfo(
    val country: String? = null,
    val region: String? = null,
    val source: String = "geo",
    val mainlandOverride: Boolean? = null,
) {
    /** 是否中国大陆墙内：优先用兜底探测结果，其次后端 country/region */
    val isMainland: Boolean
        get() = mainlandOverride ?: (
            country.equals("CN", ignoreCase = true) ||
                region.equals("CN", ignoreCase = true) ||
                region.equals("zh-CN", ignoreCase = true)
            )
}

/**
 * 首页分区：把一批作品聚合成一行。
 * [key] 为该行的换批标识（movie/series/variety/anime），[offset] 为当前批次偏移，
 * 供「每栏右侧各自换一批」按栏目独立轮换（FB-039/040）。
 */
data class ContentRow(
    val title: String,
    val items: List<WorkItem>,
    val key: String = "",
    val offset: Int = 0,
    /** 个性化推荐命中说明（如「按你的口味 · 喜欢影人」），空=通用热门 */
    val subtitle: String = "",
)

// ==================== 阶段 B：账户与登录 ====================

/**
 * 登录用户资料。字段对齐后端 auth_payload / session_user 返回。
 * auto_id 是展示用会员号（YJXXXXXXXX）。
 */
data class UserProfile(
    val userId: String,
    val autoId: String = "",
    val username: String,
    val email: String = "",
    val phone: String = "",
    val calibrated: Boolean = false,
)

/**
 * 登录态：user==null 即游客。token 只存内存镜像，持久化在 TokenStore。
 */
data class AuthState(
    val loading: Boolean = false,
    val user: UserProfile? = null,
    val token: String? = null,
    val error: String? = null,
) {
    val isLoggedIn: Boolean get() = user != null && token != null
}

/** 通用登录/注册结果：成功带 token+user，失败带 error */
data class AuthResult(
    val token: String? = null,
    val user: UserProfile? = null,
    val error: String? = null,
) {
    val ok: Boolean get() = token != null && user != null
}

/** 登录接口统一返回体（手机扫码授权走 pair/push，也归一到这个结构） */
data class PairMessage(
    val type: String,       // login / search
    val token: String? = null,
    val user: UserProfile? = null,
    val text: String? = null,
)

/** 配对码创建结果：电视出码用 */
data class PairCodeInfo(
    val code: String,
    val expiresIn: Int = 600,
)

/** 跨设备会话类型：login=扫码登录码；input=远程录入码（手机遥控搜片） */
enum class PairMode { LOGIN, INPUT }

/**
 * 密保问题（与后端 _SECURITY_QUESTIONS 对齐）：key 传给后端，label 用于 TV 下拉显示。
 * 后端只接受白名单 key，答案可选（留空则不设密保）。
 */
data class SecurityQuestion(val key: String, val label: String)

val SECURITY_QUESTIONS = listOf(
    SecurityQuestion("pet", "你第一只宠物叫什么名字？"),
    SecurityQuestion("city", "你出生在哪个城市？"),
    SecurityQuestion("school", "你就读的第一所小学叫什么？"),
    SecurityQuestion("food", "你最喜欢的一道菜是什么？"),
    SecurityQuestion("dream", "你小时候的梦想是什么？"),
)

// ==================== APP 版本更新 / 强制升级 ====================

/**
 * 服务端版本验证结果（GET /v1/app/version）。
 * force=true 或 current_code<min_code 时客户端必须升级，弹窗不可跳过。
 * 后端未部署时由 ApiClient 用内置 version.json 兜底，保证功能不空转。
 */
data class AppUpdateInfo(
    val platform: String = "tv",
    val currentCode: Int = 0,
    val latestCode: Int = 0,
    val latestVersion: String = "",
    val needUpdate: Boolean = false,
    val force: Boolean = false,
    val minCode: Int = 0,
    val apkUrl: String = "",
    val downloadUrl: String = "",
    val qrUrl: String = "",
    val notes: String = "",
    val updated: String = "",
    val fromServer: Boolean = true,
    /** 服务端不可达/兜底时记录原因（R42：手动检查必须给可见反馈，不静默） */
    val error: String? = null,
) {
    /** 是否强制：服务端 force 或低于最低支持版本 */
    val isForced: Boolean get() = force || (minCode > 0 && currentCode < minCode)
}
