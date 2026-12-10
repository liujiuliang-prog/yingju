import json,urllib.request,urllib.parse,concurrent.futures,ssl,re
rows=json.load(open('curated_http.json',encoding='utf-8'))
ctx=ssl.create_default_context();ctx.check_hostname=False;ctx.verify_mode=ssl.CERT_NONE
Q='欢迎来龙餐馆'
def check(r):
    api=r['api'];sep='&' if '?' in api else '?'
    url=api+sep+'ac=videolist&wd='+urllib.parse.quote(Q)
    try:
        req=urllib.request.Request(url,headers={'User-Agent':'Mozilla/5.0'})
        d=json.loads(urllib.request.urlopen(req,timeout=15,context=ctx).read().decode('utf-8','ignore'))
        rows=[x for x in (d.get('list') or []) if Q in str(x.get('vod_name') or '') or '龙餐馆' in str(x.get('vod_name') or '')]
        if not rows: return (r['name'],'无精确片',0,'')
        x=rows[0]
        pf=str(x.get('vod_play_from') or '');pu=str(x.get('vod_play_url') or '')
        first=pu.split('$$$')[0];url1=first.split('#')[0].split('$')[-1]
        # 探测播放地址是否可达（HEAD）
        ok='?'
        if url1.startswith('http'):
            try:
                rq=urllib.request.Request(url1,method='HEAD',headers={'User-Agent':'Mozilla/5.0'})
                resp=urllib.request.urlopen(rq,timeout=10,context=ctx)
                ok=str(resp.status)
            except Exception as e: ok='ERR'
        return (r['name'],pf.split('$$$')[0],len(rows),f'{ok} {url1[:60]}')
    except Exception as e:return (r['name'],'FAIL',0,str(e)[:40])
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as ex:res=list(ex.map(check,rows))
for n,pf,cnt,u in res:print(f'{n[:20]:22s} 线路={pf[:14]:16s} 精确{cnt}条  播放探测:{u}')
