# -*- coding: utf-8 -*-
"""构建多语言实体别名快照 alias.json（构建期一次性，非每日运行）。

目的：解决"翻译名称导致错误"——用户用任意语言写法输入影人（姜文 / Jiang Wen /
Wen Jiang / ジャン・ウエン），需要归一到同一实体。Wikipedia 实时搜索只索引主标题，
不认片假名 alias；Wikidata wbsearchentities 对 alias 搜索不稳定。因此构建期用
稳定的 wbgetentities 把别名抓下来存快照，运行时 Worker 零外部依赖即可消歧。

方法：
  1. 从 people.json 取高频英文名 key（关联影片数 >= 5，约 1600 人）
  2. 用 Wikidata wbsearchentities(language=en) 搜英文名 → QID（第一个结果）
  3. 批量 wbgetentities 取 zh/en/ja/ko 的 label + aliases
  4. 生成 alias.json = { 归一化别名: 规范人名(key) }，含各语言别名指向 people.json 的 key

输出：snapshot/alias.json（预计 < 2MB）
"""
import json, re, os, urllib.parse, urllib.request, time, sys

ROOT = os.path.dirname(os.path.abspath(__file__))
SNAP = os.path.join(ROOT, "snapshot")
UA = "YingjuApp/1.0 (movie recommendation; contact: yingju@example.com)"
WIKI = "https://www.wikidata.org/w/api.php"
PROXY = os.environ.get("HTTPS_PROXY") or os.environ.get("https_proxy")

def norm(s):
    s = re.sub(r"[\s・·・]+", "", (s or "").lower())
    return s

def http_json(url):
    """用 urllib（自动读代理环境变量）。"""
    req = urllib.request.Request(url, headers={"User-Agent": UA})
    with urllib.request.urlopen(req, timeout=25) as r:
        return json.loads(r.read().decode("utf-8"))

def wd_search(name):
    url = (WIKI + "?action=wbsearchentities&search=" + urllib.parse.quote(name) +
           "&language=en&format=json&limit=1")
    try:
        d = http_json(url)
        hits = d.get("search") or []
        return hits[0]["id"] if hits else None
    except Exception:
        return None

def wd_entities(qids):
    """批量 50 个取 label + aliases。"""
    out = {}
    for i in range(0, len(qids), 50):
        batch = qids[i:i+50]
        url = (WIKI + "?action=wbgetentities&ids=" + "|".join(batch) +
               "&props=labels%7Caliases&languages=zh%7Cen%7Cja%7Cko&format=json")
        try:
            d = http_json(url)
            for qid, ent in (d.get("entities") or {}).items():
                labels = {k: v["value"] for k, v in (ent.get("labels") or {}).items() if v.get("value")}
                aliases = {}
                for lang, arr in (ent.get("aliases") or {}).items():
                    aliases[lang] = [a["value"] for a in arr if a.get("value")]
                out[qid] = {"labels": labels, "aliases": aliases}
        except Exception as e:
            print("  batch fail", i, e, flush=True)
        time.sleep(0.2)
    return out

def main():
    people = json.load(open(os.path.join(SNAP, "people.json"), encoding="utf-8"))
    # 高频英文名 key（关联影片数 >= 5）
    en_keys = [k for k, v in people.items()
               if re.fullmatch(r"[A-Za-z][A-Za-z .·\-]{2,}", k) and len(v.get("m") or []) >= 5]
    print(f"高频英文名影人 {len(en_keys)} 个，开始查 Wikidata QID…", flush=True)

    name2qid = {}
    for i, name in enumerate(en_keys):
        qid = wd_search(name)
        if qid:
            name2qid[name] = qid
        if (i+1) % 200 == 0:
            print(f"  QID {i+1}/{len(en_keys)}，命中 {len(name2qid)}", flush=True)
        time.sleep(0.05)

    print(f"命中 QID {len(name2qid)} 个，批量取别名…", flush=True)
    ents = wd_entities(list(name2qid.values()))

    # 生成 alias.json：别名(norm) → 规范人名(people.json 的 key)
    alias = {}
    stats = {"qid": len(name2qid), "with_alias": 0, "entries": 0}
    for en_name, qid in name2qid.items():
        info = ents.get(qid)
        if not info:
            continue
        local_key = en_name  # 默认用英文名 key
        # 优先用中文 label 作为规范 key（若 people.json 有对应中文名）
        zh_label = info["labels"].get("zh")
        if zh_label and zh_label in people:
            local_key = zh_label
        stats["with_alias"] += 1
        vals = []
        for lang in ("zh", "en", "ja", "ko"):
            if info["labels"].get(lang):
                vals.append(info["labels"][lang])
            vals.extend(info["aliases"].get(lang, []))
        for v in vals:
            nv = norm(v)
            if len(nv) >= 2 and nv not in alias:
                alias[nv] = local_key
                stats["entries"] += 1

    # 兜底：把 people.json 自身所有名字（含中文/英文）也纳入（去空格归一）
    for k in people:
        nv = norm(k)
        if nv and nv not in alias:
            alias[nv] = k

    out = os.path.join(SNAP, "alias.json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump(alias, f, ensure_ascii=False, separators=(",", ":"))
    size = os.path.getsize(out)/1024/1024
    meta = {"stats": stats, "size_mb": round(size, 2), "note": "构建期 Wikidata 别名快照，运行时零外部依赖消歧"}
    print("完成:", meta, flush=True)
    json.dump(meta, open(os.path.join(SNAP, "alias_meta.json"), "w", encoding="utf-8"),
              ensure_ascii=False, indent=1)
    # 验证姜文四种写法
    for q in ["姜文", "Jiang Wen", "Wen Jiang", "ジャン・ウエン", "ジャンウェン"]:
        print(f"  {q:14s} → {alias.get(norm(q), '未收录')}", flush=True)

if __name__ == "__main__":
    main()
