# Issue · 分享"直达"能力矩阵落地 + 100 分详情页数据接通

> 背景：用户真机反馈 Stremio 分享跳转直接进 APP 体验好，要求"推广到所有平台"，定标：到搜索栏 80 分、直达详情页 100 分。
> 本端（客户端）已完成 v2.7.1 / v1.0.13 改造，以下事项需后端/部署侧配合。

## 1. 服务端规则表同步（低优先，热更新即可）

`app_routing_rules.json` 与 `worker_entry.py` 的 `APP_ROUTING_DEFAULT` 中，Netflix 模板顺序已在本仓库快照/worker 里改好，部署时确保线上同步：

```json
"uri_templates": ["nflx://www.netflix.com/search?q={query}", "netflix://"]
```

原因：`nflx://` 裸 scheme 在 TV 端常只开主菜单，放首位会掩盖带词搜索能力。带词在前、裸 scheme 兜底。

其余平台维持现状即可。后续如查证到新的可靠带词深链，服务端热更新无需出包。

## 2. 手机端新能力依赖 `/v1/app_routing_rules`（需确认接口可用）

手机壳 v1.0.13 新增：网页从 `GET /v1/app_routing_rules` 拉规则表，按已装应用包名匹配 `{query}` 深链模板，经桥接 `launchTargetV2()` 带词直达。

- 该接口 TV 端已在用（`ApiClient.appRoutingRules()`），确认线上正常返回即可。
- 手机网页拉不到时自动降级"标准搜索意图"，功能不落空——**此项不是阻塞项**，但部署后手机端才能享受 Netflix/B站/Plex/Stremio 的专属深链。

## 3. 升到 100 分：补齐作品 imdb_id 数据源（核心，需后端改造）

**现状**：所有 24 平台里只有 Stremio 支持 `{imdb_id}` 详情页深链（`stremio:///detail/movie/{imdb_id}`），但后端作品数据当前不含 imdb_id，只能走搜索页（80 分）。

**要做的**：
1. `brief()` 生成作品 dict 时增加 `imdb_id` 字段。取数二选一：
   - TMDB `external_ids.imdb_id`（详情接口 `append_to_response=external_ids`，需确认限流）；
   - 或本地 IMDb Top250 榜单（`charts.json` 已有 450 个 `tt...` ID）按标准化标题映射。
2. `/v1/recommend/curated`、`/v1/recommend/tv/curated`、`home_grid` 的返回项带上 `imdb_id`。

**客户端已就位**（本端已完成，无需散人改）：
- `WorkItem` 增 `imdbId` 字段、`ApiClient.parseItems()` 解析 `o.optString("imdb_id")` —— **待接通，当前未伪造 ID**。
- 一旦后端下发 imdb_id，Stremio 自动走详情页，卡片副标变 `直达详情 · 100`。

> 请散人确认：是否接受补 imdb_id 字段？若接受，本端随即接通解析逻辑（一行解析 + 传参），下个包即可直达详情页。

## 4. 部署清单

- [ ] CF Pages：新 `static/index.html`（含 `launchTargetV2` / `loadLaunchRules`）部署后，手机端专属深链生效。
- [ ] 后端 Worker：`/v1/app_routing_rules` 线上确认可用。
- [ ] 后端 Worker：Netflix 模板顺序同步（第 1 节）。
- [ ] 后端 Worker：imdb_id 字段（第 3 节，待拍板）。

## 5. 能力矩阵（结论）

80 分已覆盖约 20/24 平台；100 分仅 Stremio 具备能力，卡在数据源。VLC/MX 是本地播放器能力边界，代码无法突破。详见设计书附录 C。
