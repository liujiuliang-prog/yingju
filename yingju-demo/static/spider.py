# -*- coding: utf-8 -*-
"""
影视荐 · 精细筛选 Spider (FongMi / TVBox type=3 Python)

职责边界（简化版）：
  · 我们只做「发现层」：精细筛选 + 搜索 + 推荐 + 详情，全部调用影视荐后台 API
  · 不提供正片、不转调源站 JSON、不解析任何播放源
  · 用户选中影片后点「APP搜索」线路，通过 FongMi 本地 API 把片名交给 APP 全局搜索，
    APP 列出所有已配置源的影片并接管播放（我们只负责把准确片名交到用户手里）

FongMi 规范：Python 方法 return dict/list，由 App 序列化为 JSON。
"""
import base64
import re
import urllib.parse

try:
    import requests
except ImportError:
    requests = None

API = "https://api.truegrid.cc.cd"
LANG = "zh"
TIMEOUT = 20

CHANNEL_OF = {"m": "movie", "s": "series", "v": "variety", "a": "anime"}
PREFIX_OF = {v: k for k, v in CHANNEL_OF.items()}

# 首页九类：热播三类 + 筛选三类 + 榜单三类（数据源全部在后台，TV 端零逻辑）
# kind=hot  → /v1/hot?group=<hot_group>
# kind=filter → /v1/filter/query（精细筛选，交集/合集在后台）
# kind=rank → /v1/hot?group=<rank_group>
PRESETS = [
    {"id": "1", "name": "热播电影", "kind": "hot", "group": "movie_hot", "channel": "movie"},
    {"id": "2", "name": "热播电视剧", "kind": "hot", "group": "series_hot", "channel": "series"},
    {"id": "3", "name": "热播综艺", "kind": "hot", "group": "variety_hot", "channel": "variety"},
    {"id": "4", "name": "筛选电影", "kind": "filter", "channel": "movie", "score_min": 6.0, "sort": "hot"},
    {"id": "5", "name": "筛选电视剧", "kind": "filter", "channel": "series", "score_min": 6.0, "year_from": 2000, "sort": "hot"},
    {"id": "6", "name": "筛选综艺", "kind": "filter", "channel": "variety", "score_min": 6.0, "year_from": 2000, "sort": "hot"},
    {"id": "7", "name": "电影榜单", "kind": "rank", "group": "movie_rank", "channel": "movie"},
    {"id": "8", "name": "电视剧榜单", "kind": "rank", "group": "series_rank", "channel": "series"},
    {"id": "9", "name": "综艺榜单", "kind": "rank", "group": "variety_rank", "channel": "variety"},
]
PRESET_BY_ID = {p["id"]: p for p in PRESETS}


def _retry(fn):
    """TV 端弱网 + Worker 冷启动 503：失败退避后重试一次。"""
    import time
    for i in range(2):
        try:
            return fn()
        except Exception:
            if i:
                raise
            time.sleep(0.8)


def _http_get(url, headers=None):
    import json
    import urllib.request

    def once():
        if requests is not None:
            r = requests.get(url, headers=headers or {}, timeout=TIMEOUT)
            r.raise_for_status()
            return r.json()
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0", **(headers or {})})
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            return json.loads(resp.read().decode("utf-8", "ignore"))
    return _retry(once)


def _http_post(url, payload, headers=None):
    import json
    import urllib.request

    def once():
        if requests is not None:
            r = requests.post(url, json=payload, headers=headers or {}, timeout=TIMEOUT)
            r.raise_for_status()
            return r.json()
        data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=data,
                                     headers={"Content-Type": "application/json",
                                              "User-Agent": "Mozilla/5.0", **(headers or {})})
        with urllib.request.urlopen(req, timeout=TIMEOUT) as resp:
            return json.loads(resp.read().decode("utf-8", "ignore"))
    return _retry(once)


def _enc_vod(channel, mid, title):
    """vod_id 编码：前缀字母 + TMDB id + '|' + base64(片名)，播放时用于源站检索。"""
    raw = base64.b64encode(str(title or "").encode("utf-8")).decode("ascii")
    return "%s%s|%s" % (PREFIX_OF.get(channel, "m"), abs(int(mid or 0)), raw)


def _dec_vod(vod_id):
    try:
        head, raw = str(vod_id).split("|", 1)
        channel = CHANNEL_OF.get(head[:1], "movie")
        mid = int(re.sub(r"\D", "", head[1:]) or 0)
        title = base64.b64decode(raw.encode("ascii")).decode("utf-8", "ignore")
        return channel, mid, title
    except Exception:
        return "movie", 0, str(vod_id or "")


def _score(m):
    for r in (m.get("ratings") or []):
        try:
            if r.get("score"):
                return float(r["score"])
        except Exception:
            pass
    return float(m.get("vote_avg") or m.get("douban") or 0)


