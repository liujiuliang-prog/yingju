"""剧集重点国家单列：后端地区桶 additive 改动差分自测。

差分法：用「改动前基线 _BASE_GROUPS」与「改动后 _NEW_GROUPS」对同一批输入
分别判定，验证——
  A. 所有原有 wanted（电影/原大区桶/其它）新旧结果完全一致 → 零回归；
  B. 新增 gb/es/th/it 桶：新逻辑能命中对应国家剧、基线不能 → 能力确实新增；
  C. 欧洲含英/西/意（规格锁定项）成立。
"""
import copy

# 改动前基线：原始的 11 组（GB/ES/IT 在 eu，TH 在 sea，IN 独立）
_BASE_GROUPS = {
    "eu": {"eu", "GB", "FR", "DE", "IT", "ES", "NL", "SE", "NO", "DK", "FI", "PL", "CH", "AT", "BE", "PT", "IE", "GR", "CZ", "HU", "RO", "LU", "IS", "RS", "BG", "UA"},
    "us": {"us", "US", "CA"},
    "cn": {"cn", "CN"},
    "tw": {"tw", "TW"},
    "hk": {"hk", "HK"},
    "jp": {"jp", "JP"},
    "kr": {"kr", "KR"},
    "latam": {"latam", "MX", "BR", "AR", "CL", "CO", "PE", "VE", "EC", "BO", "PY", "UY", "CU", "DO", "HT", "GT", "HN", "SV", "NI", "CR", "PA", "PR", "BZ"},
    "sea": {"sea", "TH", "VN", "ID", "MY", "SG", "PH", "MM", "KH", "LA", "BN", "TL"},
    "in": {"in", "IN"},
}
# 改动后：仅新增 4 个独立桶（additive），原 key 一个字未改
_NEW_GROUPS = copy.deepcopy(_BASE_GROUPS)
_NEW_GROUPS.update({"gb": {"GB"}, "es": {"ES"}, "th": {"TH"}, "it": {"IT"}})


def match(wanted, work_region, work_countries, GROUPS):
    KNOWN = set().union(*GROUPS.values())
    wanted = {str(x).lower() for x in (wanted or [])}
    if not wanted:
        return True
    region = str(work_region or "").lower()
    raw_codes = [str(c).upper() for c in (work_countries or []) if str(c).strip()]
    codes = set(raw_codes)
    use_detail = bool(raw_codes)
    if not use_detail and region:
        codes |= {region.upper()}
        region = ""
    for w in wanted:
        if w == "other":
            if not (codes & KNOWN):
                return True
        elif w in GROUPS:
            if codes & GROUPS[w]:
                return True
            if not use_detail and region == w:
                return True
    return False


def cmp_ok(name, wanted, region, countries, new_expect):
    base = match(wanted, region, countries, _BASE_GROUPS)
    new = match(wanted, region, countries, _NEW_GROUPS)
    ok_new = new == new_expect
    # 非新增桶的 wanted：必须新旧一致；新增桶的 wanted：基线应为 False、新为 True
    is_new_bucket = any(str(w).lower() in ("gb", "es", "th", "it") for w in (wanted or []))
    # 新增桶且期望命中：基线必须 False、新逻辑必须 True（能力确实新增）；
    # 其余（含新增桶但不命中）一律要求新旧一致（零回归）。
    ok_diff = (base is False and new is True) if (is_new_bucket and new_expect is True) else (base == new)
    ok = ok_new and ok_diff
    print(("  PASS " if ok else "  FAIL ") + name +
          f"  base={base} new={new} expect={new_expect}")
    return ok


all_ok = True
print("=== A. 零回归：电影粗桶 / 原大区桶 / 其它，新旧结果必须一致 ===")
cases = [
    ("电影 eu 桶", ["eu"], "eu", []),
    ("电影 us 桶", ["us"], "us", []),
    ("电影 jp 桶", ["jp"], "jp", []),
    ("剧集-欧洲桶含英剧", ["eu"], None, ["GB"]),
    ("剧集-东南亚桶含泰剧", ["sea"], None, ["TH"]),
    ("剧集-印度桶", ["in"], None, ["IN"]),
    ("剧集-美加桶", ["us"], None, ["US"]),
    ("其它-未知国家", ["other"], None, ["XY"]),
    ("其它-英国不归其它", ["other"], None, ["GB"]),
    ("多桶 OR", ["us", "eu"], None, ["GB"]),
]
for name, w, r, c in cases:
    all_ok &= cmp_ok(name, w, r, c, match(w, r, c, _BASE_GROUPS))

print("=== B. 新能力：gb/es/th/it 单列命中对应国家剧（基线 False→新 True）===")
for name, w, c in [
    ("英国剧→gb", ["gb"], ["GB", "US"]),
    ("西班牙剧→es", ["es"], ["ES"]),
    ("泰国剧→th", ["th"], ["TH"]),
    ("意大利剧→it", ["it"], ["IT"]),
]:
    all_ok &= cmp_ok(name, w, None, c, True)

print("=== C. 精确性：新桶不误命中他国 ===")
all_ok &= cmp_ok("美剧不命中 gb", ["gb"], None, ["US"], False)
all_ok &= cmp_ok("英剧不命中 es", ["es"], None, ["GB"], False)
all_ok &= cmp_ok("欧洲不命中泰剧", ["eu"], None, ["TH"], False)

print("=== D. 规格锁定：欧洲桶含英/西/意（勾欧洲不漏剧）===")
for name, c in [("欧洲含英", ["GB"]), ("欧洲含西", ["ES"]), ("欧洲含意", ["IT"])]:
    all_ok &= cmp_ok(name, ["eu"], None, c, True)

print("\n" + ("✅ 全部通过：新增 4 桶为 additive，电影/原大区桶/其它口径零回归" if all_ok else "❌ 存在失败项"))
raise SystemExit(0 if all_ok else 1)
