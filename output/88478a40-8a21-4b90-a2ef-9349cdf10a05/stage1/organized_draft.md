# 影视荐团队交付说明

## 一、文档目的与范围

本文档面向项目团队，用于交接与评审「影视荐」当前版本的整体实现。内容基于《影视荐-变更说明-2026-12-04》及项目源码、数据库表结构和离线数据产物整理，覆盖源码结构、数据库与存储设计、核心数据结构、功能一览、接口一览以及后续改进点。本文只描述当前已实现或已明确规划的内容，不引入材料之外的结论。

线上入口为 `https://truegrid.cc.cd/`，API 地址为 `https://api.truegrid.cc.cd`。当前阶段以电影为主，剧集与综艺仅保留栏目档位，数据暂空。

## 二、项目概览

### （一）产品定位

影视荐以「懂你的口味，而不是高分与票房」为首页主张，推荐逻辑由用户的四向表态与体验标签驱动，而不是单纯依赖评分或热度。用户通过「测试偏好」完成冷启动后，系统结合本地片池、体验标签和评分准入规则生成推荐。

### （二）技术架构

| 层 | 技术 / 服务 | 职责 |
|---|---|---|
| 静态前端 | Cloudflare Pages | 托管 `index.html` / `webapp.html`，支持手机横屏、TV D-pad 与鼠标 |
| API | Cloudflare 原生 Python Worker | 提供认证、用户状态、推荐、筛选、搜索、详情、冷启动、视频嵌入接口 |
| 用户态数据库 | Cloudflare D1 | 存储用户、会话、标记与冷启动答题日志 |
| 内容快照 | Cloudflare KV | 存放基础快照、多语言快照、详情分桶、B 站视频映射与 TMDB key |
| 构建流水线 | GitHub Actions | 每日增量、豆瓣扩充、冷启动重建、多语言拉取、B 站数据预生成、KV 上传与部署 |

### （三）当前数据规模

| 项目 | 数量 | 来源 |
|---|---|---|
| 推荐库影片 | 21,269 部 | 快照门槛 `SNAPSHOT_MIN_VOTE=6.2` |
| 多语言数据条目 | 21,269 条 | `i18n_raw.json`，含 en-US / ja-JP / ko-KR |
| 冷启动题库 | 313 条 | IMDb Top200 + 豆瓣 Top200 合并与补足 |
| B 站人气视频映射 | 2,394 部 | `bili_video.json`，按播放量选取 |
| 详情分桶 | 5 语言 × 24 桶 | `dbucket_<lang>_<i>`，按 `tmdb_id % 24` 分配 |

## 三、源代码结构

### （一）前端

| 路径 | 说明 |
|---|---|
| `yingju-demo/static/index.html` | Pages 根入口，与 `webapp.html` 内容保持一致 |
| `yingju-demo/static/webapp.html` | 主网页实现：页面骨架、样式、i18n 字典、焦点模型、卡片交互、详情层与播放器 |

前端脚本集中在单个 HTML 内，主要函数包括：`api()` 自动携带语言参数；`applyLang()` / `setLang()` 负责界面与内容语言切换；`focusedCard()` / `selectCard()` / `pageScroll()` 实现浏览与选中双模式；`cardHTML()` / `bindCards()` / `enableCardSwipe()` 负责卡片渲染与四向表态；`openDetail()` / `loadPlayer()` / `closeDetail()` 负责详情与嵌入播放器。

### （二）Worker 与云端构建

| 路径 | 说明 |
|---|---|
| `yingju-demo/cloud/src/worker_entry.py` | 原生 Python Worker，实现全部 REST 路由、D1 访问、KV 读取与视频嵌入 |
| `yingju-demo/cloud/build_snapshot.py` | 构建基础快照、多语言预本地化快照与详情分桶 |
| `yingju-demo/cloud/schema_user.sql` | D1 用户态表结构 |
| `yingju-demo/cloud/schema_users.sql` / `build_d1.py` | 早期 D1 表结构与构建脚本，保留兼容 |
| `yingju-demo/cloud/wrangler.toml` | Worker 部署配置 |

### （三）数据流水线

