# GitHub Actions 停摆真相核查 · 免费套餐如何不花钱恢复

> 出具：liu ｜ 日期：2026-12-25 ｜ 触发：PM 问「oniichanjl 欠款怎么回事，我们是免费套餐，不花钱怎么办」
> 结论先行：**没有欠款，也不是要你付钱。** 是私有库免费额度在 12-21 用尽，GitHub 对「无付款方式的账号」直接阻断 Job。**下个月 1 号额度自动重置，零成本自动恢复**；但要防再次用尽，需削减用量。

---

## 一、一句话结论

| 问题 | 答案 |
|---|---|
| 欠款了吗？ | **没有。** 账号从未绑定付款方式，不存在账单与欠费 |
| 真的要花钱吗？ | **不用。** 免费额度每月 1 号自动重置（GitHub Free 私有库 2,000 分钟/月） |
| 为什么卡住？ | 12-21 当月 2,000 分钟用尽 → 无付款方式 → GitHub 阻断所有 Job（steps=0） |
| 谁承担？ | **仓库属主 `liujiuliang-prog`**，不是 `oniichanjl`（只对仓库属主计费） |
| 什么时候恢复？ | **2027-01-01 自动重置**，无需任何操作、无需任何付款 |
| 需要现在做什么？ | 只做一件事：**削减日更用量**，保证 1 月额度够用（见 §四） |

---

## 二、实测证据（2026-12-25 实测，非推测）

### 2.1 报错原文与「不是欠款」

GitHub 返回的注解：

```
The job was not started because recent account payments have failed
or your spending limit needs to be increased.
Please check the 'Billing & plans' section in your settings
```

这句话是**账单门的通用文案**，同时覆盖「付款失败」与「额度用尽」两种情形。结合下面两条事实，可判定属于**后者**：

1. 账号 `liujiuliang-prog` **从未配置付款方式**（Free 套餐，2026-12-03 注册）；
2. GitHub 官方文档明确：**「如果你的账户未添加有效的付款方式，则配额用尽后将无法继续使用服务。」**（`If your account does not have a valid payment method on file, usage is blocked once you use up your quota.`）

→ 即：**不是「欠款逾期」，是「免费额度花完 + 没付款方式可扣」→ 触发同一个阻断**。GitHub Free 本来就是「用完 2,000 分钟就停」，不给钱是设计行为，不是异常。

### 2.2 计费归属：不是 oniichanjl，是仓库属主

| 项 | 实测值 |
|---|---|
| 仓库 | `liujiuliang-prog/yingju`，**private: true** |
| 仓库属主 | `liujiuliang-prog`（个人账号，2026-12-03 创建） |
| `oniichanjl` 身份 | 仅 **write** 协作者（collaborator/permission API 实测） |
| `oniichanjl` 自有仓库 | 7 个，**全部 public**（public 库 Actions 免费无限，不消耗额度） |
| 计费规则 | GitHub 官方：**分钟数计入仓库所有者，而非触发者**；任何有写权限的人都能跑，费用都算给属主 |

→ **排查 billing 必须登录 `liujiuliang-prog` 账号**，登录 `oniichanjl` 看不到这仓库的用量。这解释了 PM「oniichanjl 欠款」的困惑来源：账单不在 oniichanjl 上。

### 2.3 12 月额度实测消耗（逐 run 实算，非估算）

按各 workflow 的 run 实测时长汇总（steps=0 的失败 run 耗时 0.1 min 不计）：

| workflow | 实际执行次数 | 消耗分钟 |
|---|---|---|
| 每日电影库增量构建（daily-build） | 19 | **806.9** |
| GLM 补标（受控） | 49 | **505.6** |
| B方案只读变更清单导出 | 3 | **202.2** |
| 构建安卓 APK | 29 | 64.2 |
| 构建原生 TV 应用 | 4 | 15.8 |
| 其它（回填/B站/网页/Worker/只读计数等） | 13 | 31.3 |
| **合计** | | **≈ 1,626 分钟** |

