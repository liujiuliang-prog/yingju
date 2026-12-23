# 平替映射表 v0.3 口径统一 · 返工清单（给散人）

> 日期：2026-12-23
> 结论先说：**v0.1 / v0.2 / 无后缀版本全部作废，只有第三方修订的 v0.3 是正确的。**
> 东亚女已按 v0.3 重建并归档，可直接投入使用。
>
> **执行状态（2026-12-23 17:00 最终更新）：本清单的「5 类返工」已被取代，无需执行。**
> 用户已提供全部 5 类（东亚男/东亚女/欧美女/欧美男/其它男）的第三方 **v0.3 修正版**，
> 全部校验通过并归档重建（合计 2410 人），见 `output/README.md` 进度表。
> **其它女不做平替**（人少，产品决策，永久排除）。
> 散人剩余待办只有：总库按 5 类名单扩量（缺 49 人）并同步 meta.category_counts，
> 待模型档位恢复后执行。下方字段契约、自查脚本与路径规范仍作验收依据留档。
>
> 历史状态：16:43 曾标注「冻结暂缓」；更早版本由低配模型（gemini 3.5 flash lite）
> 在额度耗尽下生成，相似度与匹配类型退化为占位值，全部作废。

---

## 〇、为什么作废（逐条证据）

对照 `output/_deprecated_v0.1-v0.2_平替表/`（旧版留档，只读）与
`output/substitute_csvs/东亚女_Top5平替对照表_v0.3.csv`（权威基准）：

| 项 | 旧版（v0.1/v0.2/无后缀） | v0.3 权威版 | 判定 |
|---|---|---|---|
| 东亚女名单条数 | 261 | **489** | 旧版**漏 237 人（48%）** |
| 字段数 | 21 | **43** | 旧版**缺 22 个字段** |
| 相似度取值种类 | 2 种（1.0 / 0.9） | **363 种**，范围 0.4012–0.980001 | 旧版是**占位值**，非真实计算 |
| 匹配类型 | 仅 STRONG(1295) / WEAK_RELAXED(10) | EXACT 1360 / STRONG 1024 / NEAR 58 / WEAK 1 / CROSS_ANCHOR 2 | 旧版**判定被简化** |
| 平替来源标注 | 无 | `平替来源1..5` 逐个标 TV / 电影 | 旧版**丢失影视区分** |
| 人口学字段 | 无 | birth_year / gen_zh / country_code / country_zh / gender_cn / birth_year | 旧版全丢 |
| 标签体系 | 仅 soft_tags_zh | + emotional_anchor / visual_vibe_tags / acting_style_tags / career_tier / 命中维度 | 旧版**维度塌缩** |
| 命中标签 | 模板化（全表同一组） | 逐人差异化 | 旧版是**模板填充** |

散人旧版里 `朴宝英` 的平替是 `孔晓振/郭善英/韩孝周`，相似度全 1.0；
v0.3 是 `金瑟琪/尹莎凤/朴信惠/安恩真/徐惠媛`，相似度 0.9067/0.8776/0.8633/0.8025/0.8024。
**结果是不同的人**，不是精度差异。

另外发现名单层漏洞：v0.3 的 13 位平替演员（尹莎凤、金智恩、郑彩娟、朴彩英、朴艺荣、
闵都凞、南志铉、金是弦、卢允瑞、刘仁英等）**在旧版终极总库里查不到**——
说明旧版总库本身也漏人，需要按 v0.3 扩量。

---

## 一、唯一权威基准（已归档，无需你再做东亚女）

| 文件 | 内容 |
|---|---|
| `output/substitute_csvs/东亚女_Top5平替对照表_v0.3.csv` | 东亚女权威原表，489 行 × 43 列，**原样保留未改动** |
| `output/tagged_sab_subcatalogs/东亚女_v0.3.json` | 东亚女重建子库，489 条，`items[]` 结构，`substitutes_top5` 带真实 score / match_type / source |
| `output/tagged_sab_subcatalogs/东亚女_v0.3.csv` | 同上，CSV 版 |

`东亚女_v0.3.json` 单条结构：

```jsonc
{
  "tmdb_person_id": "83036",
  "name": "朴宝英",
  "original_name": "박보영",
  "gender_cn": "女", "category": "东亚女", "grade": "S",
  "accolade_type": "Accolade_Award", "source": "TV", "role": "Actor",
  "birth_year": "1990.0", "gen_zh": "1990后",
  "country_code": "KR", "country_zh": "韩国",
  "genres": "爱情/偶像、家庭/生活",
  "emotional_anchor": "Anchor_Sunny",
  "visual_vibe_tags": "Visual_Soft",
  "acting_style_tags": "Style_Natural、Func_Everyman",
  "career_tier": "", "soft_tags_zh": "明朗治愈、淡颜邻家、…",
  "tag_source": "unified_v3.0_revised", "tag_schema": "v3.0",
  "entity_key": "tmdb:83036",
  "tv_count": 8, "works": "某天，灭亡从我家玄关进来了…",
  "substitutes_top5": [
    { "name": "金瑟琪", "tmdb_person_id": "", "grade": "", "score": 0.906701,
      "match_type": "EXACT", "source": "TV", "hit_tags": ["小人物视角","生活流自然派","淡颜邻家"] }
  ]
}
```

> `tmdb_person_id` / `grade` / `works` 来自终极总库合并，**总库里没有的留空字符串，不要编造**。

---

## 二、需要返工的 5 个分类

