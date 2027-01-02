package com.truegrid.pinwei.tvnative.platform

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.MediaStore
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 单机跨应用唤起路由（设计书 A10 v2.9 / 附件 v2.0 InternationalAppRouter）。
 *
 * 职责：
 * 1. getInstalledTargets —— 仅返回本机已装目标（未装过滤、绝不引导安装），
 *    并动态补充声明了 MEDIA_PLAY_FROM_SEARCH / ACTION_SEARCH 的未知壳包名（TVBox 派生）。
 *    真实应用名/图标取自系统 PackageManager，与电视桌面显示完全一致（本轮修复）。
 * 2. launchTarget —— 智能选路三策略（本轮增强"免粘贴"）：
 *    - 带词深链（{query}/{imdb_id}）优先，直达应用搜索结果页；
 *    - 无带词深链时，优先用本机探测到的搜索意图（ACTION_SEARCH / MEDIA_PLAY_FROM_SEARCH）带词直达；
 *    - 两者都不具备（开首页型 / 纯本地播放器）才降级"开首页 + 复制片名 + 提示粘贴"。
 *    全程显式调起 setPackage，禁止 createChooser / 无约束隐式 intent（A10.1 真机截图根因）。
 *
 * 零敏感权限：调用方 Manifest 已声明 <queries> 白名单 + MEDIA_PLAY_FROM_SEARCH / ACTION_SEARCH intent。
 */
object AppLaunchRouter {

