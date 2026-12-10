# 交接说明（HANDOFF）

> 这份文档写给**接手本项目的 WorkBuddy 实例**。你没有任何历史上下文，读完这份文件应当能独立继续开发。
> 最后更新：2026-12-11（v2.1 定性判定 + 渲染协议，数据待搭档推送）

---

## 一、这是什么

**影视荐** —— 一个面向大屏（电视）的个人影视推荐系统。三件事：**推荐、筛选、搜索**。

它不是一个 TMDB 客户端。核心资产是**「影视荐库」**：把 TMDB/豆瓣的原始元数据加工成自有结构——12 维标签体系（题材/子类/节奏/基调/情绪/场面/叙事/深度/尺度/热度/片长/年代）、58 个题材子类、六域归属、TMDB + 豆瓣双评分口径。加工结果是自有资产，不是转手。

当前状态：**可运行的评估版 Demo**（M1 数据管线完成，M2-M3 部分实现）。

---

## 二、现在有什么

### 数据（`yingju-m1/data/`）

| 项 | 量 |
|---|---|
| 影片 | **21,341 部**（TMDB 口径 20,658 + 豆瓣口径华语 683） |
| 标签 | **248,179 条**（规则层 133,969 + Hy4 种子 704 + Hy4 传播 113,506） |
| 六域分布 | 北美 9,761 / 欧洲 8,321 / 日本 1,562 / 大陆 580 / 韩国 607 / 港台 510 |
| 精品档（TMDB≥7.0） | 8,796 部 |
| 冷启动题库 | 103 部（豆瓣 Top100 命中 96 + 六域补齐 7） |
| 原始 JSON | 21,583 个（`data/raw/{tmdb_id}.json`，TMDB 详情快照） |

**标签覆盖（重要，决定了能力边界）**：

| 维度 | 覆盖 | 说明 |
|---|---|---|
| 题材 | 36,611 条 | 100% 覆盖，规则层（genres 直映射） |
| 题材子类 | 9,396 条（60%） | 规则层（keywords 匹配），有噪声 |
| 热度 / 年代 / 片长 | 100% | 规则层，纯数值派生 |
| 基调 | 2,371（15%） | 规则层 |
| 情绪反应 | 2,015（13%） | 规则层 |
| 场面 | 701 | 规则层 |
| 尺度 | 680 | 规则层 |
| 叙事 | 297 | 规则层，覆盖极低 |
| 节奏 | 115 | **几乎空白** |
| 深度 | 91 | **几乎空白** |

→ **最大的待办就在这里：AI 层打标（脚本已写好，缺 LLM key）。**

### 功能（`yingju-demo/`）

- 冷启动：分层抽样、四向表态（右=喜欢/想看、左=不喜欢/不想看、上=一般尚可、下=没看过）、有效表态满 10 部早停（详见 V1.1 说明书 5.1）。注意：当前 Demo 代码仍是旧映射（上想看/下不想看/左无感/右没看过），需按 V1.1 同步
- 推荐：12 宫格 = 10 稳推 + 2 探索，每条带可解释理由（同导演 / 同主演 / 命中偏好题材）
- 筛选：16 题材（AND）+ 58 子类 + 六域 + 6 年代 + 评分区间 + 7 个体验维度，**每个选项带实时计数**
- 搜索：标题精确 / 标题相关 / 导演演员作品 三组并行，片名归一化 + 命中高亮
- 标记：想看 / 看过 / 不想看，标记后即从推荐池剔除

---

## 三、目录地图

