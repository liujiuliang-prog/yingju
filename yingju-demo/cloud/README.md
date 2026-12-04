# 影视荐 · Cloudflare 云端部署（KV 版）

> 不使用 R2，**无需绑定信用卡**。快照存 Workers KV，用户态存 D1，前端存 Pages。

## 架构

```
TMDB /movie/changes（每日增量）
   ↓ GitHub Actions 北京时间 00:00（UTC 16:00）
构建期：daily_incremental.py → mirror.db → build_snapshot.py
   ↓                                  ↓
GitHub Actions Cache（增量库）      Workers KV（8 个快照 JSON）
                                       ↓
                              Python Worker（FastAPI）
                                       ↓  D1 用户态
                              Pages 静态 H5（三端共用）
```

## 为什么用 KV 而不是 R2

R2 是 Cloudflare 唯一要求先在后台绑卡开通的产品。KV / D1 / Workers / Pages 免费层都不需要绑卡。
当前快照合计约 17MB（未压缩），KV 免费层给 1GB 存储、单值上限 25MiB、每天 10 万次读，足够 Demo 使用。

### Demo 精简门槛（TMDB ≥ 7.0）

默认快照只收录 TMDB 评分 ≥ 7.0 的影片（8575 部），原库 `mirror.db` 保留全部 21341 部，不删数据。
- 快照体积：catalog 7.79MB / light 3.27MB / index 1.5MB / tags 2.2MB / people 2.0MB
- 调整门槛：设环境变量 `SNAPSHOT_MIN_VOTE`，例如 `0` 即恢复全量
- 冷启动 103 题、各域推荐池均不受影响

## 本地开发

```bash
cd yingju-demo/cloud
python3 build_snapshot.py

# 本地旧版极速 API（读本地文件 + 内存用户态）
cd src && python3 -m uvicorn fast_worker:app --host 127.0.0.1 --port 8103
curl http://127.0.0.1:8103/health
```

前端 `static/config.js` 的 `window.YJ_API_BASE` 控制 API 地址；本地留空即走同域。

## 云端部署

一键脚本：`python3 deploy/bootstrap_cloud.py`（凭证写在 `deploy/secrets.local.env`，已被 gitignore）。

它会完成：
1. 创建 KV 命名空间 `yingju-snapshot-kv`
2. 创建 D1 数据库 `yingju-users` 并用 `schema_user.sql` 初始化用户表
3. 用 REST API 上传 8 个快照 JSON 到 KV
4. 把资源 ID 写回 `wrangler.toml`
5. 部署原生 Python Worker（`src/worker_entry.py`）到 `yingju-api.<subdomain>.workers.dev`
6. 生成 `static/config.js`，部署 Pages 项目 `yingju-web`

### 手动等价命令

```bash
npx wrangler kv namespace create yingju-snapshot-kv
npx wrangler d1 create yingju-users
npx wrangler d1 execute yingju-users --remote --file=schema_user.sql
# 把 id 填进 wrangler.toml
python3 ../../deploy/kv_upload.py
npx wrangler deploy
npx wrangler pages deploy ../static --project-name=yingju-web
```

海报直接使用 `https://image.tmdb.org/t/p/w342/`，不需要自建图床。

## 每日更新（电影，增量）

仓库根工作流 `.github/workflows/daily-build.yml`：
- 每天 **UTC 16:00 = 北京时间次日 00:00** 触发，也可手动 `workflow_dispatch`
- 从 GitHub Actions Cache 恢复 `mirror.db.gz`（首次用仓库 `bootstrap/mirror.db.gz` 引导）
- 跑 `daily_incremental.py`：TMDB `/movie/changes` 只取变更 ID，六域 + 6.2/40 门槛，UPSERT 变更片
- 重建快照（≥7.0 门槛），用 `deploy/kv_upload.py` 覆盖 KV 中的 8 个 key
- 压缩电影库并写回 Actions Cache，部署网页版到 Pages

当前阶段**只上线电影**；剧集 / 综艺前端仅保留空栏目。

需要的 GitHub Secrets：`TMDB_API_KEY`、`CLOUDFLARE_API_TOKEN`、`CLOUDFLARE_ACCOUNT_ID`。

## 免费额度核对

| 服务 | 免费额度 | 本项目用量 | 是否够 |
|---|---|---|---|
| Workers | 10万请求/天 | 假设日活 1000 × 20 请求 = 2万 | ✅ |
| Workers KV | 1GB / 10万读 / 1000写/天 | 17MB / 8 key / 每日 8 次写 | ✅ |
| D1 | 5GB / 500万行读/天 | 仅用户表，几 MB | ✅ |
| Pages | 静态不限量 | 3 个 HTML + config.js | ✅ |
| Actions Cache | 10GB/仓库 | 36MB 增量库 | ✅ |

## 用户态说明

`src/worker_entry.py` 的所有用户态操作直接走 D1：
- `app_user` / `mark` / `answer_log`（见 `schema_user.sql`）
- 影片数据不进 D1，详情/筛选/搜索全部读 KV 快照
- 老版 `fast_worker.py` / `kv_worker.py` 保留为本地调试参考，云端不使用
