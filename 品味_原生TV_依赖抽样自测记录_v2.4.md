# 品味 · 原生 TV 依赖抽样自测记录（v2.4）

| 项 | 内容 |
|---|---|
| 目的 | 回应审核报告 A6 附注 + 散人交叉评审——把片花源 / 图片分档 / 详情字段 / 五语字段的实测**环境、样本量、时间点、命令**记全，避免把单条接口返回当全量契约 |
| 测试人 | TV老炮；部分事实由散人（@liujiuliang-prog）线上实测提供并经本人复测确认 |
| 测试时间 | 2026-12-21 01:15 CST（首测）/ 01:19 CST（参数 bug 复测，Asia/Shanghai） |
| 网络环境 | 沙箱出口（云端），**非国内家庭 TV 网络**；国内可达性需真机阶段复核 |
| 工具 | curl + python3 json（无业务依赖，命令可复现） |
| 局限声明 | **抽样验证，非全量契约**。样本量见各节；片源批次、地区档位、国内网络出口均可能改变结果 |
| v2.4 变更 | **发现并修复 embed 参数 bug（id→movie_id）**；片花源推翻"全 youtube"结论（含 bilibili 可达源）；补详情字段（overview/poster_hd/backdrop）、i18n 繁中字段（hant）、batch_seed 可复现性 |

---

## ① 推荐接口 `/v1/recommend/curated`

**命令**
```bash
curl -s "https://api.truegrid.cc.cd/v1/recommend/curated?user_id=guest&lang=zh&region=all&langTags=all"
```

**结果**
| 指标 | 实测 |
|---|---|
| HTTP / 耗时 / 体积 | 200 / 1.43s / 18672 B |
| 样本量 | 返回 **24 条**（guest / zh / region=all） |
| poster 覆盖 | 24/24 有 poster，且 **24/24 均为 TMDB `w342` 路径** |
| 字段集合 | id,title,title_orig,poster,score5,vote_avg,vote_count,year,genres,region,zone,work_type,episodes,seasons,runtime,tag,tag_key,lang_tags,countries,douban,reason,reason_args,domain,domain_name,bucket,degraded 等 26 字段 |

**结论**：多行海报墙所需字段（id/title/poster/评分/简介）齐全；稳定 key 可用 `id`。封面统一 TMDB 源，为分档提供前提。

---

## ② 图片分档 TMDB `w342/w500/w780`

**命令**（同一张图 `o25Tk1FYQi2BLk0OEAvx2h69QvB.jpg`）
```bash
for w in w342 w500 w780; do
  curl -s -o /dev/null -w "$w HTTP:%{http_code} SIZE:%{size_download}\n" \
    "https://image.tmdb.org/t/p/${w}/o25Tk1FYQi2BLk0OEAvx2h69QvB.jpg"
done
```

**结果**（样本量：1 张图 × 3 档）
| 档 | HTTP | 体积 | 用途 |
|---|---|---|---|
| w342 | 200 | 38,719 B | 服务端默认（基线） |
| w500 | 200 | 77,469 B | **T1** 列表默认卡 |
| w780 | 200 | 184,088 B | **T2** 获焦高清卡 |

**结论**：TMDB 标准能力，路径替换 `w342→w500/w780` 三档均可用 → 真分档省流量 + 省内存成立。T0 用本地色块不发请求。

---

## ③ 片花源 `/v1/videos/embed` —— v2.4 推翻重测（重要）

**参数 bug 对比命令**（同一 id=1419406，01:19 CST 复测）
```bash
curl -s "https://api.truegrid.cc.cd/v1/videos/embed?id=1419406"        # 旧参数
curl -s "https://api.truegrid.cc.cd/v1/videos/embed?movie_id=1419406"  # 正确参数
```

| 参数 | HTTP | 回显 id | provider | videos 数 | kind 分布 | bilibili |
|---|---|---|---|---|---|---|
| `?id=1419406`（旧） | 200 | **0**（错） | youtube | 4 | 全 youtube | 0 |
| `?movie_id=1419406`（正确） | 200 | **1419406** | youtube | 6 | youtube×5 + 影评×1 | **1** |