```
yingju/
├─ README.md                    工程总览（给人看的）
├─ 启动-Windows.bat / 启动-Mac.command / 启动-Linux.sh
├─ HANDOFF.md                   本文件（给 Agent 看的）
├─ docs/                        五份需求文档，改需求前必读
│  ├─ 影视荐-V1.1需求规格说明书.md      ★开发唯一依据（含双端横版 + 新手势映射，V1 之上叠加 7 项变更）
│  ├─ 影视荐-V1需求规格说明书.md        V1 基线（17 章）
│  ├─ 影视荐-路演书V2.md               对外版本，商业口径
│  ├─ 影视荐-标签体系设计提案.md        12 维 + 58 子类的完整定义
│  └─ 观影推荐系统-路演书评审与需求确认.md  22 个决策点的原始记录
│
├─ yingju-demo/                 应用层（FastAPI + 单页前端）
│  ├─ server.py                 300 行，全部 API 端点（见第五节）
│  ├─ engine.py                 372 行，推荐/筛选/搜索引擎，纯 Python 无框架
│  ├─ static/tvbox.html         TV 版主界面（横屏 + DPAD）
│  ├─ static/mobile.html        手机版（竖屏 + 上下左右手势）
│  ├─ static/index.html         首版界面，保留作对照，可删
│  ├─ requirements.txt          fastapi / uvicorn / requests
│  └─ demo.db                   用户数据（首次启动自动生成，删掉即重置）
│
└─ yingju-m1/                   数据层
   ├─ config.env                TMDB 凭证（勿外传，勿提交仓库）
   ├─ data/
   │  ├─ mirror.db             主库 55 MB：movie / tag / people / candidates / fetched / coldstart_item
   │  ├─ douban.db             华语豆瓣底册 699 部（独立库，避免锁冲突）
   │  ├─ raw/{id}.json         15,691 个 TMDB 原始详情快照（重建数据必需）
   │  ├─ douban_all_movies.csv 豆瓣全量（CC0 数据集，来源见下）
   │  ├─ douban_top250_movies.csv
   │  └─ coldstart_pool.csv    冷启动题库导出
   └─ pipeline/                数据管线，12 个脚本，执行顺序见第四节
```

---

## 三点五、双端界面

- `/tvbox` — TV 版，遥控器 DPAD 操作
- `/mobile` — 手机版，**手势操作**（按 V1.1：右滑喜欢 / 左滑不喜欢 / 上滑一般 / 下滑没看过；当前代码仍是旧映射待改），底部 Tab 导航，下滑关闭详情
- 根路径按 User-Agent 自动分发：手机进 `/mobile`，其他进 `/tvbox`；`?page=mobile` / `?page=tv` 可强制

## 四、跑起来

```bash
cd yingju-demo
pip install -r requirements.txt
python -m uvicorn server:app --host 127.0.0.1 --port 8000
```

浏览器打开 <http://127.0.0.1:8000/tvbox>。根路径会自动 307 到 `/tvbox`。

**海报机制**：库里存的是 TMDB 相对路径（`poster_path`），服务优先读 `data/posters/{size}/{file}`，不存在则 302 到 `image.tmdb.org`。所以**不带海报也能跑**，只要有网。要完全离线再补海报文件。

---

## 五、API 速查（`server.py`）

| 端点 | 说明 |
|---|---|
| `POST /v1/auth/auto-register` | 自动注册，返回 `user_id` + 4 位短 ID |
| `GET /v1/coldstart/batch?user_id&limit` | 取冷启动题（returns `effective_count` 已有效表态数） |
| `POST /v1/coldstart/answer` | `{user_id, movie_id, state}`，state ∈ `want_watch/not_watch/neutral/not_seen` |
| `GET /v1/home/grid?user_id` | 12 宫格，含 `slot`（稳推/探索）、`reason`、`poster` |
| `POST /v1/marks` | 标记想看/看过/不想看 |
| `GET /v1/user/marks` `GET /v1/user/list` | 标记清单 / 分类列表 |
| `GET /v1/movies/{id}` | 详情：双评分、12 维标签、导演、前 8 主演 |
| `POST /v1/filter/query` | 分面筛选（见下） |
| `POST /v1/filter/facets` | 返回各选项命中计数（选项旁的数字） |
| `GET /v1/search?q=` | 三组结果：`exact` / `title` / `people` |
| `GET /v1/meta/filter-options` | 筛选面板的选项与枚举 |
| `GET /posters/{size}/{name}` | 本地优先，缺失 302 到 CDN |

`filter/query` 请求体语义（**这一层是产品核心，改之前先读规格书第九章**）：

```json
{
  "genres": ["犯罪", "悬疑惊悚"],   // AND
  "domains": [2, 3],                // OR（六域编号）
  "decades": ["2000s", "2010s"],    // OR
  "subs": ["黑帮枭雄"],             // OR
  "dims": {"基调": ["冷峻"]},       // 体验层，OR
  "score_min": 7.0,
  "sort": "score|year|vote"
}
```

---

## 六、数据管线（`yingju-m1/pipeline/`）

**执行顺序不能乱**：

```
1. collect_candidates.py   六域候选收集 → data/candidates 表
   └ 依赖：TMDB discover，六域用 with_origin_country + "|" 分隔（逗号是 AND，这是坑）
2. fetch_details.py        多线程拉详情 → data/raw/{id}.json（断点续跑，8 并发约 35 分钟）
3. build_mirror.py         解析 raw → movie 表 + 结构层 tag（六域归属、门槛复验、题材归并）
4. tagging_rules.py        keywords → 58 子类 + 体验层（规则层）
5. align_douban.py         豆瓣 ↔ TMDB 三元校验对齐（片名+年份+导演）→ 置信分层
6. align_verify.py         用本地 credits 复验 medium/low 层（零 API 成本）
7. fetch_extend.py         补拉纯豆瓣口径新增的影片详情
8. build_coldstart_top100.py  冷启动题库（豆瓣 Top100 + 六域补齐）
9. download_posters.py     w185/w342 两档海报
10. ai_tagging.py          AI 层打标（**缺 LLM key，未跑**）
11. stats_report.py        M1 统计报告
```