`东亚男` / `欧美女` / `欧美男` / `其它女` / `其它男`

**输出位置**（注意用正斜杠，不要用 Windows 反斜杠）：

```
output/substitute_csvs/<分类>_Top5平替对照表_v0.3.csv
output/tagged_sab_subcatalogs/<分类>_v0.3.json
output/tagged_sab_subcatalogs/<分类>_v0.3.csv
```

**必须满足**：

1. **列集合与 v0.3 完全一致（43 列，顺序也一致）**，以
   `output/substitute_csvs/东亚女_Top5平替对照表_v0.3.csv` 的表头为模板。
   缺的 22 个字段一个都不能少。
2. **名单覆盖要全**：不能只交 261 人级别的规模。S 级名单口径按
   `output/tv_s_nominees_full.json`（11 地区奖项入围名单去电影重合后 **1020 人全保留**），
   东亚女 489 已是基准，其余分类按同口径给全量，不要抽样缩水。
3. **相似度必须是真实计算值**：禁止出现全表只有 1.0 / 0.9 两种取值的情况；
   同一分类内相似度取值种类应与名单规模同量级（东亚女 489 人 → 363 种）。
4. **匹配类型必须按电影侧口径分级**：`EXACT / STRONG / NEAR / WEAK / CROSS_ANCHOR`，
   不要只用 STRONG 一种。
5. **平替来源必须逐个标注**：`平替来源1..5` 逐个写 `TV` 或 `电影`，
   用于「同账号双端推荐不同」的影视来源分流（已在双端上线，缺这个字段会直接出错）。
6. **人口学字段补全**：`birth_year / gen_zh / country_code / country_zh / gender_cn / role /
   accolade_type / career_tier`，缺失就补，查不到留空字符串但**不要瞎填**。
7. **零空值**：同一行不允许整列为空；确实查不到的单值字段留空是允许的。
8. **禁止自指**：平替1..5 不得包含本人；组内不得重复。

---

## 三、终极总库要同步扩量

`output/ultimate_影视影人总库.csv/.json` 当前 2649 条，其中东亚女只有 261 条。
按 v0.3 基准，东亚女应是 489 条。**总库必须按新名单重建并同步更新 meta.category_counts**，
否则分类子库与总库对不上，后端 `/v1/person/search` 会漏人。

---

## 四、提交前自查脚本（必须全过）

```bash
python3 - <<'EOF'
import csv, collections, sys
p='output/substitute_csvs/东亚男_Top5平替对照表_v0.3.csv'
rows=list(csv.DictReader(open(p,encoding='utf-8-sig')))
cols=list(rows[0].keys())
ref=list(csv.DictReader(open('output/substitute_csvs/东亚女_Top5平替对照表_v0.3.csv',encoding='utf-8-sig')).fieldnames)
assert cols==ref, f'字段不一致\n本表:{cols}\n基准:{ref}'
names=[r['name'] for r in rows]
assert len(names)==len(set(names)), 'name 有重复'
for r in rows:
    subs=[r[f'平替{i}'] for i in range(1,6) if r.get(f'平替{i}','').strip()]
    assert r['name'] not in subs, f"自指: {r['name']}"
    assert len(subs)==len(set(subs)), f"组内重复: {r['name']}"
    for i in range(1,6):
        s=r.get(f'相似度{i}','').strip()
        if s: assert 0<=float(s)<=1, f'相似度越界 {r["name"]} {s}'
sims=[float(r[f'相似度{i}']) for r in rows for i in range(1,6) if r.get(f'相似度{i}','').strip()]
assert len(set(sims))>len(set(round(x,1) for x in sims))*3, f'相似度疑似占位（仅{len(set(sims))}种）'
mt=collections.Counter(r[f'匹配类型{i}'] for r in rows for i in range(1,6) if r.get(f'匹配类型{i}','').strip())
assert len(mt)>=3, f'匹配类型只有 {dict(mt)}，疑似简化'
for i in range(1,6):
    for r in rows:
        if r.get(f'平替{i}','').strip():
            assert r.get(f'平替来源{i}','').strip() in ('TV','电影'), f'平替来源{i} 缺失或非法: {r["name"]}'
print('✅ 全部检查通过')
EOF
```

---

## 五、路径规范（这次踩过的坑）

上一版 push 上去的 33 个文件路径是 **`output\substitute_csvs\xxx.csv`** 这种 Windows 反斜杠，
在 Git 里被当成「文件名里带反斜杠的单个文件」，不是目录，脚本按 `output/substitute_csvs/xxx.csv`
读会直接 FileNotFoundError，在 Windows 上 checkout 还会报 invalid path。

**本轮一律用正斜杠**，并在提交前 `git ls-files output/ | grep '\\\\'` 自检（应为空）。
已由我统一修正过一遍，如再出现请自查。

---

## 六、验收清单

- [ ] 5 个分类各产出 CSV + JSON + CSV 三份，路径为正斜杠
- [ ] 每份列集合与 `东亚女_Top5平替对照表_v0.3.csv` 完全一致（43 列）
- [ ] 名单为全量口径，S 级 1020 人名单无遗漏
- [ ] 相似度为真实值，取值种类 ≥ 名单规模 × 0.5
- [ ] 匹配类型 ≥ 3 种，含 EXACT
- [ ] 平替来源 1..5 逐个标 TV / 电影
- [ ] 人口学字段补全，零整行空缺
- [ ] 终极总库同步扩量并更新 meta.category_counts
- [ ] 第四节的自查脚本全部通过
