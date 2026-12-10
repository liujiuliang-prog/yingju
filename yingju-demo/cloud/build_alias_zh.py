# -*- coding: utf-8 -*-
"""增量补充 alias.json：覆盖以中文名入库的高频影人（如"莱昂纳多·迪卡普里奥"→小李子）。

build_alias.py 只从英文名 key 出发，会漏掉中文名入库的影人。本脚本从中文 key
（关联影片数 >= 5）出发，用 Wikidata language=zh 搜 QID，再批量取 zh/en/ja/ko
别名，合并进 alias.json。别名统一指向 people.json 里实际存在的中文 key。

构建期一次性运行，运行时 Worker 零外部依赖。
"""
import json, re, os, urllib.parse, urllib.request, time

ROOT = os.path.dirname(os.path.abspath(__file__))
SNAP = os.path.join(ROOT, "snapshot")
UA = "YingjuApp/1.0 (movie recommendation; contact: yingju@example.com)"
WIKI = "https://www.wikidata.org/w/api.php"


def norm(s):
    return re.sub(r"[\s・·]+", "", (s or "").lower())


def http_json(url):
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=25) as r:
        return json.loads(r.read().decode("utf-8"))


def wd_search(name):
    url = (WIKI + "?action=wbsearchentities&search=" + urllib.parse.quote(name) +
           "&language=zh&format=json&limit=1")
    try:
        hits = (http_json(url).get("search") or [])
        return hits[0]["id"] if hits else None
    except Exception:
        return None


def wd_entities(qids):
    out = {}
    for i in range(0, len(qids), 50):
        batch = qids[i:i+50]
        url = (WIKI + "?action=wbgetentities&ids=" + "|".join(batch) +
               "&props=labels%7Caliases&languages=zh%7Cen%7Cja%7Cko&format=json")
        try:
            d = http_json(url)
            for qid, ent in (d.get("entities") or {}).items():
                labels = {k: v["value"] for k, v in (ent.get("labels") or {}).items() if v.get("value")}
                aliases = {lang: [a["value"] for a in arr if a.get("value")]
                           for lang, arr in (ent.get("aliases") or {}).items()}
                out[qid] = {"labels": labels, "aliases": aliases}
        except Exception as e:
            print("  batch fail", i, e, flush=True)
        time.sleep(0.2)
    return out


def main():
    people = json.load(open(os.path.join(SNAP, "people.json"), encoding="utf-8"))
    alias_path = os.path.join(SNAP, "alias.json")
    alias = json.load(open(alias_path, encoding="utf-8")) if os.path.exists(alias_path) else {}

    # 中文名 key（含中日韩汉字，排除纯英文），关联影片数 >= 5
    zh_keys = [k for k, v in people.items()
               if re.search(r"[\u4e00-\u9fff]", k) and len(v.get("m") or []) >= 5]
    print(f"中文名高频影人 {len(zh_keys)} 个，开始查 Wikidata QID…", flush=True)

    name2qid = {}
    for i, name in enumerate(zh_keys):
        qid = wd_search(name)
        if qid:
            name2qid[name] = qid
        if (i + 1) % 200 == 0:
            print(f"  QID {i+1}/{len(zh_keys)}，命中 {len(name2qid)}", flush=True)
        time.sleep(0.05)

    ents = wd_entities(list(name2qid.values()))
    added = 0
    for zh_name, qid in name2qid.items():
        info = ents.get(qid)
        if not info:
            continue
        # 规范 key 用 people.json 里实际存在的中文名
        local_key = zh_name
        vals = []
        for lang in ("zh", "en", "ja", "ko"):
            if info["labels"].get(lang):
                vals.append(info["labels"][lang])
            vals.extend(info["aliases"].get(lang, []))
        for v in vals:
            nv = norm(v)
            if len(nv) >= 2 and nv not in alias:
                alias[nv] = local_key
                added += 1

    json.dump(alias, open(alias_path, "w", encoding="utf-8"), ensure_ascii=False, separators=(",", ":"))
    print(f"完成：新增 {added} 条别名，总计 {len(alias)} 条", flush=True)
    for q in ["小李子", "莱昂纳多·迪卡普里奥", "Leonardo DiCaprio", "姜文", "ジャン・ウエン"]:
        print(f"  {q:16s} → {alias.get(norm(q), '未收录')}", flush=True)


if __name__ == "__main__":
    main()
