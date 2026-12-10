# -*- coding: utf-8 -*-
"""审计影视库地区/语言分类是否正确：快照 vs TMDB 原始数据 + 映射表自洽性。"""
import json, os, collections

BASE = r'C:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju'
SNAP = BASE + '/yingju-demo/cloud/snapshot'
RAW = BASE + '/yingju-m1/data/raw'

# 与 worker_entry.py::_REGION_GROUPS 保持一致
GROUPS = {
    'eu': {'eu','GB','FR','DE','IT','ES','NL','SE','NO','DK','FI','PL','CH','AT','BE','PT','IE','GR','CZ','HU','RO','LU','IS','RS','BG','UA'},
    'us': {'us','US','CA'},
    'cn': {'cn','CN'}, 'tw': {'tw','TW'}, 'hk': {'hk','HK'},
    'jp': {'jp','JP'}, 'kr': {'kr','KR'},
    'latam': {'latam','MX','BR','AR','CL','CO','PE','VE','EC','BO','PY','UY','CU','DO','HT','GT','HN','SV','NI','CR','PA','PR','BZ'},
    'sea': {'sea','TH','VN','ID','MY','SG','PH','MM','KH','LA','BN','TL'},
    'in': {'in','IN'},
}
KNOWN = set().union(*GROUPS.values())

def buckets_of(codes):
    out = set()
    for c in codes or []:
        cu = str(c).upper(); cl = str(c).lower()
        for g, s in GROUPS.items():
            if cu in s or cl in s or c in s:
                out.add(g)
    return out

def load_raw(mid):
    p = os.path.join(RAW, str(mid) + '.json')
    if not os.path.isfile(p):
        return None
    try:
        return json.load(open(p, encoding='utf-8'))
    except Exception:
        return None

def raw_geo(d):
    cs = [str(x).strip().upper() for x in (d.get('origin_country') or []) if len(str(x).strip()) == 2]
    src = 'origin_country'
    if not cs:
        cs = [str((x or {}).get('iso_3166_1') or '').strip().upper()
              for x in (d.get('production_countries') or [])]
        cs = [c for c in cs if len(c) == 2]
        src = 'production_countries'
    lang = str(d.get('original_language') or '').strip().lower()
    return cs, ([lang] if len(lang) in (2,3) and lang.isalpha() else []), src

def main():
    light = json.load(open(SNAP + '/light.json', encoding='utf-8'))['items']
    tv = json.load(open(SNAP + '/works_tv.json', encoding='utf-8'))['items']

    print('=== 电影快照审计（共 %d 部）===' % len(light))
    stat = collections.Counter()
    mismatch_country, mismatch_lang, conflict_region = [], [], []
    origin_missing = 0
    raw_missing = 0
    new_bucket_samples = collections.defaultdict(list)
    lang_dist = collections.Counter()
    unknown_codes = collections.Counter()

    for m in light:
        mid = m.get('tmdb_id')
        stat['total'] += 1
        if m.get('countries'): stat['has_countries'] += 1
        if m.get('langs'): stat['has_langs'] += 1
        if m.get('region'): stat['has_region'] += 1
        for l in (m.get('langs') or []): lang_dist[l] += 1
        for c in (m.get('countries') or []):
            if str(c).upper() not in KNOWN and str(c).lower() not in KNOWN:
                unknown_codes[str(c)] += 1
        d = load_raw(mid)
        if not d:
            raw_missing += 1
            continue
        rc, rl, src = raw_geo(d)
        if src != 'origin_country': origin_missing += 1
        if rc != (m.get('countries') or []):
            if len(mismatch_country) < 12:
                mismatch_country.append((mid, m.get('title_cn'), src, rc, m.get('countries')))
            stat['country_mismatch'] += 1
        if rl != (m.get('langs') or []):
            if len(mismatch_lang) < 12:
                mismatch_lang.append((mid, m.get('title_cn'), rl, m.get('langs')))
            stat['lang_mismatch'] += 1
        # region 是否与 countries 细项推导桶自洽
        bs = buckets_of(m.get('countries') or [])
        reg = str(m.get('region') or '').lower()
        if bs and reg not in bs:
            stat['region_conflict'] += 1
            if len(conflict_region) < 15:
                conflict_region.append((mid, m.get('title_cn'), reg, sorted(bs), m.get('countries'), d.get('origin_country'), d.get('production_countries') and [x.get('iso_3166_1') for x in d['production_countries'][:4]]))
        for g in ('latam','sea','in'):
            if reg == g or g in bs:
                if len(new_bucket_samples[g]) < 12:
                    new_bucket_samples[g].append((mid, m.get('title_cn'), reg, m.get('countries'), m.get('langs'), d.get('original_language')))

    print('字段覆盖:', {k: stat[k] for k in ('total','has_countries','has_langs','has_region')})
    print('原始详情缺失:', raw_missing, ' origin_country 缺失回退 production_countries:', origin_missing)
    print('countries 与原始不一致:', stat['country_mismatch'])
    for x in mismatch_country[:6]: print('  ', x)
    print('langs 与原始不一致:', stat['lang_mismatch'])
    for x in mismatch_lang[:6]: print('  ', x)
    print('region 与 countries 推导桶冲突:', stat['region_conflict'])
    for x in conflict_region[:10]: print('  ', x)

    print('\n电影 region 分布:', dict(collections.Counter(str(m.get('region') or 'none') for m in light).most_common()))
    print('电影语言分布 Top20:', lang_dist.most_common(20))
    print('未知/未映射国家码 Top15:', unknown_codes.most_common(15))
    for g in ('latam','sea','in'):
        print('\n新桶 %s 样例:' % g)
        for x in new_bucket_samples[g][:10]: print('  ', x)

    # 剧集侧
    print('\n=== 剧集/综艺快照审计（共 %d 部）===' % len(tv))
    tstat = collections.Counter(); tconf = []
    for m in tv:
        cs = m.get('countries') or []
        if cs: tstat['has_countries'] += 1
        if m.get('langs'): tstat['has_langs'] += 1
        bs = buckets_of(cs)
        # 剧集没有 region 字段；检查 countries 是否含未知码
        for c in cs:
            if str(c).upper() not in KNOWN and str(c).lower() not in KNOWN:
                tstat['unknown_code'] += 1
                if len(tconf) < 10: tconf.append((m.get('id'), m.get('title_cn'), cs))
    print('字段覆盖:', dict(tstat))
    print('含未知国家码样例:', tconf)
    print('剧集地区桶命中:', dict(collections.Counter(
        g for m in tv for g in buckets_of(m.get('countries') or [])
    ).most_common()))

if __name__ == '__main__':
    main()
