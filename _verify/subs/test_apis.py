import json,urllib.request,urllib.parse,concurrent.futures,ssl
apis=json.load(open('http_apis.json',encoding='utf-8'))
Q='欢迎来龙餐馆'
ctx=ssl.create_default_context();ctx.check_hostname=False;ctx.verify_mode=ssl.CERT_NONE
def test(item):
    api,name=item
    sep='&' if '?' in api else '?'
    url=api+sep+'ac=videolist&wd='+urllib.parse.quote(Q)
    try:
        req=urllib.request.Request(url,headers={'User-Agent':'Mozilla/5.0'})
        raw=urllib.request.urlopen(req,timeout=18,context=ctx).read().decode('utf-8','ignore')
        d=json.loads(raw)
        rows=d.get('list') or []
        titles=[str(r.get('vod_name') or '') for r in rows]
        hits=[x for x in titles if Q[:3] in x or '龙餐馆' in x or '欢迎' in x]
        return (name,api,len(rows),hits[:3],titles[:5],None)
    except Exception as e:
        return (name,api,0,[],[],str(e)[:60])
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as ex:
    res=list(ex.map(test,apis.items()))
for name,api,n,hits,sample,err in res:
    flag='命中' if hits else ('垃圾' if n>0 else ('失败' if err else '空'))
    print(f'[{flag}] {name[:22]:24s} 返回{n:3d} 命中{hits[:2]} 样例{sample[:3]} {err or ""}')
json.dump([{'name':n,'api':a,'n':c,'hits':h,'sample':s,'err':e} for n,a,c,h,s,e in res],
          open('api_test_result.json','w',encoding='utf-8'),ensure_ascii=False,indent=1)
