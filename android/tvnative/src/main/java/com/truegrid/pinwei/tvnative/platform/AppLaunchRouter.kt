package com.truegrid.pinwei.tvnative.platform

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
 * 2. launchTarget —— 三策略调起，任何异常无感降级为"复制片名 + 启动主界面"；
 *    全程显式调起 setPackage，禁止 createChooser / 无约束隐式 intent（A10.1 真机截图根因）。
 *
 * 零敏感权限：调用方 Manifest 已声明 <queries> 白名单 + MEDIA_PLAY_FROM_SEARCH / ACTION_SEARCH intent。
 */
object AppLaunchRouter {

    /** 仅返回本机已安装的目标；查询在 IO 线程做（老盒子 PackageManager 扫描较慢） */
    suspend fun getInstalledTargets(
        context: Context,
        configs: List<AppTargetConfig>,
    ): List<InstalledAppAction> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val installed = mutableListOf<InstalledAppAction>()

        // 1) 白名单命中：取第一个已装的派生包名
        for (cfg in configs) {
            val matched = cfg.packageCandidates.firstOrNull { isInstalled(pm, it) }
            if (matched != null) {
                installed += InstalledAppAction(
                    id = cfg.id,
                    displayName = cfg.displayName,
                    resolvedPackage = matched,
                    strategy = cfg.strategy,
                    uriTemplates = cfg.uriTemplates,
                    category = cfg.category,
                    supportsImdb = cfg.supportsImdb,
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
                discovered[pkg] = action
            }
        }
        for ((pkg, action) in discovered) {
            val label = try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            } catch (e: Exception) {
                pkg
            }
            installed += InstalledAppAction(
                id = "dynamic_$pkg",
                displayName = label,
                resolvedPackage = pkg,
                strategy = LaunchStrategy.MEDIA_PLAY_SEARCH,
                uriTemplates = emptyList(),
                category = TargetCategory.PLAYER,
                supportsImdb = false,
                discoveredVia = action,
            )
        }

        // 3) 稳定排序：分区 A 在前，区内按 priority 降序（非商业，仅可达性）
        val byPriority = installed.sortedByDescending { it.priorityOf(configs) }
        buildList {
            addAll(byPriority.filter { it.category == TargetCategory.LEGAL })
            addAll(byPriority.filter { it.category == TargetCategory.PLAYER })
        }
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
     * 执行单机跨应用跳转；任何异常自动降级为"复制片名 + 启动应用"。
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
    ): LaunchResult = try {
        when (target.strategy) {
            LaunchStrategy.DEEP_LINK_URI ->
                launchDeepLink(context, target, titleQuery, imdbId, mediaType, affiliate)
            LaunchStrategy.MEDIA_PLAY_SEARCH ->
                launchMediaSearch(context, target, titleQuery)
            LaunchStrategy.CLIPBOARD_AND_LAUNCH ->
                fallbackCopyAndOpen(context, target, titleQuery)
        }
    } catch (e: Exception) {
        fallbackCopyAndOpen(context, target, titleQuery)
    }

    private fun launchDeepLink(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
        imdbId: String?,
        mediaType: String,
        affiliate: String,
    ): LaunchResult {
        // 候选 URI 逐个 try：IMDb 直达优先（有 imdb_id 时先排含 {imdb_id} 的模板）
        val ordered = if (!imdbId.isNullOrBlank() && target.supportsImdb) {
            target.uriTemplates.sortedByDescending { it.contains("{imdb_id}") }
        } else {
            target.uriTemplates.filterNot { it.contains("{imdb_id}") }
        }
        for (template in ordered) {
            if (template.contains("{imdb_id}") && imdbId.isNullOrBlank()) continue
            val uriStr = template
                .replace("{query}", Uri.encode(titleQuery))
                .replace("{imdb_id}", imdbId.orEmpty())
                .replace("{type}", if (mediaType == "tv") "series" else "movie")
                .replace("{affiliate}", affiliate)
                .replace("{id}", "")   // gti/id 无数据时置空，模板退化为首页
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                setPackage(target.resolvedPackage)   // 显式调起，杜绝系统列出无关应用
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                return LaunchResult.DirectOpened
            } catch (e: Exception) {
                // 该 Activity 未导出/无处理器 → 下一个候选
            }
        }
        return fallbackCopyAndOpen(context, target, titleQuery)
    }

    private fun launchMediaSearch(
        context: Context,
        target: InstalledAppAction,
        titleQuery: String,
    ): LaunchResult {
        // 白名单壳默认走 MEDIA_PLAY_FROM_SEARCH；动态发现时仅命中 ACTION_SEARCH 的壳
        // 改用其声明的意图调起，否则会因无处理器而失败（建议版 v2.0 第二层）。
        val action = if (target.discoveredVia == Intent.ACTION_SEARCH)
            Intent.ACTION_SEARCH
        else
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH
        val intent = Intent(action).apply {
            setPackage(target.resolvedPackage)   // 显式约束目标
            putExtra(SearchManager.QUERY, titleQuery)
            if (action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            LaunchResult.DirectOpened
        } catch (e: Exception) {
            fallbackCopyAndOpen(context, target, titleQuery)
        }
    }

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
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
            // 大白话提示（附件文案铁律）
            Toast.makeText(
                context,
                "已复制《$titleQuery》，打开${target.displayName}后直接粘贴就能搜",
                Toast.LENGTH_LONG,
            ).show()
            LaunchResult.OpenedWithClipboard
        } catch (e: Exception) {
            LaunchResult.Failed
        }
    }
}
