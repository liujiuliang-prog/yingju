# 资料摘要（团队交付说明）

## 1. 主材料：docs/影视荐-变更说明-2026-12-04.md
- 本轮改动范围：多语言内容化、推荐库扩容、冷启动题库升级、详情嵌入播放器、分页与遥控器交互修复、Cloudflare 构建部署流水线。
- 关键数据：推荐库 21,269 部；i18n 数据 21,269 条；冷启动题库 313 条；B 站 BV 数据 2,394 条；详情按 5 语言 × 24 分桶。
- 前端变化：语言选择作用于内容；16:9 主舞台 + 6×2 海报 + 广告位；卡片四向标记；浏览/选中双模式方向键；推荐/筛选/搜索/清单分页；详情右上角 B 站/YouTube 嵌入播放器。
- Worker 变化：按语言读快照；`dbucket_<lang>_<id%24>` 详情分桶；`/v1/videos/embed`；TMDB 实时搜索；offset 分页。
- 构建变化：`fetch_i18n.py`、`build_bili_videos.py`、`build_coldstart_imdb_douban.py`、`import_douban_pool.py`；`daily-build.yml` 与 3 个新 workflow；KV 上传新增多语言快照、分桶、B 站数据与 `tmdb_key`。

## 2. 源码材料：yingju-demo/cloud/src/worker_entry.py
- REST 路由（GET 除非注明 POST）：`/v1/meta/filter-options`、`/v1/auth/auto-register`(POST)、`/v1/auth/register`(POST)、`/v1/auth/login`(POST)、`/v1/auth/session`、`/v1/user/profile`、`/v1/user/calibrated`(POST)、`/v1/marks`(POST)、`/v1/user/marks`、`/v1/user/list`、`/v1/coldstart/batch`、`/v1/coldstart/answer`(POST)、`/v1/home/grid`、`/v1/filter/query`(POST)、`/v1/filter/facets`(POST)、`/v1/search`、`/v1/videos/embed`、`/v1/movies/<id>`。
- 语言映射：zh→zh，zh-Hant→hant，en→en，ja→ja，ko→ko；TMDB 语言 zh-CN/zh-TW/en-US/ja-JP/ko-KR。
- 详情分桶键：`dbucket_<code>_<id%24>`；缓存键 `embed_v2_<code>_<mid>`；B 站数据键 `bili_video_v2`；TMDB key 键 `tmdb_key`。
- 用户态 D1 表通过 SQL 查询：`app_user`、`session`、`mark`、`answer_log`。

## 3. 源码材料：yingju-demo/cloud/build_snapshot.py
- `SNAPSHOT_MIN_VOTE` 默认 6.2；构建 `catalog`、`light`、`index`、`tags`、`people`、`pools`、`meta`、`coldstart`。
- 多语言产物：`catalog_<lang>`、`light_<lang>`、`coldstart_<lang>`（lang=en/ja/ko/hant），繁体用 OpenCC s2t。
- 详情分桶：`dbucket_<lang>_<i>`，i=0..23，每桶约 0.8MB，按 `tmdb_id % 24` 分配。

## 4. 数据库材料：yingju-demo/cloud/schema_user.sql
- `app_user(id, auto_id, username, password_hash, email, phone, calibrated, created_at)`，username 大小写不敏感唯一。
- `session(token, user_id, created_at, expires_at)`，180 天会话。
- `mark(user_id, movie_id, state, scene, created_at)`，主键 (user_id, movie_id)。
- `answer_log(id, user_id, movie_id, state, created_at)`。

## 5. 数据库材料：yingju-m1/data/mirror.db（PRAGMA 实测）
- `movie(id, tmdb_id, title_cn, title_orig, year, release_date, domain, runtime, vote_avg, vote_count, douban_score, douban_at, quality_tier, overview, poster_path, genres, status, updated_at)`。
- `tag(movie_id, dimension, code, confidence, source)`。
- `people(movie_id, role, name, name_lower, ord, person_id)`。
- `coldstart_item(tmdb_id, batch_no, slot, title, year, domain, genres, vote_avg, douban_score, source)`。
- `candidates(tmdb_id, origin_domains, vote_average, vote_count, title, release_date, popularity, collected_v2)`。
- `sync_meta(k, v)`；`sync_log(id, started_at, finished_at, window_start, window_end, changed_ids, passed, added, updated, skipped, failed, note)`。

## 6. 数据产物材料
- `yingju-m1/data/i18n_raw.json`：`{tmdb_id: {"en-US"/"ja-JP"/"ko-KR": {t, o, p}}}`，21,269 条。
- `yingju-m1/data/bili_video.json`：`{tmdb_id: {bvid, title, author, play, kind, embed, url}}`，2,394 条。
- `yingju-m1/data/coldstart_pool.csv`：列 `批, tmdb_id, 片名, 年份, 域, 题材, TMDB评分, 豆瓣评分, 来源`，313 条。
- `deploy/kv_upload.py`：上传基础快照、多语言快照、24 桶详情、`bili_video_v2`、`tmdb_key`。

## 7. 流水线材料
- `.github/workflows/daily-build.yml`：每日增量、豆瓣扩充、冷启动重建、i18n 增量、快照重建、B 站每日 40 部增量、KV 上传、Pages/Worker 部署。
- `.github/workflows/build-bili.yml`：8 分片预生成 B 站数据并合并提交。
- `.github/workflows/deploy-pages.yml` / `deploy-worker.yml`：手动单独部署。