| 路径 | 说明 |
|---|---|
| `yingju-m1/pipeline/fetch_i18n.py` | 从 TMDB 并发拉取英文、日文、韩文片名 / 简介 / 海报，支持断点续传与 429 退避 |
| `yingju-m1/pipeline/build_coldstart_imdb_douban.py` | 生成 IMDb Top200 + 豆瓣 Top200 冷启动题库 |
| `yingju-m1/pipeline/import_douban_pool.py` | 将豆瓣华语片增量导入本地池 |
| `yingju-m1/pipeline/build_bili_videos.py` | 构建期抓取 B 站按播放量排序的人气影评 / 片花 BV 号，支持分片与增量 |
| `yingju-m1/pipeline/daily_incremental.py` | TMDB 每日增量同步 |
| `yingju-m1/pipeline/build_mirror.py` | 从原始 TMDB 数据重建 `mirror.db` |
| `yingju-m1/data/` | `mirror.db`、`i18n_raw.json`、`bili_video.json`、`coldstart_pool.csv` 等本地数据产物 |

### （四）部署与交付

| 路径 | 说明 |
|---|---|
| `deploy/kv_upload.py` | 上传快照、分桶、B 站数据与 `tmdb_key` 到 KV |
| `deploy/bootstrap_cloud.py` / `continue_cloud.py` | 云资源初始化与续跑辅助脚本 |
| `.github/workflows/daily-build.yml` | 每日完整构建与部署 |
| `.github/workflows/build-bili.yml` | B 站数据 8 分片预生成与合并提交 |
| `.github/workflows/deploy-pages.yml` | 仅部署静态页面 |
| `.github/workflows/deploy-worker.yml` | 仅部署 API Worker |
| `docs/` | 需求规格、标签体系、路演书与本变更说明 |

## 四、数据库与存储结构

### （一）D1 用户态数据库

D1 只保存用户态数据，内容数据不放在 D1，而是以 KV 快照形式提供。

| 表 | 主要字段 | 说明 |
|---|---|---|
| `app_user` | `id`、`auto_id`、`username`、`password_hash`、`email`、`phone`、`calibrated`、`created_at` | 用户名大小写不敏感唯一；邮箱与手机选填 |
| `session` | `token`、`user_id`、`created_at`、`expires_at` | 登录会话，有效期按 180 天设计 |
| `mark` | `user_id`、`movie_id`、`state`、`scene`、`created_at` | 用户标记，主键为 `(user_id, movie_id)`；`scene` 区分 `grid` 与 `detail` |
| `answer_log` | `id`、`user_id`、`movie_id`、`state`、`created_at` | 冷启动答题流水 |

标记状态使用四个值：`want_watch`（喜欢 / 想看）、`not_watch`（不喜欢）、`watched`（看过）、`neutral`（无感）。

### （二）本地镜像库 mirror.db

`mirror.db` 是构建期 SQLite 镜像库，供快照构建、冷启动与 B 站预生成读取。

| 表 | 主要字段 | 说明 |
|---|---|---|
| `movie` | `id`、`tmdb_id`、`title_cn`、`title_orig`、`year`、`release_date`、`domain`、`runtime`、`vote_avg`、`vote_count`、`douban_score`、`douban_at`、`quality_tier`、`overview`、`poster_path`、`genres`、`status`、`updated_at` | 影片主表 |
| `tag` | `movie_id`、`dimension`、`code`、`confidence`、`source` | 体验标签与题材标签 |
| `people` | `movie_id`、`role`、`name`、`name_lower`、`ord`、`person_id` | 导演 / 演员反查 |
| `coldstart_item` | `tmdb_id`、`batch_no`、`slot`、`title`、`year`、`domain`、`genres`、`vote_avg`、`douban_score`、`source` | 冷启动题库条目 |
| `candidates` | `tmdb_id`、`origin_domains`、`vote_average`、`vote_count`、`title`、`release_date`、`popularity`、`collected_v2` | TMDB 候选池 |
| `sync_meta` | `k`、`v` | 增量同步元数据，如 `last_sync` |
| `sync_log` | `id`、起止时间、变更 / 通过 / 新增 / 更新 / 跳过 / 失败计数、`note` | 每日同步日志 |

### （三）Cloudflare KV 快照

