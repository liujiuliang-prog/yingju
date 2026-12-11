# 协作规范（CONTRIBUTING）

> 本文件定义两位协作者在本仓库的**身份、分支、提交、合并、履历**规矩，目的是避免账号混用、归属不清、成果互相覆盖。
> 生效：2026-12-11 · 适用仓库：`liujiuliang-prog/yingju`

---

## 一、身份：两个账号，各自提交，不共用

| 账号 | 角色 | 本地 git 身份（commit author） | commit 前缀 |
|---|---|---|---|
| `oniichanjl` | 代码侧（算法 / 后端 / 前端 / 构建 / 部署） | `oniichanjl <142958893+oniichanjl@users.noreply.github.com>` | `[oniichanjl]` |
| `liujiuliang-prog` | 数据侧（v2.1 标注数据 / 快照 / 校验） | `liujiuliang-prog <liujiuliang-prog@users.noreply.github.com>` | `[liujiuliang-prog]` |

**约定**：

1. 两人各用各的 GitHub 账号与凭证（PAT / SSH），**不共用账号、不互借凭证**——共用账号会丢掉 push 身份、无法审计、且违反 GitHub 服务条款。
2. 每台机器把本地 `user.name` / `user.email` 设成上表对应值。提交前用 `git log -1 --pretty=fuller` 自检 author 是否正确。
3. 每条 commit message 以 `[账号名]` 开头，后面写清做了什么，例：
   ```
   [oniichanjl] refactor: 电影/剧集推荐合并为统一 assemble_curated
   [liujiuliang-prog] data: 重洗 anchor 标签，消除 Melancholy 塌陷
   ```
4. 即使共用账号也挡不住 author 不同，但会丢 push 身份与审计；因此**账号分开 + author 明确 + 前缀标注**三者都要。

---

## 二、分支：`main` 是集成分支，不直接 push

| 分支 | 用途 | 谁可写 |
|---|---|---|
| `main` | 稳定集成态，**受保护**：只接受 PR 合并，禁止直接 push | 仅 PR 合并 |
| `work/oniichanjl` | oniichanjl 的长期工作分支 | oniichanjl |
| `work/liujiuliang-prog` | liujiuliang-prog 的长期工作分支 | liujiuliang-prog |
| `feat/xxx` | 单个功能（如 `feat/tv-cast-graph`） | 创建者 |
| `fix/xxx` | 单个修复（如 `fix/alias-six-ren-xing`） | 创建者 |

**流程**：

```bash
# 各自从最新 main 开工作分支
git switch main && git pull origin main
git switch -c work/oniichanjl      # 或 work/liujiuliang-prog

# 日常提交（author 与前缀按第一节）
git add <文件> && git commit -m "[oniichanjl] feat: ..."
git push -u origin work/oniichanjl
```

- 改到一定阶段在 GitHub 上开 PR：`work/他人分支 → main`，PR 描述写清"谁 / 改了什么 / 为什么 / 怎么验证"。
- 集成由 PR 完成，`main` 上的每条提交都来自一个可追溯的 PR。

---

## 三、归属：按目录明确使用者（机器可读版见 `.github/CODEOWNERS`）

| 范围 | 归属 | 说明 |
|---|---|---|
| `yingju-demo/cloud/src/*.py`（算法 / 后端） | oniichanjl | 推荐引擎、worker 端点 |
| `yingju-demo/static/*`（前端） | oniichanjl | 竖横版界面、渲染协议 |
| `yingju-m1/pipeline/*`、`deploy/*`（构建 / 上传） | oniichanjl | 快照构建、KV 上传 |
| `.github/workflows/*`（部署） | oniichanjl | Actions |
| v2.1 数据产物：`talent_library_v2*.json`、`talent_substitute_map*.json`、`tmdb_map.json`、`Tag_Translation.json`、`yingju-m1/data/**` | liujiuliang-prog | 数据由数据侧产出 / 重洗 / 推送 |
| 代码侧生成物：`face_*.json/csv`、`stereotype_groups.json`、演示 `.html`、快照 `cloud/snapshot/**` | oniichanjl | 这些虽落在 `output/`，但由构建脚本产出，归代码侧 |
| `output/*.md`、`docs/**`（设计书 / 报告 / 交付说明） | 共创 | 文首署名 + 日期 + 版本；谁写谁署名 |

> 注：`output/` 目录是混装的，归属**按文件名粒度**判定（见 `.github/CODEOWNERS`），不按整目录一刀切。

- 改动**不在自己归属范围**的文件，先开 issue / 在 PR 里 @ 对方确认，不擅自改。
- 数据文件与消费它的代码解耦：数据侧只动数据快照，代码侧只动读取逻辑；契约变更双方确认。

---

## 四、履历：所有成果物进仓库，文档带版本头

1. **成果物必须进 git**：交付文档、说明、报告、演示页一律放仓库内（建议 `docs/` 下分类），不再散落在仓库外的临时目录——否则对方 `git pull` 拿不到，等于没交付。
2. 每份文档头部写元信息块：
   ```
   > 作者：oniichanjl / liujiuliang-prog（共创写两人）
   > 日期：2026-12-11
   > 版本：v1.0 · 状态：草稿 / 定稿 / 废弃
   ```
3. 里程碑用 tag 标记，例如 `v3-curated`、`v3.1-tv-cast`、`v3.2-work-alias`，便于回退与对照。
4. 回退安全：新增能力尽量前向兼容（如缺快照时自动降级），并在交付说明里写明"删掉哪个 key / 文件即可回退"。

---

## 五、上面规矩对应的当前状态

- 本地 `oniichanjl` 已登录 git 身份（`git config user.name/email` 已设好）。
- `gh` 尚未登录，**本轮规范文件只在本地，未提交、未推送**；推送需 oniichanjl 先完成 `gh auth login`。
- `/workspace` 根目录的历史交付文档**尚未归位**进仓库，按用户要求稍后处理，不在本轮范围。
