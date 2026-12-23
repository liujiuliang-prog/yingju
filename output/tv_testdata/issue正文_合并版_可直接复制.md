# 下方为可直接复制到 GitHub issue 的正文（含落库通知 + 建库要求）

> 说明：当前凭证对 `liujiuliang-prog/TRUEGRID` 仓库只有读权限（发 issue 返回 403），hence 暂存为文件。
> 复制时从标题行开始整段粘贴；散人账号未知，正文写明"给散人"，未 @ / 未 assign。

---

【ISSUE 标题】

【给散人】电视剧库/电视演员库 建库要求 + 原材料库落库位置与格式对齐（2026-12-22）

---

【ISSUE 正文】

## 背景

用户把散人正在收集的电视剧/演员原材料库直接发来做了真机测试接入。为让散人正式入库时一次对齐格式、避免客户端反复返工，开此 issue 明确两件事：

1. **这批库的最终保存路径与文件名**（散人本地不清楚，需同步给客户端）；
2. **电视剧库/电视演员库的建库字段要求**——客户端是通用解析引擎，只要格式对，海报/头像/可点开简介/选集/软标签全部自动点亮。

---

## 一、用户发来的原材料（原始文件）

| 文件 | 规模 | 字段 | 缺口 |
|---|---|---|---|
| `tv_series_raw.csv` | 5,829 部剧集 | 首列=tmdb-id、`name`、`original_name`、`first_air_date`、`vote_average`、`vote_count`、`origin_country`、`region`、`popularity`、`overview` | 无海报路径 |
| `tv_actors_base.csv` | 28,325 演员 | `tmdb_person_id`、`name`、`original_name`、`gender`、`gender_cn`、`known_for_department`、`tv_count`、`total_episodes`、`profile_path`、`works` | 无导演标记、无多语言名 |

地区覆盖命中重点区域：美加 2965 / 日本 1137 / 英国 645 / 韩国 437 / 西班牙 136 / 意大利 63 / 印度 41 / 泰国 36。

## 二、我变换后的契约格式数据包（路径 + 文件名）

存放位置：`output/tv_testdata/data/`（仓库内），变换脚本 `output/tv_testdata/transform.py` 可一键复现。

| 文件 | 内容 | 规模 |
|---|---|---|
| `works.json` | 剧集 brief，字段对齐客户端 `parseOne` | 6,881 部（线上 2,112 部带真海报 + 原材料独有 4,769 部无海报） |
| `details_by_id.json` | 详情：简介 + 演员对象数组（头像+id）+ 地区标签 | 6,881 条，5,650 条有演员 |
| `persons.json` / `person_by_id.json` | 人物库（头像拼 TMDB CDN） | 28,325 人，25,663 人有头像 |
| `person_by_name.json` | 名字→id 索引 | 全量 |

---

## 三、建库要求（核心，请照此生成）

### 3.1 交付物：三类 JSON

| 文件 | 结构 | 对应接口 |
|---|---|---|
| `works.json` | 剧集 brief **数组** | `/v1/filter/query`、`/v1/recommend` |
| `details_by_id.json` | 字典 `"作品id" → 详情对象` | `/v1/movies/{id}` |
| `persons.json` | 人物**数组** | `/v1/person/search`、`/v1/person/detail` |

### 3.2 地区与语言口径

- `region` 固定值：`英国` / `西班牙` / `意大利` / `印度`（**不是"殷都区"**）/ `泰国` / `美加` / `日本` / `韩国` / `中国大陆` / `中国台湾` / `法国` / `其它欧洲`。
- 每部剧、每个演员都要 **中文名 + 原名**：剧 `title`+`title_orig`，人 `name`+`name_en`。外语界面显示原名，缺则回退中文名。

### 3.3 `works.json` 元素字段

| 字段 | 类型 | 示例 | 必填 |
|---|---|---|---|
| `id` | 整数 | `-84773` | ✅ 电视剧用 TMDB id 的**负数**，与电影区分 |
| `tmdb_id` | 整数 | `84773` | 建议 |
| `title` / `title_orig` | 字符串 | `凡人修仙传` / `The Rookie` | ✅ / 建议 |
| `work_type` | 字符串 | `series` | ✅ 固定 `series` |
| `poster` | 完整URL | `https://image.tmdb.org/t/p/w342/xxx.jpg` | ✅ 必须是完整 URL，不是路径 |
| `year` / `vote_avg` / `vote_count` | 数 | `2022` / `7.2` / `4193` | 建议 |
| `genres` | 字符串数组 | `["动作","科幻"]` | 建议 |
| `region` | 字符串 | `英国` | ✅ 按 3.2 口径 |
| `overview` | 字符串 | 简介 | 建议 |

### 3.4 `details_by_id.json` 详情结构

