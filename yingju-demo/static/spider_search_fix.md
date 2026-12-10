# 搜索不准确问题：根因与修复

## 现象
在 FongMi/TVBox 搜「欢迎来龙餐馆」，除了正确结果，还出现「胚胎之内 / 纽约一夜 / 潘德拉贡 / 沉默法则第一季 / 奥斯汀与艾丽第1季」等完全无关的片子。

## 根因（已逐层验证）

### 不是我们的后端
实测我们后台 `/v1/search?scope=all&q=欢迎来龙餐馆` 只返回 **1 条**精确结果：
```
exact: [欢迎来龙餐馆 (id 1391021)]
title: 0  people: 0  related: 0
```
我们 Spider 的搜索接口此前也未返回无关片。

### 是 FongMi 的全局搜索机制
查 FongMi 源码（`fongmi` 分支）确认：

1. `CollectActivity.search()` 执行：
   ```java
   mSites = VodConfig.get().getSites().stream().filter(Site::isSearchable).toList();
   mViewModel.searchContent(mSites, getKeyword(), false);  // quick=false
   ```
   即**把所有 `searchable=1` 的站点都搜一遍**。

2. `SiteViewModel.searchContent` 只做结果合并（`search::postValue`），**不做片名相关性校验、不去重**。

3. `CollectFragment.addVideo()` 把所有站点返回的所有条目直接上屏。

4. 你配置里的其它站点（第三方聚合源）的搜索接口，在搜不到时普遍返回**兜底热门列表**或做**模糊匹配**——「胚胎之内 / 纽约一夜 / 奥斯汀与艾丽」正是这类兜底内容。它们与查询词零个共同汉字，可以断定是兜底而非匹配。

结论：**无关结果来自你 TVBox 配置里其它站点的搜索，FongMi 无脑合并且不校验，这是 APP + 第三方源的固有行为，改不了 APP 源码。**

## 已完成的修复（我们侧）

`spider.py` 的 `searchContent` 加强为严格片名校验：
- 只取 `exact`（精确命中）+ `title`（片名含查询词），彻底丢弃 `related`（TMDB 相似片推荐）与 `people`（演员其它作品）；
- 对每条结果再做一次 `查询词 ∈ 归一化片名` 的校验，杜绝任何模糊项混入；
- 保证「影视荐」这个站点在全局搜索里只贡献精确结果，绝不当垃圾源。

已部署：`https://yingju-web.pages.dev/spider.py`（Pages `9af27b0e`）。

## 根治方法（需在 APP / 配置里操作，二选一）

### 方法一：搜索时只勾选「影视荐」站点（最快，推荐）
FongMi 搜索结果页 → 按遥控器**菜单键** → 选择**搜索站点** → 只勾「影视荐·精细筛选」→ 确定。
此后搜索只走我们站点，结果 100% 精确。要看其它站点的播放源时，从我们详情页点进去即可，不影响。

### 方法二：在配置里关掉不可靠站点的搜索（一劳永逸）
在你的 TVBox 配置 JSON 里，把那些返回兜底垃圾的站点加 `searchable: 0`：
```json
{
  "key": "某个垃圾站",
  "name": "...",
  "api": "...",
  "searchable": 0
}
```
只保留「影视荐」和可靠的播放源站点 `searchable: 1`。
FongMi 默认 `searchable` 为 1，写成 0 后该站点不再参与全局搜索（不影响从详情页进入播放）。

## 为什么不能由 Spider 自动完成
FongMi 的 `/action` 本地接口只支持 `file/push/cast/search/setting/control/danmaku`，**没有"改站点 searchable"或"单站点搜索"的接口**；站点的 `searchable` 状态存在 Room 数据库，只能由 APP 设置页或配置 JSON 修改。Spider 运行在 Chaquopy 沙箱内，无权也无接口改动它。

## 附：判断某条结果是不是兜底垃圾
把结果与查询词做汉字交集。本次 5 条无关片与「欢迎来龙餐馆」的交集全部为空集，属典型兜底行为，而非模糊匹配。