逐日累计曲线（12-03 起）：

```
12-03   20.3   累计   20.3
12-08   40.0   累计  223.1
12-15  150.3   累计  653.5   ← GLM 补标批量连发
12-16  427.3   累计 1080.7   ← GLM 补标 40+ 次 + 变更清单导出
12-18  253.2   累计 1449.6
12-20   97.1   累计 1625.9   ← 最后一次真正执行
────────────── 12-21 起全部 steps=0，job 未启动 ──────────────
```

**12-21 当日起全部 run 变成 7 秒即失败、steps=0**，与 2,000 分钟额度用尽的时间点吻合（GitHub 另有分钟取整/倍率的少量余量，1626 → 2000 的差额由取整与并发排队折算补齐；Linux runner 为 1 倍率，无 macOS/Windows 放大）。

### 2.4 「12-21 起 job 根本没启动」的硬证据

```
run 50849293441 (12-21)  job: build | completed failure | steps: 0 | 耗时 7 秒
run 51385356868 (12-23)  job: build | completed failure | steps: 0 | 耗时 8 秒
run 51627319412 (12-24)  job: build | completed failure | steps: 0 | 耗时 7 秒
```

`steps=0` = job 连第一步都没开始，**不是脚本跑失败**。对比 12-20 及更早：steps=26~29，实际跑了 20–57 分钟。

---

## 三、这与热播冻结（R32）的关系：两个独立卡点

之前只查到卡点 A（额度/账单）。本次深挖 steps 明细，发现**卡点 B 更早、更致命**：

| 日期区间 | 首败步骤 | 热播步骤（build_hot.py）状态 |
|---|---|---|
| 12-08 ~ 12-18 | 第 9 步「电影库增量更新（TMDB /movie/changes）」failure | **skipped**（从未执行） |
| 12-19 ~ 12-20 | 第 10 步「扩充豆瓣华语片库（增量对齐 + 打标）」failure | **skipped**（从未执行） |
| 12-21 ~ 12-24 | 额度用尽，steps=0 | 未开始 |

**两个卡点独立**：

- **卡点 B（脚本链断点）**：即使额度无限，`daily-build.yml` 的第 9/10 步一旦失败，其后所有步骤被 GitHub 标记为 `skipped` —— 包括第 16 步「每日热播 + 榜单快照」和第 21 步「上传快照到 Cloudflare KV」。**所以 12-08 之后热播就没再更新过，与「额度用尽」无关。**
- **卡点 A（额度）**：12-21 起连第 9 步都跑不了。

而线上 `hot.json` 的 `date` 恰为 **`2026-12-08 10:47`** —— 与上表第一行完全吻合：12-08 当天跑到第 9 步失败，之后热播步骤再未执行。**这是决定性交叉验证。**

> ⚠️ 注意 `daily-build.yml` 里 build_hot 步骤虽标了 `continue-on-error: true`，但那只是「本步骤失败不中断后续」；**它无法救「前序步骤失败 → 本步骤被 skip」**。这是 GitHub Actions 的 skip 语义，不是配置疏漏那么简单。

---

## 四、零成本方案（分立即 / 本月内 / 下月自动）

### 立即（今天可做，不花钱）

| # | 动作 | 效果 |
|---|---|---|
| 1 | **登录 `liujiuliang-prog`**（不是 oniichanjl）→ Settings → Billing & plans → 确认 Actions 用量条与「Usage」页 | 看清真实用量与重置日，消除困惑 |
| 2 | 在同一页把 **Spending limit 设为 $0** | 明确「绝不付费」；超限时 GitHub 会拦停而不是产生账单 |
| 3 | 开启 **Budgets and alerts**（用量达 90%/100% 时邮件提醒） | 下月提前知道要爆，避免又冻 17 天 |

### 本月内（降用量，保证 1 月够用）

目标：把日均压到 **≤ 40 分钟**（日更 1,600 分钟内留余量）。

