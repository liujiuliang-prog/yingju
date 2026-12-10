# 影视荐 · 少而精优选订阅说明（2026-12-06 实测版）

订阅地址：`https://yingju-web.pages.dev/yj_sources.json`

这份文件是给你**现有的影视仓 / FongMi 直接导入**用的，只做两件事：
1. 提供 10 个实测精确、播放线路互不重复的播放源；
2. 带一个影视荐插件，负责热播 / 榜单 / 精细筛选 / 详情（发现层）。

不需要编译 APK，不需要 jar，导入由你自己完成。

## 实测过程

| 阶段 | 数量 | 说明 |
|---|---|---|
| 你给的订阅 | 6 个 | 游魂 dc/yh、AnotherDS、小盒子 dc/DC.txt、拾光 dc.txt |
| 二级订阅 | 87 个 | 游魂/AnotherDS 已失效，其余三个列表有效 |
| 候选 API | 135 个 | 从二级订阅里提取 `api.php/provide/vod` |
| list + 搜索通过 | 42 个 | 每个源测 `ac=list` 和 3 个片名 |
| 播放线路去重 | 15 组 | 按 `ac=detail` 返回的真实播放域名分组 |
| **最终收录** | **10 个源 + 1 插件** | 每组只留 1 个，优先 HTTPS |

测试片名：**欢迎来龙餐馆 / 半泽直树 / 盗梦空间**，收录的 10 个源都是 3/3 精确命中。

## 收录的 10 个源（播放线路互不重复）

| 站点 | 接口 | 播放线路 |
|---|---|---|
| 新浪 | `https://api.xinlangapi.com/xinlangapi.php/provide/vod/` | play.xluuss.com |
| 光速 | `https://api.guangsuapi.com/api.php/provide/vod/` | v.gsuus.com |
| 极速 | `https://jszyapi.com/api.php/provide/vod/` | vv.jisuzyv.com |
| IK | `https://ikunzyapi.com/api.php/provide/vod/` | bfikuncdn.com |
| 非凡资源 | `https://cj.ffzyapi.com/api.php/provide/vod/` | vod.ffzy-plays50.com |
| 量子 | `https://cj.lziapi.com/api.php/provide/vod/` | v.lfthirtytwo.com |
| 如意 | `https://cj.rycjapi.com/api.php/provide/vod/` | svip.ryplay14.com |
| 红牛 | `https://www.hongniuzy2.com/api.php/provide/vod/` | hn.bfvvs.com |
| 欢欢 | `https://hhzyapi.com/api.php/provide/vod/` | play.hhuus.com |
| 虎牙 | `https://www.huyaapi.com/api.php/provide/vod/` | 1080p.huyall.com |

**影视荐·发现层**（`type=3` Python 插件）设为 `searchable:0`：它只提供频道入口，不参与 APP 全局搜索，避免搜索结果自循环。

## 剔除的源及原因

- **电影天堂（dytt）**：list 正常但 3 个片名 0/3 精确命中，搜不到时返回兜底热门——这是此前「欢迎来龙餐馆」混进「胚胎之内 / 纽约一夜」的元凶。
- **量子旧地址 `cj.lziapi.com` 之外的镜像 / 电影天堂 m3u8**：同上或播放线路重复。
- **wujin / ffzy.tv / moduzy**：搜索能返回，但 `ac=detail` 无 JSON，无法确认播放。
- **lovedan**：一个源里塞了 9 条线路，违背「少而精」。
- **zeqaht**：仅 dplayer 单线，稳定性差。
- **所有播放域名与已选源重复的镜像**（如同源的 http/https、`?ac=list/` 变体、多仓别名）。
- **全部 csp 加固源**：逻辑封装在 jar 里，无法实测搜索准确性。

## 导入方法

在影视仓 / FongMi 的「配置地址 / 订阅管理」里新增一个配置，填：

```
https://yingju-web.pages.dev/yj_sources.json
```

确认后重启 APP。**建议只保留这一个订阅**，原来的多仓（游魂 / 小盒子等）删掉，否则几百个站点会被重新塞回来。

导入后：
- 全局搜任何片名，只有上面 10 个精确源参与，不再混入无关热门。
- 影视荐频道里点影片 → 显示剧情简介 → 再点播放 → 用片名调起 APP 全局搜索，由 APP 列出多个源的播放选择。

详细电视端步骤见 `tv_import_guide.md`。
