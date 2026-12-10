"""从主快照派生偏好测试专用轻量快照（taste_light / taste_people）。

背景：偏好搜索/候选原先每次请求要 parse 12.85MB light.json + 5.28MB people.json，
Cloudflare Workers 冷启动 CPU 超限（503 Worker exceeded resource limits）。
本脚本按候选准入口径（榜内 或 统一分≥7.5）裁剪出约 3000 部电影与关联影人，
产出约 1MB 的 taste_light.json 与 0.8MB 的 taste_people.json，供偏好接口专用。

用法：在 build_mirror / 每日流水线产出 light/people/charts 之后运行：
    python build_taste_light.py
生成文件位于 cloud/snapshot/，由 deploy/kv_upload.py 上传 KV。
"""

import json
import os
import re
import unicodedata

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")

# 与 worker_entry.py 的 norm() 完全一致，保证榜内片名匹配口径相同
def norm(s):
    s = unicodedata.normalize("NFKC", str(s or "")).lower()
    return re.sub(r"[\s·・,，.。!！?？:：'\"“”‘’()（）\[\]【】《》\-—_]", "", s)


CHART_KEYS = ("douban_top250", "imdb_top200", "week_movie", "rank_movie", "rank_tv_filmarks")
# 候选发现位/搜索所需字段（精简，去掉 overview 等大字段）
FIELDS = ("tmdb_id", "title_cn", "title_orig", "year", "poster_path", "_score",
          "vote_avg", "genres", "region", "countries", "_n_cn", "_n_orig", "vote_count")


def load(name):
    path = os.path.join(SNAP, name + ".json")
    with open(path, encoding="utf-8") as fh:
        return json.load(fh)


def main():
    charts = load("charts").get("charts") or {}
    chart_titles = set()
    for key in CHART_KEYS:
        for x in (charts.get(key) or {}).get("items") or []:
            title = str(x.get("title") or "").strip()
            if title:
                chart_titles.add(norm(title))

    light = load("light")["items"]
    slim = []
    for m in light:
        score = float(m.get("_score") or m.get("vote_avg") or 0)
        in_list = norm(m.get("title_cn") or m.get("title_orig")) in chart_titles
        if not in_list and score < 7.5:
            continue
        row = {}
        for key in FIELDS:
            v = m.get(key)
            if v not in (None, "", [], {}):
                row[key] = v
        slim.append(row)
    keep_ids = {m["tmdb_id"] for m in slim}

    people = load("people")
    slim_people = {}
    for name, rec in people.items():
        mids = [mid for mid in (rec.get("m") or [])[:80] if mid in keep_ids]
        if mids:
            slim_people[name] = {"r": rec.get("r") or "", "m": mids}

    for name, obj in (("taste_light", {"items": slim}), ("taste_people", slim_people)):
        text = json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
        out = os.path.join(SNAP, name + ".json")
        with open(out, "w", encoding="utf-8") as fh:
            fh.write(text)
        print("%s: %d 条, %.2f MB -> %s" % (
            name, len(slim) if name == "taste_light" else len(slim_people),
            len(text.encode("utf-8")) / 1024 / 1024, out))


if __name__ == "__main__":
    main()