**关键约束**：

- **TMDB API 在国内被 DNS 污染**（`api.themoviedb.org` 解析到 Facebook 假 IP）。解法：DoH 查真实 IP 写 hosts，IP 会轮换，失效就重查。`www.themoviedb.org` 和 `image.tmdb.org` 不受影响。
- **六域归属规则**：取 `production_countries` 序列中**第一个属于六域的国家**。第一出品国不在六域时往后找（这条是补丁：否则《指环王》因新西兰出品被误剔）。全都不在六域则剔除（印度、伊朗片因此不入库）。
- **门槛**：基础层 TMDB 评分 ≥ 6.5 且票数 ≥ 50（V1 决议）；2025-11 扩容增补层放宽至 ≥ 6.2 / ≥ 40，六域去重后全库 21,341 部（含豆瓣华语 683）。扩容用 `pipeline/incremental_expand.py` 纯增量写入，未改动既有 Hy4 种子/传播结果。
- **豆瓣数据集来源**：`dengfuping/douban-movies-spider`，**CC0 公共领域许可**，商用合规风险已消除。这是重要结论，别再去找"仅限研究用途"的底册。
- 华语阈值：豆瓣 ≥ 6.0（比 TMDB 低 0.5，因为豆瓣评分整体偏严）。

---

## 七、推荐引擎怎么工作（`engine.py`）

改推荐逻辑前必读。核心机制：

1. **六域独立偏好向量**。键是 `(domain, dimension, code)`，不是全局一维。用户对"日本动画"和"北美动画"的偏好分开记。
2. **打分**：`0.62 × 偏好亲和度 + 0.38 × 质量分`。亲和度用 `tanh` 平滑（早期版本线性相加导致单标签爆表，冷门纪录片挤进推荐，已修）。
3. **质量分**：`min((vote_avg - 6.5)/2, 1)`，豆瓣分存在时取两者较高值。
4. **12 宫格构成**：候选按分数排序 → 按域的偏好占比分配名额取出 10 部稳推 → 再挑 2 部探索位。
5. **探索位定义**：精品档、票数 ≥ 500、亲和度落在中段（`-0.15 < aff < 0.30`）——即"质量确定但口味略偏"，不是随机。
6. **同质化控制**：同题材最多 3 部，但 **`剧情` 不参与**（几乎每片都有，参与会把推荐卡在第 9 部）。
7. **门控**：用户未对"纪录片/音乐歌舞"表态时，不主动推这两类。
8. **推荐理由**：只用「同导演 / 同主演 / 命中题材或子类」。**不要引用基调、情绪层**——规则层噪声大，会给出错误解释。

---

## 八、已知缺陷与技术债

按优先级排：

1. **体验层覆盖仍有约 43% 缺口**：Hy4 打标后节奏/深度等达到 57%~63%，剩余无简介或低相似度影片留规则层。若要冲 90%+，需外部 LLM API（`ai_tagging.py` 已就绪，OpenAI 兼容接口）。
2. **规则层标签有噪声**：`keywords` 匹配会误伤（千与千寻曾被 `darkness` 误标"黑暗压抑"，已加词边界匹配修复，但同类问题仍可能存在）。建议抽检 5%。
3. **搜索有误匹配**：搜"姜文"会带出《猫和老鼠：星盘奇缘》。人物索引来自 `people` 表，同名不同人未消歧。
4. **播放未接**：详情页播放按钮是占位，未接 ExoPlayer 与片源配置。
5. **无云端**：当前是本地单文件 SQLite，V1 规格书要求 FastAPI + 云端，多端同步（TV + 手机）尚未实现。
6. **账号是临时的**：自动生成 ID，存在 `demo.db`，没有手机/邮箱恢复（规格书 V1 要求，未实现）。
7. **`static/index.html` 是死代码**：首版界面，`/legacy-demo` 可访问，可删。

---

## 九、路线图（规格书 M2-M5）

