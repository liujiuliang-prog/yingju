# v0.9.0：推荐换批保证每批约12部——曝光历史改为短期、limit→12、二次兜底补足
import io
p='yingju-demo/static/index.html'
s=io.open(p,encoding='utf-8').read(); orig=s

# 1) 曝光历史 160 → 24（最近2批），避免累积排除吃空候选池
s=s.replace("return Array.isArray(a)?a.map(Number).filter(x=>x>0).slice(-160):[];",
            "return Array.isArray(a)?a.map(Number).filter(x=>x>0).slice(-24):[]; // v0.9.0：只记最近约2批，保证换批有内容")
s=s.replace("try{localStorage.setItem('yj_rec_seen_v1',JSON.stringify((ids||[]).slice(-160)));}catch(e){}",
            "try{localStorage.setItem('yj_rec_seen_v1',JSON.stringify((ids||[]).slice(-24)));}catch(e){}")

# 2) exclude 160 → 24，注释同步
s=s.replace("// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。",
            "// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。") if "// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。" in s else s
s=s.replace("// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。", "// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。")
old="// 曝光历史只用于当前批去重：保留最近约 2 批（24 部），不无限累积。"
# 实际注释行（v0.8.7）替换
s=s.replace("// 曝光历史跨会话保存，重新进入画面也排除；exclude 取最近的 160 部（后端上限 200）。",
            "// 曝光历史只短期保留最近约 2 批（24 部）：保证每次换批都有内容，同时避免连续重复。")
s=s.replace("const exclude=[...new Set([...marked,...prev])].filter(x=>x>0).slice(-160);",
            "const exclude=[...new Set([...marked,...prev])].filter(x=>x>0).slice(-24);")

# 3) limit 10 → 12（两处：qs 和补位切片）
s=s.replace("+'&limit=10&offset='+offset;", "+'&limit=12&offset='+offset;")
s=s.replace("const g=await api('/v1/home/grid?'+qs.replace('limit=10','limit=12'));",
            "const g=await api('/v1/home/grid?'+qs);")
s=s.replace("fresh.push(...more.slice(0,10-fresh.length));",
            "fresh.push(...more.slice(0,12-fresh.length));")
s=s.replace("items=fresh.slice(0,10);", "items=fresh.slice(0,12);")
s=s.replace("state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);",
            "state.lastRecIds=items.map(c=>backendWorkId(c)).filter(x=>x>0).slice(0,12);")
# recShownIds/recSeen 的 160 → 24
s=s.replace("].slice(-160);\n      state.recSeen=", "].slice(-24);\n      state.recSeen=")
s=s.replace("state.recShownIds=[...new Set([...(state.recShownIds||[]),...state.lastRecIds])].slice(-160);",
            "state.recShownIds=[...new Set([...(state.recShownIds||[]),...state.lastRecIds])].slice(-24);")
s=s.replace("state.recSeen=[...new Set([...(state.recSeen||[]),...state.lastRecIds])].slice(-160);",
            "state.recSeen=[...new Set([...(state.recSeen||[]),...state.lastRecIds])].slice(-24);")

# 4) 补位兜底：若换批后不足 8 部，放宽 exclude 只保留当前批重新拉一次（保证有内容）
old_tail="""      items=fresh.slice(0,12);
      state.lastRecIds="""
new_tail="""      // v0.9.0 保底：连续换批后若仍不足 8 部，用「只排除当前批」重新拉一次，
      // 优先保证用户每次都能看到约 12 部（宁可跨批复用，也不出现空推荐）。
      if(fresh.length<8){
        try{
          const onlyCur=[...new Set([...(state.lastRecIds||[])])].filter(x=>x>0);
          let q3='user_id='+encodeURIComponent(uid)+'&lang='+encodeURIComponent(state.lang.code||'zh')
            +'&limit=12&offset='+((offset+53)%240);
          if(onlyCur.length)q3+='&exclude='+encodeURIComponent(onlyCur.join(','));
          const d3=await api('/v1/recommend?'+q3);
          const more3=(d3?.items||[]).map(normCard).filter(c=>!markState(c)
            &&!onlyCur.includes(backendWorkId(c))&&!fresh.some(f=>backendWorkId(f)===backendWorkId(c));
          fresh.push(...more3.slice(0,12-fresh.length));
        }catch(e){}
      }
      items=fresh.slice(0,12);
      state.lastRecIds="""
assert old_tail in s
s=s.replace(old_tail,new_tail)

assert s!=orig
io.open(p,'w',encoding='utf-8').write(s)
print('frontend patched')
print('exclude slice24:', '.slice(-24)' in s)
print('limit12:', '&limit=12&offset=' in s)
