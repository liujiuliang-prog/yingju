# `filter/query`、`count` 空 body 抖动 —— 代码层定位报告

> 只读定位，未改任何代码。日期 2026-12-15。结论：**散人报告属实，根因是空筛选条件触发"全量快照加载 + 全量排序"的重路径，在 Worker isolate 冷启动/资源紧张时超出 Cloudflare CPU/内存上限，抛 1101/1102。不是空 body 解析问题。**

## 一、现象复现（线上只读实测）

| 请求 | 采样 | 结果 | 失败率 |
|---|---|---|---|
| `POST /v1/filter/query` body `{}` | 40 次 | 200×26 / **503(1102)×12** / **500(1101)×2** | **35%** |
| `POST /v1/filter/query` body `{"work_type":"movie","genres":["剧情"]}` | 40 次 | 200×38 / 503×2 | 5% |
| `POST /v1/filter/count` body `{}` | 10 次 | 200×4 / 503×4 / 500×2 | 60% |

补充观测：空 body 的 200 响应耗时在 **0.6s（热缓存）与 2.5~4.0s（冷 isolate）** 间跳变；带条件稳定在亚秒。错误码两种：
- `1102` = Worker 超出资源限制（CPU 时间/内存）——主因；
- `1101` = Worker 抛出未捕获异常。

## 二、代码路径分析

### 入口（路由，6718-6721）
```python
if method == "POST" and path == "/v1/filter/query":
    return await filter_query(env, to_py(await request.json()), g("lang", "zh"))
if method == "POST" and path == "/v1/filter/count":
    return await filter_query(env, to_py(await request.json()), g("lang", "zh"), True)
```
`{}` 是合法 JSON，`request.json()` 不抛错——**排除"空 body 解析失败"假设**。

### 分支一：带 `channel` 走轻量路径（5004-5005）
```python
if f.get("channel") in WORK_TYPES:   # WORK_TYPES=("series","variety","anime")
    return await filter_works(env, f, lang, count_only)
```
注意：散人用的 `work_type=movie` **不在** WORK_TYPES（只有剧集/综艺/动漫），所以电影带条件**并不走这条**，仍走下面的电影全量路径——这解释了为什么电影带条件仍有 5% 失败。

### 分支二：电影/默认路径（5006-5088）——问题所在
```python
light, meta, index, _, by_id = await light_ctx(env, lang)   # 加载4个大KV快照
...
ids = set.intersection(*sets) if sets else None             # 空body → sets=[] → ids=None
rows = [by_id[i] for i in ids if i in by_id] if ids is not None else light["items"]
#                                                              ↑ 空body取全量 ~21290 部
...
rows = sorted(rows, key=key)                                 # 全量排序
if count_only: return J({"total": len(rows)})
return J({"items": [brief(m,dn,lang) for m in rows[off:off+lim]], ...})
```

**空 body 的重操作链**：
1. `light_ctx()` 从 KV 并行加载 4 个快照：`light`（全量 ~21290 部影片）、`meta`、`index`（3.5MB）、`tags`（5.15MB），并 `json.loads` 解析。冷 isolate 缓存未命中时这是主要 CPU 开销（代码注释自承索引解析要 280~315ms）。
2. `sets=[]` → `ids=None` → `rows = light["items"]`（**全量 21290**）。
3. `sorted(rows, key=key)` 对全量做 Python 排序。
4. 即使只返回 60 条，第 1~3 步已对全量做完。

带条件（如 `genres`）时 `sets` 非空 → `ids` 为命中集合（远小于全量）→ `rows` 只取命中项，排序量骤降，故稳定。

### 缓存放大冷启动差异（149-157, 275-288）
```python
CACHE = {}   # 模块级全局缓存
async def kv_json(env, name):
    if name in CACHE: return CACHE[name]        # 热命中：0成本
    raw = await env.KV.get(name, "text")
    data = json.loads(to_py(raw))               # 冷启动：完整解析
    CACHE[name] = data
    return data
```
Cloudflare Workers 每个 isolate 有独立 `CACHE`，且会被回收。空 body 请求若落到**新 isolate**（缓存空），要重新解析全部大快照 + 全量排序 → CPU 时间逼近上限 → 偶发 1102/1101。这就是"200 与 503 抖动"的直接机制：**同一端点在不同 isolate 冷热状态下表现不同**。

## 三、根因结论

**不是空 body 本身的问题**，而是三层叠加：
1. **触发条件**：空 body ⇒ 无筛选 ⇒ 走电影全量路径（全量加载 + 全量排序）；
2. **放大因素**：该路径依赖 4 个大 KV 快照 + `CACHE` 模块缓存，冷 isolate 未命中时 CPU/内存开销陡增；
3. **结果**：偶发超过 Cloudflare 单请求资源上限 → 1102（超限）/ 1101（未捕获异常）→ 客户端看到 503/500。

带条件失败率 5%（而非 0）也印证：即使带条件，电影分支仍会 `light_ctx` 加载全快照，冷 isolate 同样有风险，只是排序量小、更不易超限。

## 四、是否需要修 / 建议方向（供 liu 决策，本轮不改）

线上真实筛选**都带条件**，空 body 只在你我压测/探测时出现，属**低频边缘 case**，不构成线上功能故障。但 35% 失败率说明全量路径确实脆弱，建议按优先级：

- **P2（推荐）**：给 `filter_query` 加轻量兜底——`count_only` 时空 body 可走 `len(light["items"])` 免排序；query 空 body 限制 `limit` 或在入口为无筛选请求设短路。改动小、风险低。
- **P2**：`light_ctx` 对 `filter` 场景关闭不需要的 `tags`（`need_tags=False`），省 5.15MB 解析——代码已支持该参数（275 行），只是 `filter_query` 没用。
- **P3**：路由层统一 `try/except` 包裹，把未捕获异常转成友好 400/500 JSON，避免裸 1101 暴露给客户端。

**注意**：`work_type=movie` 不在 `WORK_TYPES`（只有 series/variety/anime），电影带条件仍走全量路径——若要让电影也走轻量路径，需确认 `filter_works` 是否支持电影，这是一处潜在的设计不一致，值得单独评估，不宜在本次抖动修复里顺带改。

## 五、数据留档

- 空 body 40 次：`200×26 / 503(1102)×12 / 500(1101)×2`
- 带条件 40 次：`200×38 / 503×2`
- 空 body 200 响应耗时跳变：`0.6s ~ 4.0s`（冷/热 isolate 差异）
- 全部为线上只读 POST 探测，未登录、未写数据、未部署。
