# -*- coding: utf-8 -*-
"""
把散人原材料库（剧集 raw + 演员 base）变换成【客户端 API 契约】格式的数据包。
用途：真机测试时能看到真实数据，避免空态。不改客户端一行代码。

数据源：
  1) 线上剧集索引（2112 部，含海报/分季计数）—— 用作"有海报"的剧集底库
  2) tv_series_raw.csv（5829 部）—— 原材料剧集库，补地区覆盖（英西意印泰等）
  3) tv_actors_base.csv（28325 人）—— 演员库，含头像路径 + person id + 作品文本

变换产物（data/ 下，字段严格对齐客户端 parseOne/detailParsed/person 契约）：
  works.json           剧集 brief 列表
  details_by_id.json   id -> 详情（演员对象数组含头像+id、tags、overview）
  persons.json         演员库
  person_by_id.json    id -> 人物详情
  person_by_name.json  名字 -> id（供 name 搜索）

复现：python3 transform.py
"""
import csv, json, os, re

WORK = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(WORK, 'data')
os.makedirs(DATA, exist_ok=True)

SERIES = '/root/uploads/1797943721238463703-tv_series_raw.csv'
ACTORS = '/root/uploads/1797943721145681304-tv_actors_base.csv'
ONLINE = '/root/.codebuddy/artifact/2f8a7d30-9c21-4f0b-1d92-32ff791e7000/datawork/online_series_index.json'
IMG = 'https://image.tmdb.org/t/p/'


def read_csv(p):
    with open(p, encoding='utf-8-sig') as f:
        return list(csv.DictReader(f))


def parse_works(w):
    """works: '剧名(角色)；剧名(角色)' -> [剧名]"""
    out = []
    for seg in re.split(r'[；;]', w or ''):
        m = re.match(r'\s*(.+?)\s*[\(（]', seg)
        title = (m.group(1) if m else seg).strip()
        if title:
            out.append(title)
    return out


def poster_url(path, size='w342'):
    return IMG + size + path if path and path.strip() else ''


def main():
    sr = read_csv(SERIES)
    ar = read_csv(ACTORS)
    online = json.load(open(ONLINE))

    # ---------- 演员索引 ----------
    actor_by_id = {}
    actor_by_name = {}
    cast_by_work = {}  # 剧名 -> [演员对象]（反向从 works 建，免去逐部拉 detail）
    credits_by_id = {}  # person id -> 作品名列表（一次遍历，避免 O(n²) 重扫）
    for a in ar:
        pid = a['tmdb_person_id'].strip()
        if not pid:
            continue
        name = a['name'].strip()
        orig = a['original_name'].strip()
        photo = poster_url(a['profile_path'], 'w185')
        rec = {'id': pid, 'name': name, 'name_en': orig, 'photo': photo, 'canLike': True}
        actor_by_id[pid] = rec
        for k in (name, orig):
            if k:
                actor_by_name.setdefault(k, pid)
        credits = parse_works(a['works'])
        credits_by_id[pid] = credits
        for w in credits:
            cast_by_work.setdefault(w, []).append(rec)

    # ---------- 剧集 brief ----------
    # 原材料库 tmdb_id -> region（交集剧集直接借用它补全线上 brief 的地区）
    raw_region = {}
    for x in sr:
        tid = str(x['  ']).strip()
        if tid.isdigit():
            raw_region[tid] = x['region'].strip()

    # country_names -> 地区分类（用料库同款口径，给非交集线上剧集补 region）
    def region_from_countries(names):
        if not names:
            return ''
        n = names[0]
        mapping = {
            '美国': '美加', '加拿大': '美加', '英国': '英国', '日本': '日本',
            '韩国': '韩国', '中国大陆': '中国大陆', '中国台湾': '中国台湾',
            '西班牙': '西班牙', '意大利': '意大利', '法国': '法国', '印度': '印度',
            '泰国': '泰国', '德国': '其它欧洲',
        }
        return mapping.get(n, '其它欧洲' if n else '')

    works = []
    online_ids = set(online.keys())
    for tid, b in online.items():
        item = dict(b)  # 线上 brief 已是契约格式（含海报），复制后补 region
        if not item.get('region'):
            item['region'] = raw_region.get(tid) or region_from_countries(b.get('country_names'))
        works.append(item)
    for x in sr:
        tid = str(x['  ']).strip()
        if tid in online_ids or not tid.isdigit():
            continue
        yr = x['first_air_date'][:4] if re.match(r'\d{4}', x['first_air_date']) else ''
        works.append({
            'id': -int(tid),
            'tmdb_id': int(tid),
            'title': x['name'].strip(),
            'title_orig': x['original_name'].strip(),
            'work_type': 'series',
            'year': int(yr) if yr else 0,
            'vote_avg': float(x['vote_average']) if x['vote_average'] else 0,
            'vote_count': int(float(x['vote_count'])) if x['vote_count'] else 0,
            'region': x['region'].strip(),
            'poster': '',  # 原材料库无海报路径，降级占位
            'overview': x['overview'].strip(),
        })

    # ---------- 详情（演员用反向索引补头像+id） ----------
    def dedup(seq):
        seen, out = set(), []
        for r in seq:
            if r['id'] in seen:
                continue
            seen.add(r['id'])
            out.append(r)
        return out

    details = {}
    for w in works:
        title = w.get('title', '')
        torig = w.get('title_orig', '') or ''
        cast = dedup(cast_by_work.get(title, []) + cast_by_work.get(torig, []))[:24]
        poster = w.get('poster', '') or ''
        details[str(w['id'])] = {
            'overview': w.get('overview', '') or '',
            'directors': [],
            'cast': cast,
            'tags': {'地区': [w['region']]} if w.get('region') else {},
            'backdrop': '',
            'poster_hd': poster.replace('w342', 'w500'),
        }

    # ---------- 人物库 ----------
    persons = []
    person_by_id = {}
    for pid, rec in actor_by_id.items():
        p = {
            'id': pid,
            'name': rec['name'],
            'image': rec['photo'],
            'known_for': 'Acting',
            'credits': credits_by_id.get(pid, [])[:20],
        }
        persons.append(p)
        person_by_id[pid] = p

    # ---------- 落盘 ----------
    json.dump(works, open(os.path.join(DATA, 'works.json'), 'w'), ensure_ascii=False)
    json.dump(details, open(os.path.join(DATA, 'details_by_id.json'), 'w'), ensure_ascii=False)
    json.dump(persons, open(os.path.join(DATA, 'persons.json'), 'w'), ensure_ascii=False)
    json.dump(person_by_id, open(os.path.join(DATA, 'person_by_id.json'), 'w'), ensure_ascii=False)
    json.dump(actor_by_name, open(os.path.join(DATA, 'person_by_name.json'), 'w'), ensure_ascii=False)

    with_poster = sum(1 for w in works if w.get('poster'))
    with_cast = sum(1 for d in details.values() if d['cast'])
    with_photo = sum(1 for d in details.values() for c in d['cast'] if c['photo'])
    print('剧集 brief:', len(works), '/ 有海报:', with_poster)
    print('详情条目:', len(details), '/ 有演员:', with_cast, '/ 带头像演员条目:', with_photo)
    print('人物库:', len(persons), '/ 有头像:', sum(1 for p in persons if p['image']))
    print('演员反查索引(作品名):', len(cast_by_work))
    print('输出目录:', DATA)


if __name__ == '__main__':
    main()
