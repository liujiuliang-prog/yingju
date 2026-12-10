import json,urllib.request,urllib.parse,concurrent.futures,ssl
apis=json.load(open('http_apis.json',encoding='utf-8'))
QUERIES=['欢迎来龙餐馆','半泽直树','盗梦空间']
ctx=ssl.create_default_context();ctx.check_hostname=False;ctx.verify_mode=ssl.CERT_NONE
def qtest(item):
    api,name=item;sep='&' if '?' in api else '?'
    out={}
    for Q in QUERIES:
        try:
            url=api+sep+'ac=videolist&wd='+urllib.parse.quote(Q)
            req=urllib.request.Request(url,headers={'User-Agent':'Mozilla/5.0'})
            d=json.loads(urllib.request.urlopen(req,timeout=15,context=ctx).read().decode('utf-8','ignore'))
            rows=d.get('list') or [];titles=[str(r.get('vod_name') or '') for r in rows]
            out[Q]=(len(titles),any(Q in x or (Q=='欢迎来龙餐馆' and '龙餐馆' in x) for x in titles))
        except Exception: out[Q]=(0,False)
    return name,api,out
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as ex: res=list(ex.map(qtest,apis.items()))
print(f"{'站点':24s} {'欢迎来龙餐馆':14s} {'半泽直树':12s} {'盗梦空间':12s}  判定")
rows=[]
for name,api,o in res:
    cells=[];score=0
    for Q in QUERIES:
        n,hit=o[Q];cells.append(f'{n}/{"✓" if hit else "✗"}');score+=1 if hit else 0
    verdict='优质' if score==3 else ('可用' if score==2 else ('垃圾' if score<=1 and any(o[q][0]>0 for q in QUERIES) else '失效'))
    print(f'{name[:22]:24s} {cells[0]:14s} {cells[1]:12s} {cells[2]:12s}  {verdict}')
    rows.append({'name':name,'api':api,'score':score,'detail':o,'verdict':verdict})
json.dump(rows,open('multi_result.json','w',encoding='utf-8'),ensure_ascii=False,indent=1)
