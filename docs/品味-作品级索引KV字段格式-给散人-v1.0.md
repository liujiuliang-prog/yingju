# 作品级索引 KV 字段格式契约（给散人 · v1.0）

> 用途：按 **APP-035 方案②「先替换作品级索引，增强字段分步上」**，散人从本地 `影视库.db` 产出作品级索引 KV，本窗口据此改消费逻辑、联调上线。
> 权威来源：线上 KV `works_tv` 的构建脚本 `yingju-m1/pipeline/build_works_tv.py` 与后端消费函数 `work_brief()`（`yingju-demo/cloud/src/worker_entry.py`）。本文是把这两处固化成可产出的格式契约——**散人按此产出，APP 零歧义消费**。

---

## 一、KV 顶层结构（单 key：`works_tv`）

与线上现有 `works_tv` 完全同构，保证消费端 `works_data()` 一行不用改就能加载：

```jsonc
{
  "items": [ /* 作品级记录数组，见第二节 */ ],
  "meta":  { /* 字典/规则，见第三节 */ }
}
```

- **key 名**：固定 `works_tv`（KV 单 key，不清空其它 key）。
- **体积**：目标 < 3 MB（与 APP-029 门槛一致；当前线上约 0.43 MB）。
- **编码**：`ensure_ascii=false`，紧凑 `separators=(",",":")`，与现有脚本一致。

---

## 二、`items[]` 每条作品记录（作品级索引核心）

字段清单以**消费端 `work_brief()` 实际读取**为准，逐字段列明类型 / 来源 / 是否必填：

| 字段 | 类型 | 来源（散人库） | 必填 | 说明 / 消费端用法 |
|---|---|---|---|---|
| `id` | int | `tv_series.tmdb_id` / TMDB id | ✅ | 正数 TMDB id；前端 `work_brief()` 输出时取负 `-id` 表示 TV 命名空间 |
| `type` | string | 构建时判定 | ✅ | 三选一：`series`（剧集）/`variety`（综艺）/`anime`（动画）。**注意不是 TMDB 的 with_type 数字** |
| `title_cn` | string | `tv_series.title_cn` | ✅ | 中文名（514/516 有值）；无值时用原名回填 |
| `title_orig` | string | `tv_series.title_orig` | ✅ | 原名；日文/英文/韩文场景展示用 |
| `year` | int | `first_air_date[:4]` | ✅ | 首播年份，无法解析填 0 |
| `first_air_date` | string | `tv_series.first_air_date` | ✅ | `YYYY-MM-DD` 原串 |
| `countries` | string[] | `origin_country` | ✅ | **ISO alpha-2 大写**（`CN/HK/TW/JP/KR/US/GB`…），消费端据此派生语言/区域 |
| `country_names` | string[] | 由 countries 映射 | ✅ | 国别中文名，顺序与 countries 对齐 |
| `langs` | string[] | 由 countries 派生 | ✅ | 语言代码（`zh/ja/ko/en`…）；华语区可空数组（以国别为准） |
| `genre_ids` | int[] | 展示题材白名单分配 | ✅ | 题材 ID 数组，取值必须在 meta.genres 对应表内 |
| `genres_cn` | string[] | 由 genre_ids 映射 | ✅ | 题材中文名，顺序与 genre_ids 对齐 |
| `vote_avg` | number | `work_rating` 主源分 | ✅ | 10 分制、保留 1 位小数；多源时取主源分（见 `score_source`） |
| `vote_count` | int | `work_rating` 主源票数 | ✅ | 主源对应票数；无票数源填 0 |
| `poster_path` | string/null | `tv_series.poster_path` | ✅ | TMDB 海报相对路径；无则 null（前端拼 `TMDB_IMG` 前缀） |
| `seasons` | int | `tv_season` 聚合 / 快照 | ✅ | 季数；无则 0 |
| `episodes` | int | `tv_season` 聚合 / 快照 | ✅ | 集数；无则 0 |
| `score_source` | string | `work_rating` 主源标记 | ✅ | 主评分来源：`tmdb`/`douban`/`filmarks`，默认 `tmdb` |
| `ratings` | object[] | `work_rating` 子表 | ✅ | 多源评分数组，元素结构见下 |
| `overview` | string | `tv_series.overview` | ✅ | 剧情简介（可中文/原文）；消费端详情用 |
| `popularity` | number | TMDB popularity | ○ | 排序用，保留 2 位；不参与展示 |
| `normalized` | number | 散人库归一字段 | ○ | 归一化分；**当前消费端不读**，可带不影响（增强字段，首期可省） |

