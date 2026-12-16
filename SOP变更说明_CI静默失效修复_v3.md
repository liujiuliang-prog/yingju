# SOP 变更说明 · CI 静默失效修复（v3）

> 归档日期：2026-12-16　｜　发起：[Dev Leader: liu]　｜　关联：Issue #3、commit `fb3a0a9`
> 适用：GLM 分批补标流水线（b01~b39）审阅产物的自动校验链路

---

## 一、变更摘要（TL;DR）

补标产物由 `github-actions[bot]` 用 `GITHUB_TOKEN` 提交，而 GitHub 规定**此类 push 不触发其他 workflow**，导致独立校验 workflow 对全部批次产物**静默失效**——此前显示的"CI 全绿"都是手动触发的结果，并非每批自动校验通过。

修复：**把硬校验内嵌进补标 workflow 自身的提交步骤之前**。校验失败即 job 失败、产物不提交，从此不依赖跨 workflow 触发。已在 CI 上用验证批 b99 真实验证通过。

---

## 二、熔断原因（问题根因链）

| 环节 | 事实 |
|---|---|
| 提交方式 | `glm_tagging.yml` 用 `github-actions[bot]` + `GITHUB_TOKEN` 提交产物（commit `31a9d78` 作者确为 bot） |
| GitHub 机制 | GITHUB_TOKEN 创建的 push **不触发**其他 workflow（防递归设计） |
| 后果 | `validate-review-tags.yml` 的 `push: paths` 触发对 b01~b39 全部 bot 产物**从未生效** |
| 误判来源 | 此前所有"CI 全绿"均为手动 `workflow_dispatch` 的结果，≠ 批次自动过校验 |
| 触发熔断 | 散人据此误判 b04 已过 CI，自行触发 b05；核实后发现校验链路静默失效 |

**危险性**：比 CI 拦截更甚——拦截会显式报错停下，静默失效是"看起来全绿、实际没校验"，若不在早期发现，后续 30+ 批产物将全部裸奔。

---

## 三、修复改动

### 3.1 代码改动（commit `fb3a0a9`）

文件：`.github/workflows/glm_tagging.yml`

在「运行 GLM 打标」之后、「提交审阅产物」之前插入一步：

```yaml
- name: 硬校验审阅产物（失败即卡死，不提交）
  env:
    BATCH: ${{ inputs.batch }}
    OFFSET: ${{ inputs.offset }}
    LIMIT_N: ${{ inputs.limit }}
  run: |
    set -e
    cd yingju-m1/pipeline
    TAG="${BATCH:-o${OFFSET}}"
    CSV="../data/review/glm_${TAG}_n${LIMIT_N}.csv"
    RAW="../data/review/glm_${TAG}_n${LIMIT_N}_raw.jsonl"
    [ -f "$CSV" ] || { echo "::error::产物不存在：$CSV"; exit 1; }
    args=(--csv "$CSV" --source ai_tagging.py --profile auto)
    [ -f "$RAW" ] && args+=(--raw "$RAW")
    python3 validate_review_tags.py "${args[@]}"
```

**卡死逻辑**：校验失败 → `set -e` 令该 step 失败 → job 失败 → 后续「提交审阅产物」step 不执行 → 不合规产物根本不进仓库。彻底绕开 GITHUB_TOKEN 跨 workflow 触发限制。

### 3.2 关联提交

| commit | 内容 |
|---|---|
| `fb3a0a9` | SOP v3：内嵌硬校验到补标 workflow |
| `878d45b` | 清理验证批 b99 产物（offset=0 与 b01 重复，测试用，不入库） |

### 3.3 保持不变

- 校验器 `validate_review_tags.py` 的双 profile（`auto`/`strict`/`batch`）逻辑不变（v2，commit `8c12d5b`）。
- 独立的 `validate-review-tags.yml` 保留，作为**手动全量兜底巡检**（`workflow_dispatch`），但不再作为批次自动校验的依托。
- 红线不变：不入库、不写生产 `mirror.db`/tag 表、不触发 daily-build、不碰线上 KV、不部署、key 只走 Secret；入库决策权与回滚归 liu。

---

## 四、验证

| 验证项 | 方法 | 结果 |
|---|---|---|
| 正向 | 本地复现内嵌命令跑 b04 | 通过（1843 单元合法） |
| 负向 | 注入臆造词缺陷样本 | 卡死（exit 1，精准定位枚举外取值） |
| YAML 语法 | `yaml.safe_load` | OK |
| **CI 真实验证** | 触发验证批 b99（limit=5，run `49693491175`） | success；job 步骤「硬校验审阅产物」= completed/success；日志含 `profile=batch` + `结论: 全部通过`，确认**真实执行、非跳过** |

---

## 五、验收结果（b04 / b05）

| 批次 | 行数 | 采纳值单元 | id 段 | 结论 |
|---|---|---|---|---|
| b04 | 199（标称 200 缺 1，batch 不卡死） | 1843 全合法 | 6936~9609（b03 末 6916，无重叠） | 合格 |
| b05（v3 上线前产出，已手动补验） | 200 | 1933 全合法 | 9611~10865（b04 末 9609，无重叠） | 合格 |

---

## 六、后续校验口径（自 v3 起生效）

> **每批产物过没过校验，看该批自身 workflow 的「硬校验审阅产物（失败即卡死，不提交）」步骤结果即可**——绿=通过并已提交，红=失败且产物未进仓库。

- 无需再手动 dispatch 独立校验 workflow 来确认单批；
- 独立 `validate-review-tags.yml` 仅在需要"全量历史产物兜底巡检"时手动触发；
- 熔断条件：任一批次「硬校验审阅产物」步骤红，或协作者侧卡点（额度/key/传产物/rebase 冲突）→ 暂停后续派发、保留现场、报 liu 定位。

---

## 七、相关留痕

- 止损评论：`7755838616`（暂停 b06+）
- 恢复评论：`7756043075`（从 b06 恢复连续推进，offset=1000）
- 协同讨论：Issue #3
- 详细排障记录：`/workspace/Issue3_10部补标_复核口径_备查.md` 第八节
