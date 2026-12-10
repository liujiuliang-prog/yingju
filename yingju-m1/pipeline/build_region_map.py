"""Resolve origin_country for Chinese-language films so 中国香港 / 中国台湾 can be
preferenced separately. TMDB is only used for the country code; all titles and
posters still come from our own mirror/snapshot.
"""
import json
import os
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor, as_completed

_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DB = os.path.join(ROOT, "yingju-m1", "data", "mirror.db")
OUT = os.path.join(ROOT, "yingju-m1", "data", "region_map.json")
ENV = os.path.join(ROOT, "yingju-m1", "config.env")


def api_key():
    if os.environ.get("TMDB_API_KEY"):
        return os.environ["TMDB_API_KEY"].strip()
    for line in open(ENV, encoding="utf-8"):
        if line.startswith("TMDB_API_KEY="):
            return line.split("=", 1)[1].strip().strip('"').strip("'")
    raise RuntimeError("TMDB_API_KEY missing")


def main():
    import sqlite3
    db = sqlite3.connect(f"file:{DB}?mode=ro&immutable=1", uri=True)
    ids = [r[0] for r in db.execute("SELECT tmdb_id FROM movie WHERE domain IN (1,2)")]
    db.close()
    old = {}
    if os.path.isfile(OUT):
        old = json.load(open(OUT, encoding="utf-8"))
    todo = [i for i in ids if str(i) not in old]
    key = api_key()

    def fetch(mid):
        url = ("https://api.themoviedb.org/3/movie/" + str(mid) + "?"
               + urllib.parse.urlencode({"api_key": key, "language": "zh-CN"}))
        for attempt in range(3):
            try:
                with _OPENER.open(url, timeout=20) as resp:
                    d = json.loads(resp.read().decode("utf-8"))
                return str(mid), (d.get("origin_country") or [])
            except urllib.error.HTTPError as e:
                if e.code == 429:
                    time.sleep(2 ** attempt)
                    continue
                time.sleep(1 + attempt)
            except Exception:
                time.sleep(1 + attempt)
        return str(mid), []

    with ThreadPoolExecutor(max_workers=8) as ex:
        futs = [ex.submit(fetch, i) for i in todo]
        for f in as_completed(futs):
            k, v = f.result()
            old[k] = v
    json.dump(old, open(OUT, "w", encoding="utf-8"), ensure_ascii=False)
    print("region map:", len(old), "resolved", len(todo), "new")


if __name__ == "__main__":
    main()
