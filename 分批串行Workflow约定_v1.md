# 分批串行 Workflow 约定 v1

## 适用范围
凡「同一 workflow 分批运行、每批都把产物 commit 推回同一分支」的场景（如 GLM 补标 `glm_tagging.yml`），
必须遵守以下写法。反面案例：b02 批打标成功但 `git push` 被 `fetch first` 拒绝、产物丢失——根因是各 run
在彼此之前 checkout，前一批先推、后一批非 fast-forward。

## 强制检查清单

1. **checkout 拉完整历史**
   ```yaml
   - uses: actions/checkout@v4
     with:
       fetch-depth: 0
   ```
   浅克隆（默认 depth=1）下 rebase 会失败。

2. **concurrency 串行**
   ```yaml
   concurrency:
     group: <任务组名>
     cancel-in-progress: false
   ```
   防并发抢库；`false` 保证排队不取消。

3. **分页游标必须稳定**
   - 脚本查询用 `LIMIT ? OFFSET ?`，**排序加唯一键**（如 `tmdb_id`）做 tiebreaker，
     否则分页会重复/漏数据。
   - 只读脚本（不写源表）缺口集合固定，靠 offset 推进全量；`LIMIT N` 无 offset 永远只取前 N 部。

4. **产物文件名带批次标签**（如 `glm_b02_n200.csv`），分批互不覆盖、可追溯。

5. **提交前 rebase（关键，防 b02 坑）**
   ```bash
   git add <产物目录>
   if ! git diff --cached --quiet; then
     git commit -m "..."
     git pull --rebase origin main
     git push
   fi
   ```
   `git pull --rebase` 必须在 `git push` 前，把本地产物 commit 叠到远端最新之上。
   缺这步 = 后一批必撞 push 冲突。

6. **timeout 留余量**：按单批实际耗时估（含重试），不要用默认或过小值。

## 范本
`.github/workflows/glm_tagging.yml`（commit 9ab291d 起）为符合本约定的参考实现。

## 不适用
`daily-build.yml`、`build-bili.yml` 属「单一构建、定时/手动触发、一次性提交」，非分批串行，
不在本约定范围；若将来改成分批，同样适用以上清单。