    /**
     * 启动外部应用，并让它压入「品味」所在的 task 栈——这样用户在目标应用按返回键
     * 会回到品味，而不是掉到桌面。
     *
     * 关键：绝不加 FLAG_ACTIVITY_NEW_TASK。该 flag 会让目标进入独立 task，按返回即回桌面。
     * 仅在 context 不是 Activity（例如 Application 上下文）时才补该 flag，否则
     * startActivity 会抛 "Calling startActivity() from outside of an Activity context"。
     *
     * 注意（诚实边界）：目标应用若在自身 Manifest 声明了 singleTask / singleInstance，
     * 系统仍会为其单开 task，返回行为由目标应用决定，客户端无法覆盖——需真机按应用验证。
     */
    private fun startExternal(context: Context, intent: Intent) {
        if (context !is android.app.Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** 仅返回本机已安装的目标；查询在 IO 线程做（老盒子 PackageManager 扫描较慢） */
    suspend fun getInstalledTargets(
        context: Context,
        configs: List<AppTargetConfig>,
    ): List<InstalledAppAction> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val installed = mutableListOf<InstalledAppAction>()

        // 1) 白名单命中：取第一个已装的派生包名；真实名/图标从系统读，与桌面一致
        for (cfg in configs) {
            val matched = cfg.packageCandidates.firstOrNull { isInstalled(pm, it) }
            if (matched != null) {
                installed += buildAction(pm, context, cfg, matched)
            }
        }

        // 1.5) 029-A：按平台搜索深链 scheme 动态发现白名单未收录的第三方 B站 / YouTube 客户端，
        //      归入对应平台分组并复用带词深链（用户选平台即可自动填关键词拉起，无需手填）。
        //      仅探测 Manifest <queries> 声明的 scheme，不申请 QUERY_ALL_PACKAGES。
        val platformDeepLinks = listOf(
            Triple("bilibili", "bilibili", "bilibili://search?keyword={query}"),
            Triple("youtube", "vnd.youtube", "vnd.youtube://results?search_query={query}"),
        )
        for ((platform, scheme, template) in platformDeepLinks) {
            val handlers = try {
                pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("$scheme://")), 0)
            } catch (e: Exception) {
                emptyList()
            }
            for (info in handlers) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName) continue
                if (installed.any { it.resolvedPackage == pkg }) continue
                val meta = resolveMeta(pm, context, pkg)
                if (!isLocalNasApp(pkg, meta.label) && isJunkApp(pkg, meta.label)) continue
                installed += InstalledAppAction(
                    id = platform,
                    displayName = meta.label,
                    appLabel = meta.label,
                    appIcon = meta.icon,
                    resolvedPackage = pkg,
                    strategy = LaunchStrategy.DEEP_LINK_URI,
                    uriTemplates = listOf(template),
                    category = if (platform == "youtube") TargetCategory.YOUTUBE else TargetCategory.BILIBILI,
                    supportsImdb = false,
                    searchIntent = Intent.ACTION_VIEW,
                    hasKeywordDeeplink = true,
                )
            }
        }

        // 2) 动态补充：声明了标准媒体搜索协议的未知应用（TVBox 派生壳等），按包名去重。
        //    建议版 v2.0 第二层：MEDIA_PLAY_FROM_SEARCH 与 ACTION_SEARCH 两个意图都查，
        //    覆盖"只声明 SEARCH 不声明 MEDIA_PLAY"的国产播放器/派生壳。
        //    同一包同时命中两者时以先查到的 MEDIA_PLAY 为准（记录命中意图供调起对应用）。
        val discovered = LinkedHashMap<String, String>()  // packageName -> 命中的 intent action
        for (action in listOf(
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH,
            Intent.ACTION_SEARCH,
        )) {
            val resolved = try {
                pm.queryIntentActivities(Intent(action), 0)
            } catch (e: Exception) {
                emptyList()
            }
            for (info in resolved) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName) continue
                if (discovered.containsKey(pkg)) continue          // 先查到的优先（MEDIA_PLAY）
                if (installed.any { it.resolvedPackage == pkg }) continue  // 白名单已命中
                // 真机反馈：全景浏览器 / com.android.ct* 等纯网页浏览器、系统组件被
                // ACTION_SEARCH 捞进来，它们与看片无关——排除。
                // 但 ES文件浏览器 / 文件管理器 / nPlayer 等是 NAS 用户访问本地/局域网
                // 片源的正道（用户真机反馈"用户有个 nas 库怎么搞"），不可一刀切删除：
                // 命中"本地/NAS 片库"特征的直接放行（即使 label 含"浏览器"），
                // 其余无关应用才过垃圾过滤。顺序不能反，否则 ES文件浏览器会被误杀。
                val meta = resolveMeta(pm, context, pkg)
                if (!isLocalNasApp(pkg, meta.label) && isJunkApp(pkg, meta.label)) continue
                discovered[pkg] = action
            }
        }
        for ((pkg, action) in discovered) {
            val meta = resolveMeta(pm, context, pkg)
            // 动态发现的应用分两类：本地/NAS 片库（文件管理器/本地播放器）归 LOCAL，
            // 其余（聚合搜索壳）归 PLAYER。这样 NAS 用户能在"本地·NAS 片库"找到入口。
            val category = if (isLocalNasApp(pkg, meta.label)) TargetCategory.LOCAL
                           else TargetCategory.PLAYER
            installed += InstalledAppAction(
                id = "dynamic_$pkg",
                displayName = meta.label,
                appLabel = meta.label,
                appIcon = meta.icon,
                resolvedPackage = pkg,
                strategy = LaunchStrategy.MEDIA_PLAY_SEARCH,
                uriTemplates = emptyList(),
                category = category,
                supportsImdb = false,
                discoveredVia = action,
                searchIntent = action,
                hasKeywordDeeplink = false,
            )
        }

        // 3) 稳定排序：在线平台（含 YouTube / B站两族）在前，本地/NAS 片库居中，聚合播放器殿后；
        //    区内按 priority 降序。「去哪看」仍按这三组展示，YouTube 系不再标为正版平台（2.62-29）。
        val byPriority = installed.sortedByDescending { it.priorityOf(configs) }
        return@withContext buildList {
            addAll(byPriority.filter {
                it.category in setOf(TargetCategory.LEGAL, TargetCategory.YOUTUBE, TargetCategory.BILIBILI)
            })
            addAll(byPriority.filter { it.category == TargetCategory.LOCAL })
            addAll(byPriority.filter { it.category == TargetCategory.PLAYER })
        }
    }

    /** 用规则表配置 + 本机真实元数据构建一个已装目标 */
    private fun buildAction(
        pm: PackageManager,
        context: Context,
        cfg: AppTargetConfig,
        pkg: String,
    ): InstalledAppAction {
        val meta = resolveMeta(pm, context, pkg)
        val keywordDeeplink = cfg.uriTemplates.any {
            it.contains("{query}") || it.contains("{imdb_id}")
        }
        return InstalledAppAction(
            id = cfg.id,
            displayName = cfg.displayName,
            appLabel = meta.label,
            appIcon = meta.icon,
            resolvedPackage = pkg,
            strategy = cfg.strategy,
            uriTemplates = cfg.uriTemplates,
            category = cfg.category,
            supportsImdb = cfg.supportsImdb,
            searchIntent = probeSearchIntent(pm, pkg),
            hasKeywordDeeplink = keywordDeeplink,
        )
    }

    /** 读取系统真实应用名与图标（与桌面一致）；失败回落包名 / null */
    private data class AppMeta(val label: String, val icon: Drawable?)

    private fun resolveMeta(pm: PackageManager, context: Context, pkg: String): AppMeta {
        val label = try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
        val icon = try {
            pm.getApplicationIcon(pkg)
        } catch (e: Exception) {
            null
        }
        return AppMeta(label, icon)
    }

    /**
     * 动态发现 Stage 2 的"本地 / NAS 片库"识别（正向白名单，命中即保留并归类 LOCAL）。
     *
     * 背景（用户真机反馈）："ES文件浏览器又不能播放，用户有个 nas 库怎么搞"——
     * ES文件浏览器 / 文件管理器 / nPlayer / Kodi / Emby 等虽然不能在线搜片，
     * 却是 NAS 用户访问 SMB/WebDAV/本地目录片源的正道，绝不能当垃圾过滤掉。
     *
     * 策略：包名 + label 关键词（大小写不敏感）。只作用于动态发现；
     * 白名单里手工确认过的目标不经过此函数。此判断优先于 [isJunkApp]——
     * "ES文件浏览器"含"浏览器"但含"文件"，必须先被这里救回，归 LOCAL。
     */
    private fun isLocalNasApp(pkg: String, label: String): Boolean {
        val hay = "$pkg $label".lowercase()
        val localKeywords = listOf(
            // 文件管理器 / 文件浏览器（NAS 访问入口）
            "esfile", "estrongs", "filemanager", "file_manager", "filebrowser",
            "explorer", "文件管理", "文件浏览", "文件", "目录", "本地磁盘",
            // 本地播放器 / 媒体中心
            "nplayer", "vlc", "videolan", "mxplayer", "mx player", "kodi", "xbmc",
            "emby", "jellyfin", "plex", "nova", "potplayer", "本地播放", "本地视频",
            // NAS / 局域网协议
            "nas", "smb", "webdav", "ftp", "dlna", "局域网", "网络邻居", "共享",
        )
        return localKeywords.any { hay.contains(it) }
    }

    /**
     * 动态发现 Stage 2 的"纯垃圾"过滤（负向黑名单，命中即排除）。
     *
     * 只有与看片完全无关的纯网页浏览器、系统组件才排除：全景浏览器、Chrome、
     * com.android.ct*、系统桌面、设置、输入法、相机相册等。
     * 注意：本函数在 [isLocalNasApp] 之后调用，本地/NAS 类已被救回，不会误伤。
     */
    private fun isJunkApp(pkg: String, label: String): Boolean {
        val hay = "$pkg $label".lowercase()
        val junkKeywords = listOf(
            // 纯网页浏览器
            "browser", "chrome", "chromium", "firefox", "webview", "浏览器", "上网",
            "quark", "ucbrowser", "miuibrowser", "samsungbrowser", "edge", "全景",
            // 系统组件 / 启动器 / 应用商店
            "launcher", "settings", "setting", "systemui", "inputmethod", "ime",
            "packageinstaller", "permission", "android.ct", "playstore", "vending",
            "桌面", "设置", "输入法", "应用商店", "应用市场", "管家", "清理",
            // 内容无关应用
            "camera", "gallery", "photo", "music", "calendar", "contact", "clock",
            "相机", "相册", "日历", "通讯录", "时钟", "录音",
        )
        return junkKeywords.any { hay.contains(it) }
    }

    /**
     * 探测本机该包声明了哪个搜索意图——智能选路的关键：
     * 即使规则表里某应用写的是"开首页深链"，只要它本机声明了 ACTION_SEARCH /
     * MEDIA_PLAY_FROM_SEARCH，就能带词直达其搜索页，省掉用户粘贴。
     * 需 <queries> 已按 intent 声明包可见性（本工程 Manifest 已声明两种 intent）。
     */
    private fun probeSearchIntent(pm: PackageManager, pkg: String): String? {
        for (action in listOf(
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH,
            Intent.ACTION_SEARCH,
        )) {
            try {
                val probe = Intent(action).setPackage(pkg)
                if (!pm.queryIntentActivities(probe, 0).isNullOrEmpty()) return action
            } catch (e: Exception) {
                // 继续探测下一个意图
            }
        }
        return null
    }

    private fun InstalledAppAction.priorityOf(configs: List<AppTargetConfig>): Int =
        configs.firstOrNull { it.id == this.id }?.priority ?: 1

    private fun isInstalled(pm: PackageManager, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    } catch (e: Exception) {
        false
    }

    /**
     * 执行单机跨应用跳转；智能选路 + 任何异常自动降级为"复制片名 + 启动应用"。
     * @param titleQuery 片名（优先英文原名/目标语言片名，由调用方决定）
     * @param imdbId 可选 IMDb ID（如 tt1375666），Stremio 直达用
     * @param mediaType movie / tv
     * @param affiliate 联盟追踪参数串（如 "&tag=xxx"），默认空不追踪
     */
    fun launchTarget(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
        imdbId: String? = null,
        mediaType: String = "movie",
        affiliate: String = "",
    ): LaunchResult {
        return try {
        // ① 带词深链：{imdb_id} 或 {query} 直达搜索/详情页（最佳，全自动）
        if (target.hasKeywordDeeplink) {
            val r = launchDeepLink(context, target, titleQuery, imdbId, mediaType, affiliate)
            if (r == LaunchResult.DirectOpened) return r
        }

        // ② 探测到搜索意图：用本机真实声明的意图带词直达（覆盖"开首页型"应用，提升免粘贴）
        if (target.searchIntent != null) {
            val r = launchMediaSearch(context, target, titleQuery, target.searchIntent)
            if (r == LaunchResult.DirectOpened) return r
        }

        // ③ 策略自带 MEDIA_PLAY_SEARCH 但未探测到（探测受 <queries> 限制时兜底尝试）
        if (target.strategy == LaunchStrategy.MEDIA_PLAY_SEARCH) {
            val r = launchMediaSearch(context, target, titleQuery, null)
            if (r == LaunchResult.DirectOpened) return r
        }

        // ④ 开首页深链（无词）：至少把目标应用打开，再走剪贴板兜底
        if (target.strategy == LaunchStrategy.DEEP_LINK_URI && target.uriTemplates.isNotEmpty()) {
            openHome(context, target, titleQuery, affiliate)
            return fallbackCopyAndOpen(context, target, titleQuery)
        }

        // ⑤ 纯本地播放器 / 无能力：复制片名 + 启动主界面
        fallbackCopyAndOpen(context, target, titleQuery)
        } catch (e: Exception) {
            fallbackCopyAndOpen(context, target, titleQuery)
        }
    }

    /** 带词深链：逐个 try 候选模板（IMDb 直达优先），成功返回 DirectOpened */
    private fun launchDeepLink(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
        imdbId: String?,
        mediaType: String,
        affiliate: String,
    ): LaunchResult {
        // 只保留带词模板（{query}/{imdb_id}）；裸首页 scheme 一律交 openHome 兜底，
        // 绝不让它抢先 startActivity() "成功"而掩盖带词搜索能力——这是很多平台掉到 60 分的根因。
        val keywordTemplates = target.uriTemplates.filter {
            it.contains("{query}") || it.contains("{imdb_id}")
        }
        val ordered = if (!imdbId.isNullOrBlank() && target.supportsImdb) {
            keywordTemplates.sortedByDescending { it.contains("{imdb_id}") }
        } else {
            keywordTemplates
        }
        for (template in ordered) {
            if (template.contains("{imdb_id}") && imdbId.isNullOrBlank()) continue
            val uriStr = template
                .replace("{query}", Uri.encode(titleQuery))
                .replace("{imdb_id}", imdbId.orEmpty())
                .replace("{type}", if (mediaType == "tv") "series" else "movie")
                .replace("{affiliate}", affiliate)
                .replace("{id}", "")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                setPackage(target.resolvedPackage)
            }
            try {
                startExternal(context, intent)
                return LaunchResult.DirectOpened
            } catch (e: Exception) {
                // 该 Activity 未导出/无处理器 → 下一个候选
            }
        }
        return LaunchResult.Failed
    }

    /** 标准搜索意图带词直达；forcedAction 非空时用它（本机探测结果），否则按策略推断 */
    private fun launchMediaSearch(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
        forcedAction: String?,
    ): LaunchResult {
        val action = forcedAction
            ?: if (target.discoveredVia == Intent.ACTION_SEARCH)
                Intent.ACTION_SEARCH
            else
                MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
        val intent = Intent(action).apply {
            setPackage(target.resolvedPackage)
            putExtra(SearchManager.QUERY, titleQuery)
            if (action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            }
        }
        return try {
            startExternal(context, intent)
            LaunchResult.DirectOpened
        } catch (e: Exception) {
            LaunchResult.Failed
        }
    }

    /** 无词深链：只把应用首页打开（失败静默，交后续剪贴板兜底） */
    private fun openHome(context: Context, target: InstalledAppAction, titleQuery: String, affiliate: String) {
        for (template in target.uriTemplates) {
            val uriStr = template
                .replace("{query}", "")
                .replace("{imdb_id}", "")
                .replace("{affiliate}", affiliate)
                .replace("{id}", "")
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                setPackage(target.resolvedPackage)
            }
            try {
                startExternal(context, intent)
                return
            } catch (e: Exception) {
                // 下一个候选
            }
        }
    }

    /** 兜底：复制片名 + 启动应用主界面（纯本地播放器唯一可行路径） */
    private fun fallbackCopyAndOpen(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
    ): LaunchResult {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("title", titleQuery))
        val launchIntent = try {
            context.packageManager.getLaunchIntentForPackage(target.resolvedPackage)
        } catch (e: Exception) {
            null
        } ?: return LaunchResult.Failed
        return try {
            startExternal(context, launchIntent)
            Toast.makeText(
                context,
                "已复制《$titleQuery》，打开${target.appLabel}后直接粘贴就能搜",
                Toast.LENGTH_LONG,
            ).show()
            LaunchResult.OpenedWithClipboard
        } catch (e: Exception) {
            LaunchResult.Failed
        }
    }
}
