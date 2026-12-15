# 智谱 GLM 免费额度 · 使用与轮换说明

> 本文件不含任何真实 key。所有 key 只通过环境变量 / Cloudflare Secret 注入，绝不写入仓库文件。

## 0. 现状与结论（已实测）

- 你给的 key **可用**，走智谱 OpenAI 兼容接口 `https://open.bigmodel.cn/api/paas/v4/chat/completions`。
- 免费模型只有两个：
  - `glm-4-flash`：非推理、快、极省（5 部电影补标约 1200 tokens），**补标/问答首选**。
  - `glm-4.5-flash`：推理型、更强但慢、费 token，`max_tokens` 要给到 1024+ 才有最终答案。
- `glm-4.5-air`、`glm-4-flashx` 等返回 429「余额不足/需资源包」，**不能用**，别选。
- ⚠️ 该 key 已在聊天与截图中明文出现，**建议轮换**（见第 3 节）。

## 1. 用途 A：给数据库补标（交给散人，在有数据的环境跑）

已产出三样东西：

| 文件 | 作用 |
|---|---|
| `yingju-m1/pipeline/ai_tagging.py` | 已修复提示词：明确「冒号前是大类不可输出，只填冒号后子类」。实测《肖申克的救赎》从错误的「剧情」修正为「现实主义」。 |
| `yingju-m1/pipeline/config.env.example` | 配置模板（仅占位符）。复制为 `config.env` 填 key；`config.env` 已被 gitignore 忽略。 |
| `yingju-m1/pipeline/glm_sample_review.py` | 200 部样本脚本：**只读** mirror.db/raw，调 GLM 后导出审阅 CSV（tmdb_id / GLM 标签 / 现有规则标签 / 冲突），不写生产库。 |

给散人的执行步骤：

```bash
cd yingju-m1/pipeline
export LLM_API_KEY='这里填key'          # 只进内存，不落盘
python3 glm_sample_review.py --limit 200        # 默认 glm-4-flash
# 产出 data/review/glm_sample_200.csv → 人工审阅
```

审阅要点：子类是否落在冒号后的枚举里、与 rule 标签的冲突是否可接受、体验层 7 维是否合理。
**审阅通过前不要跑全量、不要写生产库。** 融合规则：rule 与 ai 一致→保留 rule；不一致→取高置信；双低置信→入人工队列。

> 沙箱这边 `data/raw/` 缺失、`mirror.db` 为空，全量补标只能在散人有数据的环境跑。

## 2. 用途 B：网页 AI 对话改为「智谱优先」（需你确认后部署）

已在 `cloud/src/worker_entry.py` 把 AI 调用改成**智谱优先、Workers AI 兜底**，目的就是省下 Workers AI 每天 1 万 Neurons（我们自身紧张额度）：

- **有智谱 key 时**：所有常规请求默认走智谱免费额度——`default`/其他别名→`glm-4-flash`（快省），`smart`/`glm`→`glm-4.5-flash`（更强）。不再消耗 Neurons。
- **无智谱 key 时**：行为与改动前完全一致，回退 Workers AI（`env.AI.run`），不影响原功能。
- 智谱 key 只读 `env.ZHIPU_API_KEY`（Cloudflare Secret），**没写进 wrangler.toml**；`/health` 新增 `zhipu:true/false` 回显是否注入（只回显布尔，不泄露 key）。
- 分流逻辑 6 个分支已离线测试通过。

**⚠️ 关键前提：散人存的 key 在 GitHub Actions Secrets，Worker 读不到。** 要让线上真正切到智谱，必须在 **Cloudflare 侧单独注入一次**：

```bash
cd yingju-demo/cloud
npx wrangler secret put ZHIPU_API_KEY     # 交互式粘贴完整 id.secret，存进 Cloudflare
npx wrangler deploy                       # 部署 Worker（需你确认）
# 验证：GET  https://api.truegrid.cc.cd/health  → 应见 "zhipu":true
#       POST https://api.truegrid.cc.cd/v1/ai/chat
#         header: X-Ops-Key: <运维key>
#         body:   {"messages":[{"role":"user","content":"你好"}]}   → provider="zhipu"
```

> 沙箱无 wrangler、也无 Cloudflare API 凭证，因此注入 Secret + 部署这两步需在有凭证的用户侧执行；你确认后我把改动 push，你再跑上面两条命令即可。
> 本地开发可放 `cloud/.dev.vars`（`ZHIPU_API_KEY=xxx`），已加入 gitignore，切勿提交。

**CI 覆盖坑（未改，避免影响每日自动流程）**：`daily-build.yml` 第 31 行只用 `TMDB_API_KEY` 覆写 `config.env`。将来若要在 CI 里跑补标，需把 LLM 三行与 TMDB 行写进同一次写入，否则补标读不到 key。本轮散人手动跑，不受影响。

## 3. key 轮换步骤（建议做，因为已明文暴露）

1. 打开 BigModel 平台 → API Key 页面（就是你截图的那个页面）。
2. 点「新建 API Key」，生成一只新的（新串形如 `id.secret`）。
3. 用新 key 替换两处：
   - 散人补标：更新他 `export LLM_API_KEY='新key'`；
   - 网页对话：`npx wrangler secret put ZHIPU_API_KEY` 重新粘贴新 key。
4. 确认新 key 都能用后，回到 BigModel 页面**删除旧的**那只（截图里第二行右侧「删除」）。
5. 之后 key 只在环境变量 / Secret 里流转，不再发到聊天或截图。

## 4. 本次改动文件清单

- `yingju/yingju-m1/pipeline/ai_tagging.py`（修提示词）
- `yingju/yingju-m1/pipeline/config.env.example`（新增模板）
- `yingju/yingju-m1/pipeline/glm_sample_review.py`（新增样本脚本）
- `yingju/yingju-demo/cloud/src/worker_entry.py`（接入智谱渠道）
- 本说明文件

> 尚未提交、尚未部署。等你确认后再 push 与部署。
