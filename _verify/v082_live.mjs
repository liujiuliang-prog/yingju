import { readFileSync } from 'fs';
// 直接请求线上 API 验证榜单数据（不依赖浏览器缓存）
const API='https://api.truegrid.cc.cd';
const keys=['filmarks_trend_movie','filmarks_rec_movie','rank_tv_filmarks','rank_tv','hot_tv','rank_tv_cn','rank_tv_kr','rank_tv_us','hot_movie','week_movie'];
for(const k of keys){
  const r=await fetch(API+'/v1/charts?key='+k);
  let d; try{d=await r.json()}catch(e){console.log(k,'HTTP',r.status,'non-json');continue}
  if(r.status!==200){console.log(k,'HTTP',r.status,d.error||'');continue}
  const items=d.items||[];
  console.log(k,'|',d.title,'| n='+items.length,'| top:',items.slice(0,6).map(x=>x.title+'['+(x.type||'?')+'/'+x.year+']').join(', '));
}
