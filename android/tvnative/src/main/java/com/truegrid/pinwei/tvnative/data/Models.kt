package com.truegrid.pinwei.tvnative.data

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
) {
    /** 评分展示：优先豆瓣，其次 vote_avg */
    val scoreText: String
        get() = when {
            douban != null && douban > 0 -> "豆瓣 ${String.format("%.1f", douban)}"
            voteAvg != null && voteAvg > 0 -> "${scoreSrc ?: "评分"} ${String.format("%.1f", voteAvg)}"
            else -> ""
        }

    val metaLine: String
        get() = buildList {
            year?.let { add(it.toString()) }
            workType?.let { add(typeLabel(it)) }
            runtime?.let { if (it > 0) add("${it}分钟") }
        }.joinToString(" · ")

    private fun typeLabel(t: String) = when (t) {
        "movie" -> "电影"
        "series" -> "剧集"
        "anime" -> "动画"
        "variety" -> "综艺"
        else -> t
    }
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

/** 首页分区：把一批作品聚合成一行 */
data class ContentRow(
    val title: String,
    val items: List<WorkItem>,
)
