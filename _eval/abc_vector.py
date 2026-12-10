# -*- coding: utf-8 -*-
"""画像向量级 A/B 对比 · 验证"路径稳定性"是否等于"画像收敛"。

用户反馈：首页数量相同 ≠ 画像相同。两个用户可能都得到 6 部动画，但
画像分别是 {动画,社会议题,悬疑} vs {动画,犯罪,黑色幽默}，下一批排序会不同。

本脚本直接比较 A/B 两组最终画像向量，看三个指标：
  1. 共有标签权重差异（对称差异 / 余弦相似度）
  2. 正负方向一致性（共有标签的符号是否一致）
  3. 未参与测试的探针影片，在两组画像下的匹配分是否接近

并做两层验证：
  验证1 顺序独立性：相同影片集合、不同顺序（A/B 序列本身）
  验证2 表达独立性：不同影片表达同类偏好（如用不同日漫表达"喜欢日漫"）

纯本地计算，调用线上同款 taste_engine.build_profile，不污染账号。
"""
import json, os, sys, math

ROOT = r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/yingju-demo/cloud"
sys.path.insert(0, os.path.join(ROOT, "src"))
S = os.path.join(ROOT, "snapshot")
import taste_engine as TE

by_id = {m["tmdb_id"]: m for m in json.load(open(os.path.join(S,"light.json"),encoding="utf-8"))["items"]}
tags  = json.load(open(os.path.join(S,"tags.json"),encoding="utf-8"))
pools = json.load(open(os.path.join(S,"pools.json"),encoding="utf-8"))
pool_ids = set(p["id"] for v in pools.values() for p in v)

def prof_of(mid_states):
    """mid_states: [(mid, state), ...] → 画像向量（age_days=0，等价于刚标记）"""
    marks = {mid: {"state": st, "age_days": 0} for mid, st in mid_states}
    return TE.build_profile(marks, by_id, tags)

def movie_title(mid):
    m = by_id.get(mid)
    return (m.get("title_cn") or m.get("title_orig")) if m else str(mid)

def cmp_vec(pa, pb, label):
    keys = set(pa) | set(pb)
    common = set(pa) & set(pb)
    only_a = set(pa) - set(pb); only_b = set(pb) - set(pa)
    # 余弦相似度（把画像稀疏向量当向量）
    dot = sum(pa.get(k,0)*pb.get(k,0) for k in keys)
    na = math.sqrt(sum(v*v for v in pa.values())); nb = math.sqrt(sum(v*v for v in pb.values()))
    cos = dot/(na*nb) if na and nb else 0.0
    # 共有标签权重差（绝对值均值）
    diffs = [abs(pa[k]-pb[k]) for k in common]
    mad = sum(diffs)/len(diffs) if diffs else 0.0
    # 方向一致性：共有且都非零的标签，符号是否相同
    both_nz = [k for k in common if abs(pa[k])>1e-9 and abs(pb[k])>1e-9]
    agree = sum(1 for k in both_nz if (pa[k]>0)==(pb[k]>0))
    sign_agree = agree/len(both_nz) if both_nz else 1.0
    print(f"  [{label}] 向量维度 A={len(pa)} B={len(pb)} 共有={len(common)} 仅A={len(only_a)} 仅B={len(only_b)}")
    print(f"         余弦相似度={cos:.4f}  共有标签平均权重差={mad:.4f}  正负方向一致率={sign_agree:.2%} ({agree}/{len(both_nz)})")
    return {"cos":round(cos,4),"mad":round(mad,4),"sign_agree":round(sign_agree,4),
            "dim_a":len(pa),"dim_b":len(pb),"common":len(common),"only_a":len(only_a),"only_b":len(only_b)}

def probe_scores(prof, probe_ids):
    """用候选池打分逻辑，算探针影片在给定画像下的亲和度 aff。"""
    out={}
    by_mid = {}
    for d,pool in pools.items():
        di=int(d)
        for p in pool:
            if p["id"] in probe_ids:
                by_mid[p["id"]]=(di,p)
    for mid in probe_ids:
        if mid not in by_mid: continue
        di,p = by_mid[mid]
        aff = prof.get((di,"地域",str(di)),0.0)
        for dim,codes in p.get("tags",{}).items():
            for c in codes:
                aff += prof.get((di,dim,c),0)
        out[mid]=aff
    return out

