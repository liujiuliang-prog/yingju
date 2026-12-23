## 【给散人】电视剧/演员原材料库落库位置、文件名与格式对齐（真机测试用）

> 背景：用户把散人正在收集的原材料库直接发给我做真机测试接入，避免测试时看不到真实数据。散人本地不清楚这批库最终保存在哪、文件名是什么，故开此 issue 明确告知，便于后续正式入库。

### 1. 用户发来的原始原材料（原始文件）

| 文件 | 规模 | 字段 | 缺口 |
|---|---|---|---|
| `tv_series_raw.csv` | 5,829 部剧集 | 首列=tmdb-id、`name`、`original_name`、`first_air_date`、`vote_average`、`vote_count`、`origin_country`、`region`、`popularity`、`overview` | **无海报路径** |
| `tv_actors_base.csv` | 28,325 演员 | `tmdb_person_id`、`name`、`original_name`、`gender`、`gender_cn`、`known_for_department`、`tv_count`、`total_episodes`、`profile_path`、`works` | 无导演标记、无多语言名 |

地区覆盖正好命中重点区域：美加 2965 / 日本 1137 / 英国 645 / 韩国 437 / 西班牙 136 / 意大利 63 / 印度 41 / 泰国 36。

### 2. 我变换后的契约格式数据包（路径 + 文件名）

存放位置：`output/tv_testdata/data/`（仓库内），变换脚本 `output/tv_testdata/transform.py` 可一键复现。

| 文件名 | 内容 | 规模 |
|---|---|---|
| `works.json` | 剧集 brief，字段对齐客户端 `parseOne` | 6,881 部（线上 2,112 部带真海报 + 原材料独有 4,769 部无海报） |
| `details_by_id.json` | 详情：简介 + 演员对象数组（头像+id）+ 地区标签 | 6,881 条，5,650 条有演员 |
| `persons.json` / `person_by_id.json` | 人物库（头像拼 TMDB CDN，已验证可访问） | 28,325 人，25,663 人有头像 |
| `person_by_name.json` | 名字→id 索引 | 全量 |

### 3. 给散人的数据格式对齐要点（客户端契约，已实现，数据就位即点亮）

- **演员**：需 `{name, name_en, photo, id}` 对象数组；`photo` 用 TMDB `profile_path`（拼 `https://image.tmdb.org/t/p/w185`）；`id` 用 `tmdb_person_id`，有 id 名字才可点开简介。
- **演员↔作品**：演员库 `works` 字段格式 `剧名(角色)；剧名(角色)`，用中文分号 `；` 分隔；按剧名反查到剧集库命中率 99%，可自动生成每部剧的演员表。
- **分季分集**：只认 `/v1/movies/{id}` 的 `content_model.seasons[]`（顶层 `seasons/episodes` 是计数不可靠）；电影单季单集，UI 自动隐藏选集区。
- **地区**：`region` 字段用料库口径（美加/日本/英国/韩国/西班牙/意大利/印度/泰国/其它欧洲/中国大陆/中国台湾）。

### 4. 两个硬缺口（需数据侧补）

1. **剧集海报**：`tv_series_raw.csv` 无 `poster_path`，4,769 部独有剧集真机显示占位图。需补 TMDB 海报路径（需 TMDB key，仓库无明文）。
2. **导演**：演员库全部是 Acting，无导演标记，详情页导演栏暂空。

### 5. 请散人确认

1. 正式落库后，演员库/剧集库保存在哪个路径、最终文件名是什么？（同步给客户端，避免口径不一）
2. 是否采用本 issue 第 2 节的契约格式数据包作为入库输入？
3. 海报缺口是否用 TMDB key 批量补？