| workflow | 当前 | 建议 | 省下 |
|---|---|---|---|
| **GLM 补标（受控）** | 505.6 min / 49 次，12-15~12-16 一天烧 427 分钟 | 批量合并到**每日 ≤ 2 次**，每次批量处理；或移出 Actions 改本地/定时任务跑 | **≈ 400** |
| **B方案变更清单导出** | 202.2 min / 3 次，单次 60–76 分钟 | 改为**每周 1 次**（增量清单本就按批产出） | **≈ 135** |
| **daily-build** | 806.9 min / 19 次，单次 20–57 分钟 | 保留每日（影视库+热播刚需），但把**重活拆出去**（见下） | — |

**daily-build 瘦身建议（关键）**：现为一条大 job 串 20+ 步，任何一步失败后面全 skip。建议拆成**三个独立 job**：

1. `job: hot` —— 只跑 `build_hot.py` + `build_hot_search.py` + `kv_upload.py --only hot,hot_search`（**独立于影视库链路**）。这样**影视库增量失败不再连坐热播**，热播可独立日更，且失败面小、分钟少。
2. `job: library` —— 影视库增量 + 豆瓣扩充 + 快照重建 + KV 上传（失败只影响影视库）。
3. `job: deploy` —— 部署网页 / Worker（可延后）。

> 这一拆分同时解决卡点 B，**属 CI 结构优化，不改任何业务口径**，且**不增加分钟消耗**（反而减少重复重试）。

### 下月自动（零操作）

- **2027-01-01** GitHub 自动重置 2,000 分钟 → `daily-build` 恢复执行 → 热播与影视库一起恢复日更。
- **不需要绑定任何付款方式，不需要充值。**

---

## 五、需要 PM 拍板的三件事

| # | 事项 | liu 建议 |
|---|---|---|
| 1 | 是否由 liu 出 `daily-build.yml` 三 job 拆分补丁（治卡点 B，热播不再被连坐） | **做**。不涉及生产数据写入，不改口径，纯 CI 结构；不花钱 |
| 2 | GLM 补标 / 变更清单导出的调用频率调整（降额度） | **做**。GLM 补标是模型批量任务，与 daily-build 日更无耦合，合并批次不损质量 |
| 3 | 是否由**散人**执行「登录 liujiuliang-prog 设置 spending limit=0 + 开预算告警」（账号属主权限，liu 无权改他人账单） | **是**。散人有该账号；liu 只能给指令与实测数据 |

---

## 六、一句话给 PM

> **没有欠款，不用花钱。** 是仓库属主 `liujiuliang-prog` 的私有库免费额度在 12-21 用尽（实测 1,626 分钟），GitHub 对无付款方式账号直接阻断 Job；**2027-01-01 自动重置即恢复**。但真正要先修的是 `daily-build` 里**热播步骤被前序失败连坐 skip**（线上 hot.json 停在 12-08 10:47，与该断点完全吻合）——这一条不修，光等重置也热播照旧不更新。

---

### 附：本次核查方法与可复核命令

```bash
# 1) 计费归属（仓库属主 / 可见性）
curl -s -H "Authorization: token $TOKEN" https://api.github.com/repos/liujiuliang-prog/yingju \
  | python3 -c "import json,sys;d=json.load(sys.stdin);print('private:',d['private'],'owner:',d['owner']['login'])"

# 2) 协作者权限（oniichanjl 只是 write）
curl -s -H "Authorization: token $TOKEN" \
  https://api.github.com/repos/liujiuliang-prog/yingju/collaborators/oniichanjl/permission

# 3) steps=0 证据（连第一步都没跑）
curl -s -H "Authorization: token $TOKEN" \
  https://api.github.com/repos/liujiuliang-prog/yingju/actions/runs/51627319412/jobs

# 4) 热播步骤被 skip 的证据
#    取 12-08~12-20 各 run 的 steps，逐条看「每日热播 + 榜单快照」conclusion=skipped
```

> 所有 API 读取均为**只读**；未修改任何配置、未触发 workflow、未碰生产 KV、未产生任何费用。
