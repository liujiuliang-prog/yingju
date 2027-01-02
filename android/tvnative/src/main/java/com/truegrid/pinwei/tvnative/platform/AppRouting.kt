package com.truegrid.pinwei.tvnative.platform

import android.graphics.drawable.Drawable

/**
 * 跨应用唤起配置模型（设计书 A10 v2.9 / 附件《跨应用唤起与导流设计书 v2.0》）。
 * 单机闭环：本机 App 跳本机 App；仅展示本机已装，未装隐藏、不引导安装。
 *
 * 零敏感权限：Manifest <queries> 白名单 + MEDIA_PLAY_FROM_SEARCH 动态探测，
 * 不申请 QUERY_ALL_PACKAGES（Google Play 审核红线）。
 */

/** 调起策略：官方/专属 URI → 标准媒体搜索协议 → 复制片名+启动主界面 */
enum class LaunchStrategy {
    DEEP_LINK_URI,
    MEDIA_PLAY_SEARCH,
    CLIPBOARD_AND_LAUNCH,
}

/**
 * 分区：
 * - LEGAL 正版在线平台（带片名去在线搜片）
 * - PLAYER 本机聚合搜索应用（TVBox/Stremio/影视仓等，带片名搜聚合片库）
 * - LOCAL  本地 / NAS 片库（Kodi/Emby/Jellyfin/Plex/VLC/MX/ES文件浏览器/nPlayer 等，
 *           打开应用访问用户自己的本地或局域网片源——NAS 用户的核心入口，不可当垃圾过滤）
 *
 * 背景：真机反馈"ES文件浏览器不能播放"——它在在线平台确实搜不了片，但对 NAS 用户
 * 却是访问 SMB/WebDAV/本地目录的正道。故由"一刀切过滤"改为"三分类、各标用途"。
 */
/**
 * 2.62-27 / 2.62-29：片花/影评只列 YouTube 客户端 + 哔哩哔哩客户端两族；
 * YOUTUBE / BILIBILI 不归入「正版平台」语义，「去哪看」展示时仍并入在线平台组（全量三组不变）。
 */
enum class TargetCategory { LEGAL, PLAYER, LOCAL, YOUTUBE, BILIBILI }

/**
 * 一个目标应用的配置。
 * @param uriTemplates 深链候选（按序 try，占位符 {query}/{imdb_id}/{type}/{affiliate}）
 * @param packageCandidates 同一应用的多个派生包名（TVBox 系列）
 * @param region 版权地区白名单（ISO 国家码，空=全球通用）；当前不做强过滤，预留
 * @param priority 稳定排序权重（非商业，仅可达性）
 */
data class AppTargetConfig(
    val id: String,
    val displayName: String,
    val packageCandidates: List<String>,
    val strategy: LaunchStrategy,
    val category: TargetCategory,
    val uriTemplates: List<String> = emptyList(),
    val queryKey: String? = null,          // MEDIA_PLAY_SEARCH 时自定义 QUERY key（默认 SearchManager.QUERY）
    val region: List<String> = emptyList(),
    val priority: Int = 0,
    val supportsImdb: Boolean = false,     // URI 含 {imdb_id} 时置 true，优先传 imdb_id 直达
)

/** 探测到的本机已装目标 */
data class InstalledAppAction(
    val id: String,
    /** 规则表内置名（内部埋点/去重标识用，不直接上屏） */
    val displayName: String,
    /** 系统真实应用名（取自 PackageManager.getApplicationLabel）——与电视桌面一致，上屏用这个 */
    val appLabel: String = displayName,
    /** 系统真实应用图标（取自 PackageManager.getApplicationIcon）；null 时 UI 回落首字占位 */
    val appIcon: Drawable? = null,
    val resolvedPackage: String,
    val strategy: LaunchStrategy,
    val uriTemplates: List<String>,
    val category: TargetCategory,
    val supportsImdb: Boolean,
    /** 动态发现时命中的 intent action；仅命中 ACTION_SEARCH 的壳需用该意图调起（建议版 v2.0 第二层） */
    val discoveredVia: String? = null,
    /** 本机探测到该包声明的搜索意图（值=命中的 action），供智能选路判断"能否带词直达" */
    val searchIntent: String? = null,
    /** 该包是否声明了带关键词的深链能力（规则表 uriTemplates 含 {query} 或 {imdb_id}） */
    val hasKeywordDeeplink: Boolean = false,
)

/** 唤起结果（埋点/UI 反馈用） */
sealed class LaunchResult {
    data object DirectOpened : LaunchResult()
    data object OpenedWithClipboard : LaunchResult()
    data object Failed : LaunchResult()
}