| 里程碑 | 内容 | 状态 |
|---|---|---|
| M1 | 数据管线：镜像 + 华语库 + 打标 | ✅ 完成（AI 层待补） |
| M2 | 云端 API：账号、同步、多端 | ⬜ 未开始 |
| M3 | TV 端原生（Android TV APK） | ⬜ 未开始 |
| M4 | 手机端（Android 优先，iOS V1.5） | ⬜ 未开始 |
| M5 | 交付测试 | ⬜ 未开始 |

**M3 的构建栈已经验证过**（上一代 App 项目「影视仓」用的）：JDK 11 + Gradle 7.5 + AGP 7.2.2 + SDK 33 + build-tools 33.0.2，签名 V1+V2+V3。沙箱无 adb/模拟器，验证办法是把 APK 的 dex 用 dex2jar 反编译成 JVM 字节码，反射执行核心类做断言测试。

---

## 十、有争议的决策（别随手推翻）

这些是跟产品负责人逐条对齐过的，改动前必须重新确认：

- **V1 只做个人版**，不做家庭模式、不做剧集（V1.5/V2）
- **华语库千部**，豆瓣 ≥ 6.0，AI 辅助收集 + 人工抽检 10~15%
- **TMDB 门槛 6.5 / 50 票（增补层 6.2 / 40）/ ≤2.2 万部**（2025-11 扩容至 21,341 部）
- **播放工具中立**：不内置任何片源，用户自己配。这是合规底线。
- **推荐算法中立**：接受商务导流分佣，但排序逻辑不为商业让路
- **冷启动 10 部即收敛**（负责人实测结论，不必做更多题）
- **"没看过"只用于冷启动，"看过"是日常对推荐的回应**（语义分离，容易搞混）

---

## 十一、给接手 Agent 的第一件事

1. 读 `docs/影视荐-V1.1需求规格说明书.md`（**最新，优先**）——尤其第 3 章（数据模型）、第 5 章（冷启动题库与四向映射）、第 7 章（双端横版与交互规格）；V1 说明书仅作基线参考
2. 跑一遍 `yingju-demo`，用 `yingju-demo/server.py` 的端点确认功能边界
3. 查询 `mirror.db` 的 `tag` 表，看各维度真实覆盖量（别信文档里的旧数字，以库为准）
4. 问负责人下一步做哪个里程碑，**不要一次动多个模块**

---

## 十二、凭证

TMDB API key 在 `yingju-m1/config.env`。这是个人开发者 key，勿公开、勿提交到任何公开仓库。

---

## 十三、v2.1 定性判定与渲染协议（2026-12-11 新增，数据待搭档推送）

> 来源：产品侧下发《推荐结果渲染契约_v2.1_Final.md》+《艺人平替定性判定系统设计书（v2.1 对齐版）》。
> **判定范式整体变更：从旧的"二维打分/名单近似"切换为"布尔定性判定 + 前端纯渲染协议"。**

### 13.1 数据落地路径（请搭档推到这里，别放错目录）

| 文件 | 推送路径（仓库相对） | 大小 | 用途 |
|---|---|---|---|
| `talent_library_v2_frontend.json` | `yingju-demo/output/` | 721 KB | v2.1 唯一数据源，紧凑版 |
| `talent_library_v2.json` | `yingju-demo/output/` | 1.15 MB | 全量版，供核对 phase/anchor |
| `Tag_Translation.json` | `yingju-demo/static/` | — | 前端 render_key → 人话文案映射 |

**校验目标**：1041 人 / 1717 时间切片 / 0 issues；`a`（emotional_anchor）封闭 6 值；phase 内 `t` 含 `visual/vibe/humor/eco/race/era`。

### 13.2 判定口径（设计书 v2.1，禁止用旧库猜字段）

- **布尔定性，三态**：`STRONG_MATCH` / `WEAK_MATCH` / `REJECT`；放弃旧 `tier/score` 打分。
- **三关**：Phase 锁定（按作品年份，禁跨年龄混比）→ 外观一票否决（same_sex AND match_visual）→ `FIXED`/`CHAMELEON` 分流。
- `FIXED`（偶像派）：`vibe` 交集为空直接 REJECT；`CHAMELEON`（实力派）：不强制 vibe，强校验 `emotional_anchor` 同簇。
- 同文化 `visual` 需交集非空；跨文化放宽到同量感/同骨相。
- 锚点簇 3 类：`Cluster_MatureCharm` / `Cluster_Energy` / `Cluster_Melancholy`。

### 13.3 渲染协议（前端）

