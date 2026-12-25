import json, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "https://api.truegrid.cc.cd/v1/hot/search"
regions = ["cn","tw","hk","jp","kr","in","us","uk","fr","de","sg"]
langs   = ["zh","zh-Hant","en","ja","ko","es"]
groups  = ["movie","series","variety","anime"]

def fetch(region, lang):
    url = f"{BASE}?lang={lang}&region={region}&limit=10"
    try:
        req = urllib.request.Request(url, headers={"User-Agent":"Mozilla/5.0 (Linux; Android 14; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36","Accept":"application/json"})
        with urllib.request.urlopen(req, timeout=30) as r:
            return region, lang, r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        return region, lang, e.code, None
    except Exception as e:
        return region, lang, -1, str(e)

combos = [(r,l) for r in regions for l in langs]
rows, bad = [], []
with ThreadPoolExecutor(max_workers=8) as ex:
    for region, lang, code, data in ex.map(lambda c: fetch(*c), combos):
        if code != 200 or not isinstance(data, dict):
            bad.append((region, lang, code, data)); continue
        g = data.get("groups") or {}
        present = [k for k in groups if k in g]
        empties = []
        for k in present:
            items = (g[k] or {}).get("items") or []
            if not items: empties.append(k)
        titles = []
        for k in present:
            items = (g[k] or {}).get("items") or []
            if items:
                it = items[0]
                titles.append(f"{k}:{it.get('title') or it.get('keyword')}")
        rows.append(dict(region=region, lang=lang, code=code,
                         ready=data.get("ready"), date=data.get("date"),
                         stale=data.get("stale_days"), present=present,
                         empty=empties, total=sum(len((g[k] or {}).get("items") or []) for k in present),
                         titles=titles))

ok = [r for r in rows if r["ready"] is True and not r["empty"] and len(r["present"])==4]
part = [r for r in rows if not (r["ready"] is True and not r["empty"] and len(r["present"])==4)]
cells_ok = sum(r["total"] for r in ok)
print(f"组合数(区域×语言)={len(combos)}  HTTP200={len(rows)}  异常={len(bad)}")
print(f"四组齐全且非空且ready=True 的组合={len(ok)}/{len(combos)}")
print(f"覆盖格数(4组×组合)={len(ok)*4}  返回条目合计={cells_ok}")
dates = sorted({r['date'] for r in rows}); stales = sorted({r['stale'] for r in rows})
print("date 取值集合=", dates, " stale_days 取值集合=", stales)
if part:
    print("--- 非完全通过的组合 ---")
    for r in part: print("  ", r['region'], r['lang'], 'ready=',r['ready'],'groups=',r['present'],'empty=',r['empty'],'total=',r['total'])
if bad:
    print("--- 异常 ---")
    for b in bad: print("  ", b)
json.dump(dict(summary=dict(combos=len(combos), http200=len(rows), ok=len(ok), cells=len(ok)*4, items=cells_ok, dates=dates),
               rows=rows, bad=[[str(x) for x in b] for b in bad]),
          open("hotsearch_audit_2026-12-25.json","w"), ensure_ascii=False, indent=1)
print("saved hotsearch_audit_2026-12-25.json")