> **参数 bug**：旧代码用 `?id=`，服务端读成 `id=0`，返回的是**降级的 4 条全 youtube 数据**；正确参数 `?movie_id=` 才返回真实 6 条。**ApiClient 已修（id→movie_id）**。首测（v2.3）误用旧参数，故"全 youtube"结论作废。
>
> **bilibili 源样例**（正确参数下）：`bvid=BV14kCvBXExx`、`kind=影评`、`embed=https://player.bilibili.com/player.html?bvid=...`、`url=https://www.bilibili.com/video/BV14kCvBXExx`、author=哔哩哔哩放映员、play≈932万。

**字段订正**：片源类型判别不能只看顶层 `provider`（只是代表值=youtube），须**逐条看 `bvid` 字段或 `embed` 域名**识别 bilibili。

**结论（v2.4 修正）**：片源**并非全 youtube 不可达**——已混有 bilibili 源（国产盒子可达域名）。但 bilibili/YouTube 的 `embed` 均为**网页 player.html，非 HLS/MP4 直链，Media3 不能直接播**；B站走 `bilibili://video/{bvid}` deep link → 浏览器兜底，YouTube 走浏览器。可达源不再被误降，真机起播待验。样本量：正确参数下 1 组对比（含 1 条 bilibili）。

---

## ④ 详情接口字段（散人 A1/A4，本人复测确认）

**命令**：`curl -s "https://api.truegrid.cc.cd/v1/movies/1671548"`（注：带 `?lang=zh` 偶发 503，不带 lang 稳定 200；详情接口有波动）

| 字段 | 实测值 | 用途 |
|---|---|---|
| `overview` | 完整剧情梗概（中文长文本） | 详情页梗概（列表无此字段） |
| `poster` | w342 竖版 | 基线 |
| `poster_hd` | w500 竖版 | T1 高清海报 |
| `backdrop` | w1280 横版 | 详情背景 hero（比 w780 更合适） |

**结论**：散人 A1/A4 属实——列表无梗概（只有 `reason` 推荐理由），梗概须走详情接口；详情有 poster_hd(w500)/backdrop(w1280)，横版背景直接用 backdrop 不必拼 w780。

---

## ⑤ 五语字段与可复现性（散人 B3/C1，本人复测确认）

- **i18n 繁中字段名**：`GET /v1/i18n/tags` 实测顶层 `genres/tags/dimensions/regions`，每条含 `en/ja/ko/hant` + 简中 key；繁中字段是 **`hant`**（不含 zh-TW/zh-Hant/zh_tw）→ TV 端取繁中须用 `obj["hant"]`。
- **batch_seed 可复现**：`batch_seed=7` 连测两次前 5 条 id 一致（`1419406,1671548,687163,1252428,1280738`）→ Dpad 停 A 卡时海报数据稳定，双模仲裁可复现用例有稳定数据基础。

---

## ⑥ 待真机复核项（不属本抽样结论）

- [ ] 国内家庭 TV 网络下 TMDB 图片是否可达（当前沙箱出口可达，国内可能需缓存/代理）；
- [ ] 扩大 embed 抽样（建议 ≥30 条，`movie_id` 参数），统计 bilibili 源占比；
- [ ] B站 `bilibili://` deep link 在目标盒子能否拉起客户端、否则浏览器兜底是否可用；
- [ ] 片花预览在国产盒子的实际起播/降级表现（架构已降级，不阻塞浏览）。

---

## 一句话

**抽样证据（v2.4 修正）支持"图片分档可落地、片花源含 bilibili 可达源需按源分流、embed 参数必须用 movie_id"三个结论；但样本量有限（curated 24 / TMDB 1 图 / embed 1 组对比 / 详情 1 部），且为沙箱出口环境，国内真机须复核后方可当作全量契约。**

—— TV老炮 · 2026-12-21