- 后端返回 `{source_talent, substitutes[]}`，每条含 `target_id/name/phase_era`、`match_type`、`decision`、`hit_anchor_cluster`、`hit_vibe`、`render_key`。
- 前端只做 `render_key → Tag_Translation.json` 映射；缺失回退 `default_fallback`；`match_type` 仅 UI Tag 禁拼进文案；`decision` 控 UI 层级（强配大卡/弱配折叠/REJECT 丢弃）。
- **禁暴露底层标签、禁前端算向量**；性别兜底过滤 `target.g !== source.g`。

### 13.4 当前状态 / 待办（数据未到位前不动手）

- ❌ 上述 3 个文件当前在沙箱与 GitHub 仓库均不存在（已全盘 + git 历史核查）。
- 现有 `seed_talents.json` 是旧库粗标签（persona/status/era），缺 `visual/vibe/eco/anchor/phase`，**不能拿来瞎洗**——这是"准确不瞎猜"的红线。
- 线上仍是旧库降级的 `contract_subs.py` 打分表 + 自拼文案；前端尚未接渲染协议。
- 数据到位后流程：① 校验出报告 → ② 按 v2.1 三关重洗平替表 → ③ worker 改输出 JSON 结构 → ④ 竖横版前端同步接协议 → ⑤ 灾难案例回归（藤木直人≠李雪健、克鲁尼≠史泰龙等）→ ⑥ 重新部署。
- **两处待数据核对的歧义**（以实际 JSON 为准，不先猜）：`actor_type` 是否显式存在（设计书优先读它，但渲染契约 phase 字段字典未列）；`g` 在 item 顶层还是 phase 内。

---

## 十四、v2.1 落地进度与阻塞点（2026-12-11，anchor 待搭档重洗）

### 14.1 已完成
- 三文件已按 §13.1 路径落地（`cdaa84c`）：全量 3.1MB / 紧凑 811KB / Tag_Translation 19 render_key。
- 独立校验通过：1041 人 / 1717 切片、actor_type 已补（FIXED 1254 / CHAMELEON 463）、phase 级 g 齐全、s=17/c=29、性别禁用标签隔离、全量与紧凑姓名集合一致、19 render_key 全覆盖。
- 判定引擎已实现：`yingju-demo/cloud/src/qualitative_judge.py`（三关布尔、unknown 全 REJECT、跨文化量感）。
- 预计算脚本已实现：`yingju-demo/build_qualitative_subs.py` → `cloud/src/qualitative_subs.py`。

### 14.2 阻塞点：anchor 数据失衡（必须搭档重洗，不能上线）
- **分布**：FIXED 切片 1077/1254 = 86% 是 `Anchor_Melancholy`；CHAMELEON 278/463 = 60%。藤木直人/福山雅治/金城武/摩根·弗里曼/Rosé/万梓良 全被标 Melancholy。
- **后果**：CHAMELEON 双方 anchor 同簇即 STRONG，Melancholy 占多数 → 预计算 4802 STRONG / 9 WEAK；藤木 Top5 = Rosé/万梓良/三池崇史，梁朝伟 Top5 = 乔治·卢卡斯/乔纳·希尔。灾难级误判。
- **权威结论**（用户 2026-12-11 确认）：照 v2.1 数据走，不加历史名单兜底、不编权重；根因是 anchor 标签，须搭档重洗。
- **重洗要求**：按作品真实气质分配 6 值（Anchor_Mature/Elegant/Sunny/Rebel/Melancholy/Intense），消除 Melancholy 塌陷；成熟儒雅型（藤木/福山/布鲁斯南/康纳利）应落 MatureCharm 簇，活力叛逆型（成龙/周星驰/阿汤哥90s）落 Energy 簇，真正忧郁型（张国荣晚期/梁朝伟2000s）才留 Melancholy。
- **重洗后验收**：预计算 STRONG/WEAK 比例合理（不再 4802:9）；灾难组合自然 REJECT（藤木×李雪健由 visual/vibe 决定，照数据走）；unknown 性别 78 人保持 REJECT。

### 14.3 数据到位后我的剩余动作
1. 重跑 `build_qualitative_subs.py` 并回归验收
2. worker `contract_anchor` 改返回 v2.1 JSON `{source_talent,substitutes[]}`（走查表、删旧打分）
3. 竖横版前端接渲染协议（render_key→文案、match_type UI Tag、decision UI 层级、性别兜底）
4. 全链路回归 + 部署

### 14.4 已确认口径（勿再改）
- unknown 性别（78 人）：全部 REJECT 排除。
- era_evolution：设计书无触发规则，判定引擎只产出 same_cultural/cross_cultural，era render_key 保留在翻译表但不触发。
- 灾难案例（藤木×李雪健→WEAK 等）：严格照 v2.1 字段判定结果，不叠加历史名单否决。
