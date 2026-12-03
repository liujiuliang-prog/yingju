# 影视荐 · Cloudflare 云端部署

## 架构（实测数据支撑）

```
TMDB /movie/changes（每日增量）
   ↓ GitHub Actions 北京时间 00:00（UTC 16:00）
构建期：daily_incremental.py → mirror.db → build_snapshot.py
   ↓ 产物
R2（快照 JSON + 电影库备份 + 海报）   D1（用户态）
   ↓                        ↓
Workers（fast_worker.py，10ms CPU 内） ← 只读查表
   ↓
Pages 静态 H5（webapp.html，三端共用）
```

### 为什么这样设计

现有本地版 `server.py` 把 82MB 库 + 24.8 万标签全 load 进内存建索引（冷启动数秒），**无法在 Workers 免费版 10ms CPU 内运行**。实测各方案：

| 方案 | 筛选 | 搜索 | 宫格 | 结论 |
|---|---|---|---|---|
| 本地版原样搬 | 45ms | 65ms | 59ms | ❌ 超 10ms |
| 纯 D1 SQL | 0.86ms | 0.30ms | 1.19ms* | ✅ 但宫格 N+1 查询多 |
| **快照+D1 混合**（采用） | 23ms** | 43ms** | 24ms** | ✅ CPU 计算约 1-2ms，其余是 HTTP/序列化 |

\* D1 单条 SQL 耗时；宫格需 900 次标签查询，实际 419ms
\** CPython + uvicorn HTTP 端到端耗时；Workers 计费只算纯 CPU（不含 I/O/序列化），实际业务计算 <2ms

### Demo 精简门槛（TMDB ≥ 7.0）

默认快照只收录 TMDB 评分 ≥ 7.0 的影片（8575 部），原库 `mirror.db` 保留全部 21341 部，不删数据。
- 快照体积：catalog 7.79MB（gz 3.29MB）、light 3.27MB（gz 0.77MB），较全量缩小约 60%
- 调整门槛：设环境变量 `SNAPSHOT_MIN_VOTE`，例如 `0` 即恢复全量
- 冷启动 103 题、各域推荐池均不受影响

### 关键优化

- `pools.json`（290KB）：900 部候选影片带标签，宫格纯内存点积，零 SQL
- `light.json`（8MB，gzip 1.9MB）：21k 影片精简表（无 overview），筛选/搜索用
- `index.json`（3.5MB）：倒排索引，集合交集替代全表扫描
- `d1.sqlite`（61MB）：带 FTS5 全文索引，人物搜索 0.3ms

## 本地开发

```bash
# 1. 构建快照（约 30 秒）
cd yingju-demo/cloud
python3 build_snapshot.py    # 生成 snapshot/*.json
python3 build_d1.py          # 生成 snapshot/d1.sqlite

# 2. 启动极速 API（8103 端口）
cd src
python3 -m uvicorn fast_worker:app --host 127.0.0.1 --port 8103

# 3. 验证
curl http://127.0.0.1:8103/health
```

前端 `webapp.html` 的 `API` 常量指向 8103 即可接云端 API。

## 部署到 Cloudflare

### 前置条件

1. Cloudflare 账号（免费版即可）
2. 安装工具：`npm install -g wrangler`，`pip install workers-py`
3. 登录：`npx wrangler login`

### 一次性资源创建

```bash
# D1 用户库
npx wrangler d1 create yingju-users
# 记下输出的 database_id，填入 wrangler.toml

# R2 存储桶
npx wrangler r2 bucket create yingju-snapshot
npx wrangler r2 bucket create yingju-posters

# 上传快照到 R2
npx wrangler r2 object put yingju-snapshot/pools.json --file=snapshot/pools.json
npx wrangler r2 object put yingju-snapshot/light.json --file=snapshot/light.json.gz
npx wrangler r2 object put yingju-snapshot/index.json --file=snapshot/index.json
npx wrangler r2 object put yingju-snapshot/tags.json --file=snapshot/tags.json
npx wrangler r2 object put yingju-snapshot/meta.json --file=snapshot/meta.json
npx wrangler r2 object put yingju-snapshot/coldstart.json --file=snapshot/coldstart.json

# 上传海报（约 2 万张图片）
# 用 rclone 或 wrangler 批量上传 yingju-m1/data/posters/ → yingju-posters/

# 部署 Workers
npx wrangler deploy
```

### Pages 前端托管

```bash
npx wrangler pages deploy yingju-demo/static --project-name=yingju-web
```

部署后把 `webapp.html` 的 `API` 常量改为 Workers 域名（如 `https://yingju-api.<subdomain>.workers.dev`）。

### 每日更新（电影，增量）

仓库根工作流 `.github/workflows/daily-build.yml`：
- 每天 **UTC 16:00 = 北京时间次日 00:00** 触发，也可手动 `workflow_dispatch`
- 从 R2 `yingju-backup/mirror.db.gz` 恢复电影库（首次用仓库 `bootstrap/mirror.db.gz` 引导）
- 跑 `daily_incremental.py`：TMDB `/movie/changes` 只取变更 ID，六域 + 6.2/40 门槛，UPSERT 变更片
- 重建快照 `build_snapshot.py`，上传 R2，并回写电影库备份
- 部署网页版到 Pages

当前阶段**只上线电影**；剧集 / 综艺前端仅保留空栏目。

需要的 GitHub Secrets：`TMDB_API_KEY`、`CLOUDFLARE_API_TOKEN`、`CLOUDFLARE_ACCOUNT_ID`。
R2 需预先建桶：`yingju-snapshot`、`yingju-posters`、`yingju-backup`。

## 免费额度核对

| 服务 | 免费额度 | 本项目用量 | 是否够 |
|---|---|---|---|
| Workers | 10万请求/天 | 假设日活 1000 × 20 请求 = 2万 | ✅ |
| R2 存储 | 10GB | 快照 14MB + 海报约 2GB | ✅ |
| R2 出站 | 免费 | — | ✅ |
| D1 | 5GB / 500万行读/天 | 61MB / 用户态查询 | ✅ |
| Pages | 静态不限量 | 3 个 HTML + JSON | ✅ |

## 用户态说明

`fast_worker.py` 已把所有用户态操作收敛到 `UserStore` 类（register / get_marks / set_mark / ensure），
本地实现用内存字典（重启丢失，仅开发用）。

**部署前只需替换 `UserStore` 的 4 个方法体为 `env.DB` 的 D1 SQL**：
- D1 表结构：`user` / `mark` / `answer_log`（见 `build_d1.py`）
- 其余业务代码（宫格/冷启动/筛选/搜索）无需改动，已全部走快照
- 这是上线前最后一步，约 1 小时工作量