| 键 | 内容 | 用途 |
|---|---|---|
| `catalog`、`light`、`index`、`tags`、`people`、`pools`、`meta`、`coldstart` | 中文基础快照与索引 | 推荐、筛选、搜索、冷启动 |
| `catalog_<lang>`、`light_<lang>`、`coldstart_<lang>` | 预本地化快照，`lang` 为 en / ja / ko / hant | 按语言返回片名、简介、海报 |
| `dbucket_<lang>_<i>` | 详情分桶，i=0..23 | 详情接口只读一个约 0.8MB 桶，避免解析 19MB 全表 |
| `bili_video_v2` | B 站人气 BV 映射 | 简中详情播放器首选来源 |
| `tmdb_key` | TMDB API Key | Worker 实时搜索使用，不下发前端 |
| `embed_v2_<code>_<mid>` | 视频嵌入结果缓存 | 减少重复搜索与上游请求 |

### （四）离线数据文件结构

| 文件 | 结构 |
|---|---|
| `i18n_raw.json` | `{ "tmdb_id": { "en-US": {"t": 标题, "o": 简介, "p": 海报路径}, "ja-JP": {...}, "ko-KR": {...} } }` |
| `bili_video.json` | `{ "tmdb_id": {"bvid": BV号, "title": 视频标题, "author": 作者, "play": 播放量, "kind": 影评或预告, "embed": 嵌入地址, "url": 原视频地址} }` |
| `coldstart_pool.csv` | 列为 `批, tmdb_id, 片名, 年份, 域, 题材, TMDB评分, 豆瓣评分, 来源` |

## 五、核心数据结构

### （一）影片简要对象 brief

用于推荐卡片、筛选结果、搜索结果与清单列表。主要字段包括：`id`、`title`、`title_orig`、`year`、`domain`、`domain_name`、`vote_avg`、`vote_count`、`douban_score`、`poster`、`genres`、`runtime`、`quality_tier`，以及前端展示用的 `reason` / `badge` 与当前用户标记 `my_state`。

### （二）详情对象 detail

在简要对象基础上追加：`overview`、`quality_tier`、`directors`、`cast`、`tags`、`video_links`、`my_state`。标签按题材、题材子类、基调、情绪反应、节奏、场面、叙事、深度、尺度、片长分组展示。

### （三）标记与答题

一次标记包含 `user_id`、`movie_id`、`state`、`scene`。冷启动批量接口返回影片列表与 `effective_count`、`answered`；提交答案后返回 `effective_count` 与 `early_stop`，有效表态满 10 部可提前进入首页。

### （四）分页与语言参数

推荐、筛选、搜索、清单接口统一支持分页。推荐返回 `has_more` 与 `offset`；搜索返回 `has_more` 与 `next_offset`；清单返回 `has_more`。所有内容请求通过 `lang` 参数选择语言，取值为 `zh`、`zh-Hant`、`en`、`ja`、`ko`。

## 六、功能一览

| 模块 | 功能 | 说明 |
|---|---|---|
| 登录与浏览 | 注册、登录、会话恢复、匿名浏览 | 右上角入口；未登录可浏览高分精选，个性化操作才拉起登录 |
| 测试偏好 | 图形化四向冷启动 | 右喜欢、左不喜欢、上无感、下没看过；IMDb + 豆瓣 Top200 题库；满 10 部有效表态可提前结束 |
| 为你推荐 | 10 稳推 + 2 探索 | 基于用户标记与体验标签打分；16:9 舞台、6×2 海报、广告位；「换一批」翻页 |
| 精确筛选 | 题材、地域、年代、评分、体验标签 | 左侧条件、右侧结果；支持「加载更多」 |
| 搜索 | 本地索引 + TMDB 全网实时搜索 | 按语言检索片名、导演、演员；支持分页与关键词高亮 |
| 想看 / 看过 | 用户清单 | 按 `kind=want|hist` 读取，支持分页与卡片标记同步 |
| 详情与视频 | 简介、标签、人物、影评链接与嵌入播放器 | 简中优先 B 站人气视频，其他语言对应 YouTube；无结果时提供搜索链接 |
| 多语言 | 界面与内容同步切换 | 简体中文、繁體中文、English、日本語、한국어；片名、简介、海报随语言变化 |
| 交互兼容 | 鼠标、TV D-pad、手机触摸 | 未选中影片时滚动 / 切栏目；选中后方向键表态；触屏纵向滚动不被拦截 |
| 每日构建 | 增量、快照、KV、Pages/Worker 部署 | GitHub Actions 自动执行，B 站数据按 8 分片预生成后增量补充 |