def cmp_probes(pa,pb,probe_ids,label,topn=12):
    sa=probe_scores(pa,probe_ids); sb=probe_scores(pb,probe_ids)
    common=[m for m in probe_ids if m in sa and m in sb]
    # 每部探针的分差
    absdiff=[abs(sa[m]-sb[m]) for m in common]
    mad=sum(absdiff)/len(absdiff) if absdiff else 0
    maxd=max(absdiff) if absdiff else 0
    # TopN 探针重合度（Jaccard）
    ta=set(sorted(common,key=lambda m:-sa[m])[:topn]); tb=set(sorted(common,key=lambda m:-sb[m])[:topn])
    jac=len(ta&tb)/len(ta|tb) if (ta|tb) else 1.0
    print(f"  [{label}] 探针数={len(common)} 平均|分差|={mad:.4f} 最大分差={maxd:.4f} Top{topn}重合Jaccard={jac:.2f}")
    return {"n":len(common),"mad":round(mad,4),"maxdiff":round(maxd,4),"top_jaccard":round(jac,3)}

results={}

# ============ 验证1：顺序独立性（A/B 原始序列，最终集合相同）============
print("="*70)
print("验证1 · 顺序独立性：相同影片集合，不同表达顺序")
print("="*70)
A=[(1244492,"want_watch"),(372058,"want_watch"),(129,"want_watch"),(496243,"want_watch"),(10775,"want_watch")]
B=[(496243,"want_watch"),(10775,"want_watch"),(1244492,"want_watch"),(372058,"want_watch"),(129,"want_watch")]
pa=prof_of(A); pb=prof_of(B)
r1=cmp_vec(pa,pb,"A vs B 画像")
print("  说明：A/B 最终标记集合相同且全为正向，build_profile 按 age_days 排序（同为0时稳定），")
print("        理论上向量应完全一致——若不一致，说明排序对相同集合敏感。")

# 探针：候选池里未参与测试的影片（覆盖各语区、各题材）
import random; random.seed(2026)
probe_ids=random.sample(sorted(pool_ids - {m for m,_ in A}), 60)
results["顺序独立性"]={"向量":r1,"探针":cmp_probes(pa,pb,probe_ids,"A vs B 探针")}

# ============ 验证2：表达独立性（不同影片表达同类偏好）============
print("\n"+"="*70)
print("验证2 · 表达独立性：不同影片集合表达相同偏好")
print("="*70)
# 找两组不同的日漫（domain=3 且含动画标签），都不在探针里
anime=[p["id"] for p in pools["3"] if "动画" in (p.get("t") or [])]
anime=[m for m in anime if m in by_id]
print(f"  动画候选数={len(anime)}")
group1=anime[:4]; group2=anime[4:8]
print("  组1:",[movie_title(m) for m in group1])
print("  组2:",[movie_title(m) for m in group2])
pg1=prof_of([(m,"want_watch") for m in group1])
pg2=prof_of([(m,"want_watch") for m in group2])
r2=cmp_vec(pg1,pg2,"不同日漫组")
probe2=random.sample(sorted(pool_ids - set(group1) - set(group2)),60)
results["表达独立性_日漫"]={"向量":r2,"探针":cmp_probes(pg1,pg2,probe2,"不同日漫探针")}

# 跨类表达：一组喜欢日漫+华语，另一组喜欢不同日漫+不同华语，但题材结构相近
zh1=[p["id"] for p in pools["1"] if "剧情" in (p.get("t") or [])][:3]
zh2=[p["id"] for p in pools["2"] if "剧情" in (p.get("t") or [])][:3]
pc1=prof_of([(m,"want_watch") for m in group1]+[(m,"want_watch") for m in zh1])
pc2=prof_of([(m,"want_watch") for m in group2]+[(m,"want_watch") for m in zh2])
r3=cmp_vec(pc1,pc2,"跨语区同题材")
results["表达独立性_跨语区"]={"向量":r3,"探针":cmp_probes(pc1,pc2,probe2,"跨语区探针")}

json.dump(results,open(r"c:/Users/wo92/WorkBuddy/2026-11-20-11-43-49/yingju/_eval/abc_vector_results.json","w",encoding="utf-8"),ensure_ascii=False,indent=2)
print("\n[DONE] 结果已存 abc_vector_results.json")
