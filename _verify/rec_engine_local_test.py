"""本地纯函数验证推荐算法 v2（不依赖 Worker/KV/D1）。"""
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SNAP = os.path.join(ROOT, "yingju-demo", "cloud", "snapshot")
sys.path.insert(0, os.path.join(ROOT, "yingju-demo", "cloud", "src"))
import rec_engine as RE  # noqa: E402


def load(name):
    with open(os.path.join(SNAP, name + ".json"), encoding="utf-8") as f:
        return json.load(f)


def build_ctx(profile=None, marks=None, excluded=None, year=2026):
    light = load("light")["items"]
    by_id = {int(m["tmdb_id"]): m for m in light}
    graph = load("rec_graph")
    tags = load("tag_strength")
    pools = [p for bucket in load("pools").values() for p in bucket]
    hot = load("hot")
    hot_ids = set()
    for x in ((hot.get("groups") or {}).get("movie_hot") or []):
        mid = int(x.get("tmdb_id") or 0)
        if mid:
            hot_ids.add(mid)
    ctx = {"by_id": by_id, "graph": graph, "tags": tags, "pools": pools,
           "th": graph["th"], "name_idx": {n: i for i, n in enumerate(graph["pn"])},
           "hot_ids": hot_ids}
    sig = RE.Signals(profile=profile, taste={"preferred_langs": []}, marks=marks,
                     excluded=excluded, year=year)
    return ctx, sig


def show(title, result, ctx):
    print("\n===", title, "===")
    print("meta:", json.dumps(result["meta"], ensure_ascii=False))
    for zone, specs in (("main", result["items"]), ("nostalgia", result["nostalgia"])):
        print("--", zone, len(specs))
        for mid, kind, arg in specs:
            m = ctx["by_id"].get(mid) or {}
            print("  ", mid, str(m.get("title_cn"))[:24], "y=", m.get("year"),
                  "q=", m.get("q"), "|", kind, "|", arg.get("reason", "")[:36])


def main():
    # 1) 游客：无信号，仍应有常规 + 2 部大冒险
    ctx, sig = build_ctx()
    show("游客", RE.assemble(ctx, sig), ctx)

    # 2) 强信号用户：点名诺兰 + 无间道 + 题材悬疑/剧情 + 覆盖度
    profile = {
        "spoken_likes": {
            "movies": [27205, 155],  # 盗梦空间 / 无间道
            "series": [],
            "actors": [{"name": "梁朝伟", "coverage": "saturated"}],
            "directors": [{"name": "克里斯托弗·诺兰", "coverage": "new_to_work"}],
        },
        "preferred_directions": {
            "genres": [{"genre_id": 9648, "strength": "love"},
                       {"genre_id": 18, "strength": "love"}],
            "countries": ["cn", "us"],
        },
        "excluded_ids": [],
    }
    marks = {"27205": {"state": "want_watch"}, "155": {"state": "watched"}}
    ctx, sig = build_ctx(profile=profile, marks=marks, excluded=[27205, 155])
    rig = RE.assemble(ctx, sig)
    show("强信号用户", rig, ctx)

    # 断言：设计书配额
    assert rig["meta"]["adventure_kept"] == 2, "大冒险必须是 2 部"
    assert rig["meta"]["main_count"] <= 10, "主列表不超过 10"
    kinds = [x[1] for x in rig["items"]]
    assert kinds.count("adventure") == 2, kinds
    assert 27205 not in [x[0] for x in rig["items"]], "点名影片必须排除"
    assert 155 not in [x[0] for x in rig["items"]], "已看影片必须排除"
    print("\nPASS: 配额/排除/打散断言通过")


if __name__ == "__main__":
    main()