/** 服务端可下发的规则表；客户端缓存，失败回落内置默认 */
data class AppRoutingRules(
    val version: Int,
    val targets: List<AppTargetConfig>,
)

/**
 * 内置默认规则表（国际版，附件 v2.0 包名矩阵）。
 * - tvnative 为独立包名国际版包，内置全量白名单（含 Kodi/Stremio/TVBox）；
 *   不涉及 cn 包冲突（cn 是 WebView 壳 app 模块的 flavor，与本包无关）。
 * - 联盟 tag= 做成 {affiliate} 占位，默认空（配置下发才启用），不默认追踪。
 * - deep link 为公开社区/官方文档核对，非平台承诺；逐个 try、失败无感降级。
 */
object DefaultAppRules {
    val rules = AppRoutingRules(
        version = 1,
        targets = listOf(
            // ===== 分区 A：本机已装正版流媒体 =====
            AppTargetConfig(
                "netflix", "Netflix",
                listOf("com.netflix.ninja", "com.netflix.mediaclient"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                // 带词搜索深链在前：nflx:// 裸 scheme 在 TV 端常只开主菜单（社区实测），
                // 放最后仅作 openHome 兜底，避免它抢先"成功"掩盖带词能力。
                uriTemplates = listOf("nflx://www.netflix.com/search?q={query}", "netflix://"),
                priority = 10,
            ),
            AppTargetConfig(
                "prime", "Prime Video",
                listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("https://app.primevideo.com{affiliate}", "https://app.primevideo.com/detail?gti={id}{affiliate}"),
                priority = 9,
            ),
            AppTargetConfig(
                "disney", "Disney+",
                listOf("com.disney.disneyplus"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("https://www.disneyplus.com", "disneyplus://"),
                priority = 8,
            ),
            AppTargetConfig(
                "max", "Max",
                listOf("com.wbd.stream", "com.hbo.hbonow"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("https://play.max.com", "hbomax://deeplink"),
                priority = 7,
            ),
            AppTargetConfig(
                "appletv", "Apple TV",
                listOf("com.apple.atve.androidtv.appletv", "com.apple.atve.sony.appletv"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("https://tv.apple.com"),
                priority = 6,
            ),
            AppTargetConfig(
                "hulu", "Hulu",
                listOf("com.hulu.livingroomplus", "com.hulu.plus"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("https://www.hulu.com"),
                priority = 5,
            ),
            AppTargetConfig(
                "youtube", "YouTube",
                // 029：含第三方 TV 客户端 SmartTube（稳定/测试版包名经核实）；
                // 2.69.0：补 TizenTube Cobalt（第三方开源 YouTube 客户端，包名经 APK/仓库核实）。
                listOf("com.google.android.youtube.tv", "com.google.android.youtube",
                    "com.teamsmart.videomanager.tv", "com.teamsmart.videomanager.tv.beta",
                    "io.gh.reisxd.tizentube.cobalt"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.YOUTUBE,
                uriTemplates = listOf("vnd.youtube://results?search_query={query}"),
                priority = 20,   // 墙外可达优先
            ),
            AppTargetConfig(
                "crunchyroll", "Crunchyroll",
                listOf("com.crunchyroll.crunchyroid"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("crunchyroll://"),
                priority = 3,
            ),
            AppTargetConfig(
                "tubi", "Tubi",
                listOf("com.tubitv"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LEGAL,
                priority = 2,
            ),
            AppTargetConfig(
                "pluto", "Pluto TV",
                listOf("tv.pluto.android"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LEGAL,
                priority = 2,
            ),
            // 国内正版（TV 端常见包名，按词能力待真机验，走开首页兜底）
            AppTargetConfig(
                "bilibili", "哔哩哔哩",
                // 含第三方 B站 TV 客户端（bbll/防屏蔽版/Blbl），服务端规则表下发一致（002）
                // 2.69.0：补 BBLL fix（包名 com.bbll.fix，经 release APK 核实；该客户端不声明 bilibili://，只能走白名单）
                listOf("tv.danmaku.bili", "com.bilibili.tv", "tv.danmaku.bilibilihd",
                    "com.xx.blbl", "com.V2.blb5", "blbl.cat3399", "com.bbll.fix"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.BILIBILI,
                uriTemplates = listOf("bilibili://search?keyword={query}", "bilibili://"),
                priority = 19,   // 墙内可达优先
            ),
            AppTargetConfig(
                "iqiyi", "爱奇艺",
                listOf("com.qiyi.video", "com.qiyi.video.overlay"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("qiyi-iphone://"),
                priority = 4,
            ),
            AppTargetConfig(
                "tencent", "腾讯视频",
                listOf("com.tencent.qqlive"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("tenvideo://"),
                priority = 4,
            ),
            AppTargetConfig(
                "youku", "优酷",
                listOf("com.youku.phone"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("youku://"),
                priority = 4,
            ),
            AppTargetConfig(
                "mango", "芒果TV",
                listOf("com.hunantv.imgo.activity"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LEGAL,
                uriTemplates = listOf("mgtv://"),
                priority = 4,
            ),

            // ===== 分区 B：本机已装通用播放器 / 媒体中心 =====
            AppTargetConfig(
                "stremio", "Stremio",
                listOf("com.stremio.one"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.PLAYER,
                // 028：对齐 Stremio 官方 deep link（stremio-addon-sdk docs）：
                //   搜索 stremio:///search?search={query}
                //   详情 stremio:///detail/{type}/{id}/{videoId}，电影 videoId=id（同 imdb_id）。
                //   旧模板缺第 4 段 videoId 真机可能不生效，已修正；剧集季集未知，仍走搜索兜底。
                uriTemplates = listOf(
                    "stremio:///detail/movie/{imdb_id}/{imdb_id}",
                    "stremio:///search?search={query}",
                ),
                supportsImdb = true,   // IMDb ID 直达加分项（后端补 imdb_id 并部署后生效，见 028-C）
                priority = 20,
            ),
            AppTargetConfig(
                "kodi", "Kodi",
                listOf("org.xbmc.kodi"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LOCAL,
                priority = 10,          // 无搜索插件时自动降级剪贴板
            ),
            // TVBox 系（开源聚合壳，派生包名极多）：原版 osc + 主流分支 tk/bh/jun 等。
            // 硬编码永远追不全长尾 → 真正兜底是 MEDIA_PLAY_FROM_SEARCH 动态发现 + 服务端规则表热更新。
            AppTargetConfig(
                "tvbox", "TVBox",
                listOf(
                    "com.github.tvbox.osc",       // 原版 / 臧总系
                    "com.github.tvbox.osc.tk",    // takagen99 系（实测常见）
                    "com.github.tvbox.osc.bh",
                    "com.github.tvbox.osc.jun",   // Gitee tvbox-osc 分支
                ),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.PLAYER,
                priority = 15,          // 墙内聚合搜索可达优先
            ),
            // OK影视 / FongMi影视：同一包名 com.fongmi.android.tv（CatVod 生态，TV+手机通吃）
            AppTargetConfig(
                "oktv", "OK影视",
                listOf("com.fongmi.android.tv"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.PLAYER,
                priority = 15,
            ),
            // 影视仓：伪装包名 com.huawei.himovceie（装成华为应用名，实测源清单核对）；
            // 也有基于 osc 原版的编译版。⚠️ 伪装包名写入白名单较敏感，真机核对后再定稿。
            AppTargetConfig(
                "ysc", "影视仓",
                listOf("com.huawei.himovceie", "com.ysc.video"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.PLAYER,
                priority = 14,
            ),
            AppTargetConfig(
                "plex", "Plex",
                listOf("com.plexapp.android"),
                LaunchStrategy.DEEP_LINK_URI, TargetCategory.LOCAL,
                uriTemplates = listOf("plex://search?query={query}"),
                priority = 8,
            ),
            AppTargetConfig(
                "emby", "Emby",
                listOf("tv.emby.embyatv", "com.mb.android"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LOCAL,
                priority = 7,
            ),
            AppTargetConfig(
                "jellyfin", "Jellyfin",
                listOf("org.jellyfin.androidtv", "org.jellyfin.mobile"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LOCAL,
                priority = 7,
            ),
            AppTargetConfig(
                "nova", "Nova Player",
                listOf("org.courville.nova"),
                LaunchStrategy.MEDIA_PLAY_SEARCH, TargetCategory.LOCAL,
                priority = 5,
            ),
            AppTargetConfig(
                "vlc", "VLC",
                listOf("org.videolan.vlc"),
                LaunchStrategy.CLIPBOARD_AND_LAUNCH, TargetCategory.LOCAL,
                priority = 3,
            ),
            AppTargetConfig(
                "mxplayer", "MX Player",
                listOf("com.mxtech.videoplayer.ad", "com.mxtech.videoplayer.pro"),
                LaunchStrategy.CLIPBOARD_AND_LAUNCH, TargetCategory.LOCAL,
                priority = 3,
            ),
        ),
    )
}
