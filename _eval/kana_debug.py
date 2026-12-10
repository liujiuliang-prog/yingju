# -*- coding: utf-8 -*-
import re, urllib.parse, subprocess, json
q = "ジャン ウエン"
variants = []
for v in (q, re.sub(r"\s+", "・", q.strip()), re.sub(r"[\s・·]+", "", q)):
    if v and v not in variants:
        variants.append(v)
print("变体:", variants)
for v in variants:
    url = ("https://www.wikidata.org/w/api.php?action=wbsearchentities&search="
           + urllib.parse.quote(v) + "&language=ja&format=json&limit=5")
    r = subprocess.run(["curl", "-s", "-m", "25", "--ssl-no-revoke", "-x",
                        "http://127.0.0.1:61696", "-A", "YingjuApp/1.0", url],
                       capture_output=True, text=True)
    try:
        d = json.loads(r.stdout)
        print(" ", v, "=>", [(x["id"], x.get("label")) for x in d.get("search", [])[:3]])
    except Exception as e:
        print(" ", v, "ERR", e, repr(r.stdout[:80]))
