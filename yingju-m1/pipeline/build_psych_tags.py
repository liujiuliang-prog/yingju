#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用户心理分析标签：维度 × 有限枚举 + 强度值。

2026-12-07 用户锁定口径（取代此前自由枚举版）：
  暴力程度：无 / 暗示 / 适度 / 血腥        强度 0-3（单选，强度即等级）
  节奏：慢 / 中 / 快                      强度 0-2（单选，强度即等级）
  氛围：轻松/紧张/压抑/温暖/冷峻/荒诞/治愈/致郁  多选，每项 0-2
  智力参与：爆米花 / 轻度 / 高智商博弈       强度 0-2（单选，强度即等级）
  叙事结构：线性 / 非线性 / 群像 / 单线      多选，记录强度 1
  情感基调：爽感/烧脑/热血/悬疑/温情        多选，每项 0-2

核心原则：不允许自由写词；枚举值固定，强度写入 tag.confidence，
source='psych_v2'。前端不暴露，供心理分析与未来推荐使用。
"""
import argparse
import json
import os
import sqlite3

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DB_PATH = os.path.join(ROOT, "yingju-m1", "data", "mirror.db")
SNAP_DIR = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
SOURCE = "psych_v2"

# 固定枚举；强度上限用于校验，防止软标签漂移
SCHEMA = {
    "暴力程度": {"无": 3, "暗示": 3, "适度": 3, "血腥": 3},
    "节奏": {"慢": 2, "中": 2, "快": 2},
    "氛围": {"轻松": 2, "紧张": 2, "压抑": 2, "温暖": 2,
             "冷峻": 2, "荒诞": 2, "治愈": 2, "致郁": 2},
    "智力参与": {"爆米花": 2, "轻度": 2, "高智商博弈": 2},
    "叙事结构": {"线性": 1, "非线性": 1, "群像": 1, "单线": 1},
    "情感基调": {"爽感": 2, "烧脑": 2, "热血": 2, "悬疑": 2, "温情": 2},
}


def _codes(cbm, mid, dim):
    return cbm.get(mid, {}).get(dim, set())


def _has(cbm, mid, dim, *codes):
    s = _codes(cbm, mid, dim)
    return any(c in s for c in codes)


def _cap(d, limit=3):
    """按强度降序保留有限项，避免标签爆炸。"""
    return dict(sorted(d.items(), key=lambda kv: -kv[1])[:limit])


def psych_row(cbm, mid, genres):
    g = set(genres or [])
    out = {}

    # 暴力程度：强度即等级 0-3，单值
    if _has(cbm, mid, "题材子类", "血浆杀戮") or (_has(cbm, mid, "尺度", "成人向") and g & {"恐怖", "动作", "犯罪", "战争"}):
        out["暴力程度"] = {"血腥": 3}
    elif _has(cbm, mid, "尺度", "成人向") or g & {"动作", "惊悚", "犯罪", "战争"}:
        out["暴力程度"] = {"适度": 2}
    elif _has(cbm, mid, "情绪反应", "恐惧惊悚") or g & {"悬疑", "恐怖"}:
        out["暴力程度"] = {"暗示": 1}
    else:
        out["暴力程度"] = {"无": 0}

    # 节奏：强度即等级 0-2，单值
    if _has(cbm, mid, "节奏", "快") or _has(cbm, mid, "场面", "动作武打") or g & {"动作", "惊悚"}:
        out["节奏"] = {"快": 2}
    elif _has(cbm, mid, "节奏", "慢热") or _has(cbm, mid, "深度", "作者表达") or _has(cbm, mid, "场面", "室内戏剧"):
        out["节奏"] = {"慢": 0}
    else:
        out["节奏"] = {"中": 1}

    # 氛围：多选，每项 0-2
    atm = {}
    if _has(cbm, mid, "题材子类", "荒诞讽刺", "黑色幽默") or (_has(cbm, mid, "基调", "轻松幽默") and "喜剧" in g):
        atm["荒诞"] = 2
    if _has(cbm, mid, "基调", "黑暗压抑", "悲情催泪"):
        atm["压抑"] = 2
    if _has(cbm, mid, "基调", "温暖治愈") or _has(cbm, mid, "情绪反应", "感动"):
        atm["温暖"] = 2
    if _has(cbm, mid, "情绪反应", "紧张悬疑", "恐惧惊悚") or g & {"惊悚", "恐怖"}:
        atm["紧张"] = 2
    if _has(cbm, mid, "基调", "轻松幽默") or g & {"喜剧", "爱情", "家庭", "动画"}:
        atm["轻松"] = 2 if "喜剧" in g else 1
    if _has(cbm, mid, "基调", "冷峻严肃") or g & {"犯罪", "剧情", "战争", "历史"}:
        atm["冷峻"] = 2 if g & {"犯罪", "战争"} else 1
    if _has(cbm, mid, "基调", "温暖治愈") or g & {"爱情", "家庭", "动画"}:
        atm["治愈"] = 1
    if _has(cbm, mid, "基调", "黑暗压抑", "悲情催泪"):
        atm["致郁"] = 1
    if not atm:
        atm["冷峻"] = 1
    out["氛围"] = _cap(atm, 3)

    # 智力参与：强度即等级 0-2，单值
    if _has(cbm, mid, "情绪反应", "思考回味") or _has(cbm, mid, "叙事", "非线性烧脑") or _has(cbm, mid, "题材子类", "本格推理", "心理惊悚") or g & {"悬疑", "科幻"}:
        out["智力参与"] = {"高智商博弈": 2}
    elif _has(cbm, mid, "深度", "爆米花娱乐") or g & {"喜剧", "动作", "动画", "爱情"}:
        out["智力参与"] = {"爆米花": 0}
    else:
        out["智力参与"] = {"轻度": 1}

    # 叙事结构：多选，强度 1（存在即 1，不制造强度幻觉）
    nar = {}
    if _has(cbm, mid, "叙事", "多线群像"):
        nar["群像"] = 1
    if _has(cbm, mid, "叙事", "非线性烧脑", "反转驱动", "开放结局"):
        nar["非线性"] = 1
    if _has(cbm, mid, "叙事", "线性流畅"):
        nar["线性"] = 1
    if not nar or "单线" not in nar and not any(k in nar for k in ("线性", "非线性", "群像")):
        nar["单线"] = 1
    out["叙事结构"] = _cap(nar, 3)

    # 情感基调：多选，每项 0-2
    emo = {}
    if _has(cbm, mid, "情绪反应", "爽"):
        emo["爽感"] = 2
    if _has(cbm, mid, "情绪反应", "思考回味") or _has(cbm, mid, "叙事", "非线性烧脑") or g & {"悬疑", "科幻"}:
        emo["烧脑"] = 2
    if _has(cbm, mid, "基调", "热血燃"):
        emo["热血"] = 2
    if _has(cbm, mid, "情绪反应", "紧张悬疑") or g & {"惊悚", "犯罪", "悬疑"}:
        emo["悬疑"] = 2 if g & {"惊悚", "犯罪"} else 1
    if _has(cbm, mid, "基调", "温暖治愈") or _has(cbm, mid, "情绪反应", "感动") or g & {"爱情", "家庭", "动画"}:
        emo["温情"] = 2 if _has(cbm, mid, "基调", "温暖治愈") else 1
    if not emo:
        emo["温情"] = 1
    out["情感基调"] = _cap(emo, 3)
    return out


def build(db):
    cbm = {}
    for r in db.execute("SELECT movie_id, dimension, code FROM tag"):
        cbm.setdefault(r["movie_id"], {}).setdefault(r["dimension"], set()).add(r["code"])
    genres_by_movie = {}
    for r in db.execute("SELECT tmdb_id, genres FROM movie"):
        try:
            genres_by_movie[r["tmdb_id"]] = json.loads(r["genres"] or "[]")
        except Exception:
            genres_by_movie[r["tmdb_id"]] = []

    # 清掉旧自由枚举版（psych_v1）与当前版，保证枚举不漂移
    db.execute("DELETE FROM tag WHERE source IN ('psych_v1','psych_v2')")
    rows = []
    for mid, genres in genres_by_movie.items():
        for dim, codes in psych_row(cbm, mid, genres).items():
            for code, strength in codes.items():
                if code not in SCHEMA[dim] or not 0 <= strength <= SCHEMA[dim][code]:
                    raise ValueError("非法心理标签 %s/%s/%s" % (dim, code, strength))
                # confidence 列复用为 strength；source 隔离，避免污染其他标签层
                rows.append((mid, dim, code, strength, SOURCE))
    db.executemany("INSERT OR REPLACE INTO tag VALUES (?,?,?,?,?)", rows)
    db.commit()
    print("[psych-tags] 影片 %d 部，写入 %d 条（维度×枚举×强度）" % (len(genres_by_movie), len(rows)))
    return rows


def refresh_snapshot(db):
    tags_path = os.path.join(SNAP_DIR, "tags.json")
    strength_path = os.path.join(SNAP_DIR, "tag_strength.json")
    idx_path = os.path.join(SNAP_DIR, "index.json")
    tags = json.load(open(tags_path, encoding="utf-8"))
    allowed = {int(k) for k in tags.keys()}

    strength = {}
    for r in db.execute("SELECT movie_id, dimension, code, confidence FROM tag WHERE source=?", (SOURCE,)):
        if r["movie_id"] not in allowed:
            continue
        strength.setdefault(str(r["movie_id"]), {}).setdefault(r["dimension"], {})[r["code"]] = int(r["confidence"])
    # tags.json 保持 dim -> [code]，兼容现有详情页；强度单独放 tag_strength.json
    # 先移除旧自由枚举版残留，避免同义词混入
    legacy_dims = {"视觉风格", "叙事方式", "智力参与度"}
    for entry in tags.values():
        for dim in list(entry.keys()):
            if dim in SCHEMA or dim in legacy_dims:
                entry.pop(dim, None)
    for mid, dims in strength.items():
        tags.setdefault(mid, {}).update({dim: list(codes.keys()) for dim, codes in dims.items()})
    with open(tags_path, "w", encoding="utf-8") as f:
        json.dump(tags, f, ensure_ascii=False, separators=(",", ":"))
    with open(strength_path, "w", encoding="utf-8") as f:
        json.dump(strength, f, ensure_ascii=False, separators=(",", ":"))

    idx = json.load(open(idx_path, encoding="utf-8"))
    inv = idx.setdefault("dim", {})
    for key in list(inv.keys()):
        dim = key.split("|", 1)[0]
        if dim in SCHEMA or dim in legacy_dims:
            inv.pop(key, None)
    for dim, codes in SCHEMA.items():
        for code in codes:
            inv[dim + "|" + code] = sorted(
                mid for mid, dims in strength.items() if code in dims.get(dim, {}))
    with open(idx_path, "w", encoding="utf-8") as f:
        json.dump(idx, f, ensure_ascii=False, separators=(",", ":"))
    print("[psych-tags] 已刷新 tags.json / tag_strength.json / index.json，覆盖 %d 部" % len(strength))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--db", default=DB_PATH)
    ap.add_argument("--no-snapshot", action="store_true")
    args = ap.parse_args()
    db = sqlite3.connect(args.db)
    db.row_factory = sqlite3.Row
    build(db)
    if not args.no_snapshot:
        refresh_snapshot(db)
    db.close()


if __name__ == "__main__":
    main()