```jsonc
{
  "-84773": {
    "overview": "简介全文",
    "directors": [ {"name":"…","name_en":"…","photo":"https://…/w185/x.jpg","id":"6384"} ],
    "cast":     [ {"name":"…","name_en":"…","photo":"https://…/w185/y.jpg","id":"500"} ],
    "tags":     { "题材": ["科幻"], "地区": ["英国"] },
    "backdrop": "https://image.tmdb.org/t/p/w780/xxx.jpg",
    "poster_hd":"https://image.tmdb.org/t/p/w500/xxx.jpg",
    "content_model": {
      "work_type": "series",
      "seasons": [
        { "season": 1,
          "episodes": [ {"episode":1,"title":"第一集"}, {"episode":2,"title":""} ],
          "cast": [ /* 本季专属演员，可选；不同季演员不同就填这里 */ ] }
      ]
    }
  }
}
```

**演职员数组**：`name`（必填）、`name_en`（原名）、`photo`（头像完整URL）、`id`（person id，用 `tmdb_person_id`）。有 `id` 名字才做成可点按钮；`photo` 缺则首字占位。允许只有 `{"name":"张三"}`，但填得越全 UI 越完整。

**分季分集**：只认 `content_model.seasons[]`（顶层 `seasons`/`episodes` 是计数、不可靠，客户端已忽略）。`season`/`episode` 季集号，`title` 可空（空则显示 `S01E01` 占位），`episodes[].video_url`/`play_id` 为将来直连播放预留（当前点集仍带季集参数搜片），`seasons[].cast` 为本季演员。

### 3.5 `persons.json` 元素字段

```jsonc
{ "id": "1648346", "name": "花泽香菜", "name_en": "花澤香菜",
  "image": "https://image.tmdb.org/t/p/w185/x.jpg",
  "known_for": "Acting", "biography": "…", "birthday": "1992-09-25",
  "place_of_birth": "日本 东京",
  "credits": [ {"id":-106449,"title":"凡人修仙传","work_type":"series","poster":"…","year":2020} ] }
```

`credits` 每部作品**必须带 `work_type`**，客户端据此把代表作分成电影/剧集/综艺三个 tab。

---

## 四、素材拼接规则（CSV → 契约字段）

- **海报URL**：`https://image.tmdb.org/t/p/w342` + `poster_path`；头像 `w185` + `profile_path`；详情大图 `w780` + `backdrop_path`；高清海报 `w500` + `poster_path`。（CDN 已实测可达）
- **演员↔作品关联**：演员库 `works` 用中文分号 `；` 分隔，格式 `剧名(角色)；剧名(角色)`，取括号前剧名与剧集库 `title`/`title_orig` 精确匹配反查生成 `cast`（实测命中率约 99%）。建议脚本化。
- **字段映射**：剧集首列→`id`(负)/`tmdb_id`；`name`→`title`；`original_name`→`title_orig`；`first_air_date`前4位→`year`；`vote_average`→`vote_avg`；演员 `tmdb_person_id`→`id`；`profile_path`→`photo`/`image`。

## 五、验收清单

- [ ] 每部剧 `id` 唯一且为负数，`work_type` 均为 `series`
- [ ] `poster` 是完整 `https://` URL
- [ ] `region` 只用 3.2 固定值，尤其"**印度**"无误
- [ ] 重点区域（英/西/意/印/泰）都有覆盖
- [ ] `cast[].id` 与 `persons[].id` 能对上
- [ ] `persons[].credits[]` 都带 `work_type`
- [ ] 剧集 `content_model.seasons[]` 有真实分季分集
- [ ] 空字符串用 `""`，不要写 `null`，不要省略字段

## 六、已知缺口与优先级

| 优先级 | 缺口 | 要求 |
|---|---|---|
| P0 | `channel` 四值过滤 | `/v1/filter/query` 的 `series`/`variety`/`anime` 需正确过滤 |
| P0 | brief 海报 | 原材料库无 `poster_path`，独有剧集无图，按 4 节补 TMDB URL |
| P1 | 演职员结构化 | 升级为 3.4 对象数组，补 `id`/`photo`/`name_en` |
| P1 | person 库 | 导入 3.5 人物库，`/v1/person/search` 按名字/原名可命中 |
| P2 | 分季演员 / 单集播放 | 有差异补 `seasons[].cast`；`video_url` 为将来预留，不阻塞上线 |
| P3 | 导演 / `chart` 参数 | 补 `directors`；经典榜需修 `chart`，否则客户端用内置 `channel+sort` |

---

完整版《电视剧与电视演员库_建库要求》与变换脚本在仓库 `output/tv_testdata/`。有任何字段拿不准先按本 issue 示例填再发我抽样验证；**不要因个别字段缺失停整批**——客户端对缺失字段都有降级显示。

## 请散人确认

1. 正式落库后，电视剧库/演员库保存在哪个路径、最终文件名是什么？（同步给客户端）
2. 是否采用第三节的契约格式作为入库输入？
3. 海报缺口是否用 TMDB key 批量补？