### `ratings[]` 元素结构

```jsonc
{ "source": "tmdb", "score": 8.1, "count": 1234, "scale": 10 }
```

| 子字段 | 类型 | 说明 |
|---|---|---|
| `source` | string | 评分来源：`tmdb`/`douban`/`filmarks` |
| `score` | number | 该源分数（10 分制） |
| `count` | int | 该源票数；无则 0 |
| `scale` | int | 原始满分：10 或 5（filmarks 5 分制）；缺省视为 10 |

> 多源并列展示、不抹平：东亚作品 douban 优先作主源，filmarks 5 分制需 `filmarks_to_10` 归一后再入 `score`。

### 一条样本（剧集）

```json
{"id":87105,"type":"series","title_cn":"请回答1988","title_orig":"응답하라 1988","year":2015,"first_air_date":"2015-11-06","countries":["KR"],"country_names":["韩国"],"langs":["ko"],"genre_ids":[10,18],"genres_cn":["剧情","喜剧"],"vote_avg":9.2,"vote_count":2103,"poster_path":"/xxx.jpg","seasons":1,"episodes":20,"score_source":"douban","ratings":[{"source":"tmdb","score":8.9,"count":850},{"source":"douban","score":9.2,"count":2103}],"overview":"首尔市道峰区双门洞...","popularity":42.1}
```

---

## 三、`meta` 字典（消费端筛选面板依赖）

```jsonc
"meta": {
  "total": 516,                       // items 总数（剧集303+动画170+综艺43；综艺是子集，一部作品一条）
  "genres": {                         // 各频道题材 ID 白名单
    "series":  [ /* 剧集题材id */ ],
    "variety": [ /* 综艺题材id */ ],
    "anime":   [ /* 动画题材id */ ]
  },
  "genre_names": { "10": "剧情", "18": "喜剧", /* ... */ },
  "countries": { "CN": "中国", "HK": "香港", "TW": "台湾", "MO": "澳门", "KR": "韩国", /* ... */ },
  "continents": { /* 洲 → 国家列表 */ },
  "featured_countries": [ /* 首页重点国家 */ ],
  "rules": {
    "series":  {"with_type":"4",   "vote_count_min":30, "score_sources":["tmdb","douban"], "east_asia_priority":"douban"},
    "anime":   {"with_type":"4",   "vote_count_min":30, "score_sources":["tmdb","douban","filmarks"], "east_asia_priority":"douban", "filmarks_scale":5},
    "variety": {"with_type":"3|5", "vote_count_min":10, "score_sources":["tmdb","douban"], "east_asia_priority":"douban"}
  }
}
```

- **`countries` 显示名按版本口径取**（PM 2026-12-18 拍板，见 `地区语言映射与混合落点说明` §7；制库-010/011 定稿）：

  | 版本 | CN | HK | TW | MO | 性质 |
  |---|---|---|---|---|---|
  | **国际版**（本 KV，当前交付） | 中国 | 香港 | 台湾 | 澳门 | 影视文化圈 / 内容区域标签，非主权表述；界面维度统一叫「区域」、不出现「国家」二字 |
  | 国内版（将来派生专用库） | 中国大陆 | 中国香港 | 中国台湾 | 中国澳门 | 上架审查口径 |

  - 两版维度不同、各自正确，**底层 ISO 码 `CN`/`HK`/`TW`/`MO` 与 `countries` 细项两版共用、不随显示名变化**。差异只在「界面显示名」映射层。
  - **本契约是国际版 KV**，`meta.countries` 取上表国际版值（CN=中国、HK=香港、TW=台湾、澳门=澳门）。单条 `items[].countries` 仍是 ISO 码、`country_names` 按此映射生成。
  - 注：国际版这批作品 HK/TW/MO 国别码实际为 0（抓的是欧美日韩为主），命名改动只落在 `meta.countries` 筛选面板标签字典，不影响任何单条作品。
- `genres` / `genre_names` 的**键与 ID 白名单**必须与 `build_works_tv.py` 的 `SHOWS` 常量一致，否则前端筛选面板会出孤选项；`countries` 的**键（ISO 码）**一致即可，显示名按上表国际版口径取（不强制跟随 `build_works_tv.py` 的国内版 `COUNTRY_NAMES` 常量）。

---

## 四、范围与分步（方案②的边界）