## 七、API 一览

| 接口 | 方法 | 用途 |
|---|---|---|
| `/v1/meta/filter-options` | GET | 筛选选项与元数据 |
| `/v1/auth/auto-register`、`/v1/auth/register`、`/v1/auth/login` | POST | 自动注册、注册、登录 |
| `/v1/auth/session` | GET | 会话校验 |
| `/v1/user/profile` | GET | 用户资料 |
| `/v1/user/calibrated` | POST | 标记已完成口味校准 |
| `/v1/marks` | POST | 写入或取消影片标记 |
| `/v1/user/marks` | GET | 读取当前用户全部标记 |
| `/v1/user/list` | GET | 想看 / 看过清单，支持 `offset` |
| `/v1/coldstart/batch` | GET | 冷启动题库批次 |
| `/v1/coldstart/answer` | POST | 提交冷启动表态 |
| `/v1/home/grid` | GET | 推荐网格，支持 `offset` |
| `/v1/filter/query`、`/v1/filter/facets` | POST | 筛选结果与分面统计 |
| `/v1/search` | GET | 本地 + TMDB 实时搜索，支持 `offset` |
| `/v1/videos/embed` | GET | 按语言返回人气视频嵌入地址 |
| `/v1/movies/<id>` | GET | 影片详情 |

## 八、改进点与已知限制

### （一）内容覆盖

1. 日文与韩文简介覆盖率受 TMDB 翻译数据限制：当前英文接近全量，日文简介约 39%，韩文简介约 71%；缺失对应语言简介时回退中文。
2. 剧集与综艺仍为栏目占位，筛选方案与数据尚未确定，后续确认后可直接填入对应页面。
3. 简中视频在 B 站无命中时会回退到 YouTube 中文视频，命中率依赖 `bili_video.json` 的预生成覆盖。

### （二）稳定性与成本

1. 详情接口已改为按 `tmdb_id % 24` 读取分桶，避免 Worker 解析 19MB 全表触发 CPU 超限；后续新增语言或字段时需同步扩展分桶构建与上传。
2. B 站对 Cloudflare Worker 出口 IP 返回 412，因此视频数据只能在构建期抓取；若需要更实时的 B 站结果，需引入稳定的代理或外部数据源。
3. TMDB 实时搜索依赖 KV 中的 `tmdb_key`，后续更换 Key 时需同步更新 KV，且不应下发到前端。

### （三）账号与安全

1. 邮箱与手机号目前只做存储，尚未实现验证、找回密码与绑定解绑。
2. 历史流程中曾出现明文 Token，建议在项目稳定后统一吊销并重新签发，避免长期暴露。
3. 登录态依赖 D1 `session` 表与前端本地存储，跨设备迁移与主动失效策略尚未设计。

### （四）部署与域名

1. 主域 `truegrid.cc.cd` 正常；`www.truegrid.cc.cd` 在 Cloudflare Pages 的自定义域状态可能仍为 pending，需手动确认 CNAME。
2. 日常发布依赖 GitHub Actions；`deploy-pages.yml` 与 `deploy-worker.yml` 已支持单独手动部署，便于局部回滚与验证。
3. `daily-build.yml` 中 B 站每日增量步骤设置了 `continue-on-error: true`，失败不会阻断主构建，但需关注 `bili_video.json` 的更新情况。

## 九、交付结论

当前版本已完成从静态演示到云端可运营原型的转变：前端具备多语言、分页、四向表态与详情播放器；Worker 以 KV 快照与 D1 用户态支撑高并发读取；GitHub Actions 完成每日数据增量与双端部署。团队后续可优先推进内容翻译覆盖、账号验证与安全加固、剧集/综艺数据方案，以及 B 站视频数据的实时化策略。