def _vod(m, channel=None, badge=None):
    ch = channel or m.get("work_type") or "movie"
    if ch not in CHANNEL_OF:
        ch = "movie"
    mid = m.get("tmdb_id") or abs(int(m.get("id") or 0))
    title = m.get("title") or m.get("title_orig") or ""
    vote = _score(m)
    src = {"douban": "豆瓣", "filmarks": "Filmarks", "tmdb": "TMDB"}.get(m.get("score_source"), "")
    marks = []
    if badge:
        marks.append(badge)
    if vote:
        marks.append("%.1f%s" % (vote, ("·" + src) if src else ""))
    if m.get("year"):
        marks.append(str(m["year"]))
    genres = m.get("genres") or []
    if genres:
        marks.append("/".join(genres[:2]))
    return {
        "vod_id": _enc_vod(ch, mid, title),
        "vod_name": title,
        "vod_pic": m.get("poster") or "",
        "vod_remarks": " ".join(marks),
        "type_name": {"movie": "电影", "series": "电视剧", "variety": "综艺", "anime": "动画"}[ch],
        "vod_year": str(m.get("year") or ""),
        "vod_area": "/".join(m.get("country_names") or []),
        "vod_content": m.get("overview") or "",
    }


class Spider:
    def init(self, extend=""):
        global API, LANG
        cfg = {}
        if isinstance(extend, dict):
            cfg = extend
        elif extend:
            try:
                import json
                cfg = json.loads(extend)
            except Exception:
                pass
        API = str(cfg.get("api") or API).rstrip("/")
        LANG = str(cfg.get("lang") or LANG)

    def homeContent(self, filter):
        classes = [{"type_id": p["id"], "type_name": p["name"]} for p in PRESETS]
        # 年代档位（用户口径）：2020 起逐年一档，2010→1960 每十年一档，更早统一「更早」。
        # value 用可执行区间：单年="2026"、十年="2010-2019"、更早="1960前"（解析成 1900-1959）。
        years = [{"n": "不限", "v": ""}]
        years += [{"n": str(y), "v": str(y)} for y in range(2026, 2019, -1)]
        years += [{"n": "2010年代", "v": "2010-2019"}, {"n": "2000年代", "v": "2000-2009"},
                  {"n": "90年代", "v": "1990-1999"}, {"n": "80年代", "v": "1980-1989"},
                  {"n": "70年代", "v": "1970-1979"}, {"n": "60年代及更早", "v": "1900-1969"}]
        scores = [{"n": "不限", "v": ""}, {"n": "9.0+", "v": "9.0"}, {"n": "8.5+", "v": "8.5"},
                  {"n": "8.0+", "v": "8.0"}, {"n": "7.5+", "v": "7.5"},
                  {"n": "7.0+", "v": "7.0"}, {"n": "6.0+", "v": "6.0"}]
        areas = [{"n": "不限", "v": ""}, {"n": "中国大陆", "v": "CN"}, {"n": "中国香港/台湾", "v": "HK"},
                 {"n": "日本", "v": "JP"}, {"n": "韩国", "v": "KR"}, {"n": "美国", "v": "US"},
                 {"n": "欧洲", "v": "EU"}, {"n": "印度", "v": "IN"}, {"n": "泰国", "v": "TH"}]
        # 电影后端按中文题材名建索引；传数字 TMDB id 会命中 0 条（喜剧=0 的根因）。
        movie_genres = [{"n": "不限", "v": ""}] + [
            {"n": n, "v": n} for n in ("剧情", "喜剧", "爱情", "悬疑惊悚", "动作", "科幻",
                                       "恐怖", "犯罪", "冒险", "奇幻", "家庭", "动画",
                                       "纪录片", "历史", "音乐歌舞", "战争", "传记")]
        # 剧集/综艺后端用自有题材 id 段（10001+ / 20001+）。
        work_genres = [{"n": "不限", "v": ""}] + [
            {"n": "动作", "v": "10001"}, {"n": "冒险", "v": "10002"}, {"n": "喜剧", "v": "10004"},
            {"n": "犯罪", "v": "10005"}, {"n": "家庭", "v": "10006"}, {"n": "悬疑", "v": "10007"},
            {"n": "科幻", "v": "10008"}, {"n": "奇幻", "v": "10009"}, {"n": "剧情", "v": "10012"},
            {"n": "爱情", "v": "10013"}, {"n": "武侠", "v": "10014"}, {"n": "古装", "v": "10015"},
            {"n": "恐怖", "v": "10016"}]
        variety_genres = [{"n": "不限", "v": ""}] + [
            {"n": "真人秀", "v": "20001"}, {"n": "脱口秀", "v": "20002"},
            {"n": "访谈", "v": "20003"}, {"n": "游戏", "v": "20004"}]
        sorts = [{"n": "热度", "v": "hot"}, {"n": "评分", "v": "score"}, {"n": "最新", "v": "year"}]
        filters = {}
        for p in PRESETS:
            if p["kind"] == "filter":
                if p["channel"] == "movie":
                    genres = movie_genres
                elif p["channel"] == "variety":
                    genres = variety_genres
                else:
                    genres = work_genres
                filters[p["id"]] = [
                    {"key": "year", "name": "年代", "value": years},
                    {"key": "area", "name": "地区", "value": areas},
                    {"key": "score", "name": "评分", "value": scores},
                    {"key": "genre", "name": "题材(多选交集)", "value": genres},
                    {"key": "sort", "name": "排序", "value": sorts},
                ]
            else:
                filters[p["id"]] = []   # 热播/榜单无需筛选
        return {"class": classes, "filters": filters}

    def homeVideoContent(self):
        return self.categoryContent("1", "1", True, {})

    def _hot_category(self, group, pg, ch):
        """热播/榜单：走 /v1/hot?group=，返回的就是对齐好的卡片。"""
        try:
            d = _http_get(API + "/v1/hot?group=" + group + "&lang=" + LANG)
            items = d.get("items") or []
            total = len(items)
            page = max(int(pg or 1), 1)
            chunk = items[(page - 1) * 30:page * 30]
            return {"list": [_vod(m, ch, badge="榜" if "rank" in group else "热") for m in chunk],
                    "pagecount": max(1, (total + 29) // 30), "total": total}
        except Exception as e:
            return {"list": [], "pagecount": 1, "msg": str(e)}

    def categoryContent(self, tid, pg, filter, extend):
        preset = PRESET_BY_ID.get(str(tid)) or PRESETS[0]
        ch = preset["channel"]
        if preset["kind"] in ("hot", "rank"):
            return self._hot_category(preset["group"], pg, ch)

        # 精细筛选：走 /v1/filter/query，交集/合集由 extend.mode 传给后台
        ext = extend if isinstance(extend, dict) else {}
        genres = [g for g in str(ext.get("genre") or "").split(",") if g]
        body = {
            "channel": ch, "sort": str(ext.get("sort") or "hot"),
            "limit": 30, "offset": (max(int(pg or 1), 1) - 1) * 30,
            "score_min": float(ext.get("score") or 6), "score_max": 10,
            "genres": genres,
            # 规则固定：题材多选取交集(and)、地区多选取并集(or)，不暴露开关（帮助页说明）
            "genre_mode": "and",
            "country_mode": "or",
        }
        # 年代：单年 / 十年区间 / xx前，统一转成 [起,止] 传给后端。
        # 此前电影分支硬编码 2020s+2010s，选 2026 也混进 201X。
        yr = str(ext.get("year") or "").strip()
        if not yr and preset.get("year_from"):
            # 预设「从 2000 年起」是下限，不是只选 2000 年
            body["yearRange"] = [int(preset["year_from"]), 2030]
        if yr:
            bands = []
            if "-" in yr:
                parts = yr.split("-", 1)
                try:
                    bands = [[int(parts[0]), int(parts[1])]]
                except ValueError:
                    bands = []
            else:
                try:
                    one = int(yr)
                    bands = [[one, one]]
                except ValueError:
                    bands = []
            if bands:
                body["yearBands"] = bands
            else:
                body.pop("yearBands", None)
        a = str(ext.get("area") or "")
        if a:
            if ch == "movie":
                # 电影快照按数字 domain 分区；国家代码交给后端映射。
                body["countries"] = {
                    "CN": ["CN"], "HK": ["HK", "TW"], "JP": ["JP"], "KR": ["KR"],
                    "US": ["US"], "EU": ["GB", "FR", "DE"], "IN": ["IN"], "TH": ["TH"],
                }.get(a, [])
            else:
                body["countries"] = {
                    "CN": ["CN", "HK", "TW"], "HK": ["HK", "TW"], "JP": ["JP"], "KR": ["KR"],
                    "US": ["US", "GB", "CA"], "EU": ["GB", "FR", "DE", "IT", "ES"],
                    "IN": ["IN"], "TH": ["TH"],
                }.get(a, [])
        try:
            d = _http_post(API + "/v1/filter/query", body)
            items = d.get("items") or []
            total = int(d.get("total") or 0)
        except Exception as e:
            return {"list": [], "pagecount": 1, "msg": str(e)}
        return {"list": [_vod(m, ch) for m in items],
                "pagecount": max(1, (total + 29) // 30), "total": total}

    def detailContent(self, ids):
        """点击影片 → 简介卡片；再点播放 → 调起 APP 全局搜索列出多个源。"""
        out = []
        for vid in (ids or []):
            ch, mid, title = _dec_vod(vid)
            d, orig = {}, ""
            if mid:
                try:
                    d = _http_get(API + "/v1/movies/" + str(-mid if ch != "movie" else mid),
                                  {"Accept-Language": LANG})
                except Exception:
                    d = {}
            # 无 id 或详情无简介时，用片名反查一次，确保 TV 端详情页有剧情简介。
            if not d.get("overview") and title:
                try:
                    r = _http_get(API + "/v1/search?scope=all&q=" + urllib.parse.quote(title) +
                                  "&limit=10&lang=" + LANG)
                    for grp in ("exact", "title"):
                        for m in (r.get(grp) or []):
                            if self._title_hit(m, title):
                                d = d or m
                                d["overview"] = d.get("overview") or m.get("overview") or ""
                                orig = orig or m.get("title_orig") or ""
                                break
                        if d.get("overview"):
                            break
                except Exception:
                    pass
            title = d.get("title") or title
            orig = d.get("title_orig") or orig or title
            v = _vod(d, ch) if d else {"vod_id": vid, "vod_name": title, "vod_pic": "",
                                       "vod_remarks": "", "vod_content": "", "type_name": ch}
            v["vod_id"] = _enc_vod(ch, mid, title)
            v["vod_content"] = d.get("overview") or v.get("vod_content") or "暂无简介"
            # 两条线路：中文名 / 原名，APP 搜索会列出各站点命中结果（多源选择）。
            v["vod_play_from"] = "APP搜索·中文名$$$APP搜索·原名"
            v["vod_play_url"] = ("搜索↑" + urllib.parse.quote(title or "") + "$$$" +
                                 "搜索↑" + urllib.parse.quote(orig or ""))
            out.append(v)
        return {"list": out}

    @staticmethod
    def _norm(s):
        """归一化片名用于相关性校验：去空格/标点、大小写与简繁差异由后端 norm 处理。"""
        s = str(s or "").lower()
        return re.sub(r"[\s\W_]+", "", s, flags=re.UNICODE)

    def _title_hit(self, m, q):
        """严格校验：查询词必须是片名（中文/原名）的子串，杜绝相关推荐/演员作品混进结果。"""
        nq = self._norm(q)
        if not nq:
            return False
        title = self._norm(m.get("title") or m.get("title_cn") or "")
        orig = self._norm(m.get("title_orig") or "")
        return bool(title and nq in title) or bool(orig and nq in orig)

    def searchContent(self, key, quick, pg="1"):
        try:
            q = str(key or "").strip()
            url = API + "/v1/search?scope=all&q=" + urllib.parse.quote(q) + \
                  "&limit=40&offset=" + str((max(int(pg or 1), 1) - 1) * 40) + "&lang=" + LANG
            d = _http_get(url)
            rows = []
            seen = set()
            # 只取精确命中 + 片名命中；related 是 TMDB 相似片、people 是演员其他作品，
            # 二者都不算"搜这部片"，全部丢弃，避免 APP 聚合页出现一堆无关片。
            for group in ("exact", "title"):
                for m in (d.get(group) or []):
                    k = m.get("id")
                    if k in seen or not self._title_hit(m, q):
                        continue
                    seen.add(k)
                    rows.append(_vod(m, badge="搜索"))
            return {"list": rows, "pagecount": 1}
        except Exception as e:
            return {"list": [], "pagecount": 1, "msg": str(e)}

    def playerContent(self, flag, id, vipFlags):
        """把片名交给 APP 本地搜索 API，由 APP 全局搜索接管；我们不放任何播放地址。"""
        import json
        import urllib.request

        title = urllib.parse.unquote(str(id or ""))
        if not title:
            return {"parse": 0, "url": "", "msg": "片名为空，无法调起搜索"}
        # FongMi 内置本地 HTTP 服务，端口 9978~9998；网页遥控「搜索」走同一接口
        # 返回纯文本 OK，命中任一端口即停，避免重复打开多个搜索页
        for port in range(9978, 9999):
            try:
                api = "http://127.0.0.1:%d/action?do=search&word=%s" % (
                    port, urllib.parse.quote(title))
                if requests is not None:
                    r = requests.get(api, timeout=2)
                    ok = r.status_code == 200
                else:
                    req = urllib.request.Request(api, headers={"User-Agent": "Mozilla/5.0"})
                    with urllib.request.urlopen(req, timeout=2) as resp:
                        ok = resp.status == 200
                        resp.read()
                if ok:
                    break
            except Exception:
                continue
        # 返回空播放地址，避免 Spider 自己去播；APP 此时已进入搜索结果页
        return {"parse": 0, "url": "", "msg": "已调起 APP 搜索：" + title}

    def isVideoFormat(self, url):
        return bool(re.search(r"\.(m3u8|mp4|mkv|ts)(\?|$)", str(url or ""), re.I))

    def manualVideoCheck(self):
        return False

    def destroy(self):
        pass