**首期只做作品级索引**（本契约第二节 `items[]` 全部字段 + 第三节 `meta`）：
- 覆盖范围：**作品总数 516**（`tv_series` 516 已含综艺 43 作子集，`variety_show` 43 是从中灌入；按 type 分为 series 303 / anime 170 / variety 43，**一部作品一条，不是 516+43=559**）；国际版全量，国内版子集待触发、不在首期。
- **不含**软标签 / 平替组 / 人物库 / 季级明细作为独立 KV key——这些是"增强字段分步上"，等作品级索引联调通过后再定各自的 key 结构与接入方式。

**过渡期**：切换前线上仍读旧 `works_tv.json`，散人产出新 KV 先写到隔离 key（如 `works_tv_v2`）或直接交付文件，本窗口校验后再决定切换方式，不影响线上。

---

## 五、校验点（产出后逐条自验，再交本窗口复核）

- [ ] `items` 数组非空，条数与 `meta.total` 一致；剧集/综艺数量与交接卡（516/43）口径对得上。
- [ ] 每条记录第二节「必填」字段齐全、类型正确，`id` 为正整数且不重复。
- [ ] `countries` 全为 ISO alpha-2 大写；`country_names` 与 `countries` 等长对齐（顺序一致）。
- [ ] `langs` 按线上 `COUNTRY_LANG` 派生规则：华语区不传语言、去重，**可与 countries 不等长**（属正常，非错误）。
- [ ] `genre_ids` 取值都在 `meta.genres` 白名单内；`genres_cn` 与 `genre_ids` 等长对齐。
- [ ] `score_source` 为主源，`vote_avg` = 主源分（10 分制），`ratings[]` 至少 1 个元素、含 `source`/`score`。
- [ ] `poster_path` 无值时为 null 而非空串；`seasons`/`episodes` 为整数。
- [ ] 五语相关字段无简体中文残留（title_orig / overview 按语种原样，不混入简中）。
- [ ] JSON 可被 `json.load` 解析，体积 < 3 MB。
- [ ] 产出走"只产出 → 交叉检查 → 申请 → 审批 → 获批执行"，不自行入库/部署/碰线上 KV。

---

## 六、交付物

- 新 KV 文件（或隔离 key 写入脚本）+ 产出自验报告（含上面校验点的实测值）。
- 在 #4 回报：文件路径 / key 名、条数、体积、自验结论。
- 本窗口复核通过后，按方案②改消费逻辑（前端/后端读新 KV 或切 v2 key），联调验证再上线。

---

**一句话**：作品级索引 KV = 与线上 `works_tv` 同构的 `{items, meta}`，散人按第二节字段 + 第三节 meta 产出、第五节自验，首期只做作品级、增强字段分步上；本窗口复核后改消费逻辑联调上线。

---

## 版本记录

- **v1.0**（2026-12-19）：初版，固化线上 KV 结构 + 消费端契约。
- **v1.1**（2026-12-20）：据散人产出自验反馈修正三处文档口径——① `meta.total` 示例 559→516（综艺 43 是子集，一部作品一条，非 516+43）；② 第四节覆盖范围同步；③ 第五节 `langs` 明确按线上 `COUNTRY_LANG` 派生、可与 `countries` 不等长（非错误）。数据格式本身未变。
- **v1.2**（2026-12-20）：据散人制库-009 权威核验，修正 CN 命名——`CN=中国大陆`（与线上 `build_works_tv.py` 的 `COUNTRY_NAMES`、`地区语言映射与混合落点说明` 一致），HK/TW/MO 保持中国香港/中国台湾/中国澳门；明确港澳台一律带"中国"前缀、全口径叫"区域"。数据格式本身未变。
- **v1.3**（2026-12-20）：**撤回 v1.2 的命名口径**（v1.2 误把国内版审查口径套到国际版 KV）。据 PM 拍板 + 制库-010/011，第三节改为双版本口径：**国际版（本 KV）= 中国/香港/台湾/澳门**（影视文化圈标签、非主权表述，界面统一叫「区域」）；国内版（将来派生）= 中国大陆/中国香港/中国台湾/中国澳门。底层 ISO 码两版共用不变，差异只在界面显示名映射层。国际版 KV MD5 `00e8125f33cccc59f414f225bcc03ac1`（commit `24a828f`/`cbe3d1f`，516 条，改动面仅 `meta.countries` 标签字典）。数据格式本身未变。
