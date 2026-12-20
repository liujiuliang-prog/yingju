/**
 * 品味 · 域名分流（Cloudflare Pages Functions）
 *
 * 同一个 Pages 项目 yingju-web 服务两个域名：
 *   - truegrid.cc.cd（对外正式站）→ 返回介绍站 landing.html（Stremio 风格多语言落地页）
 *   - yingju-web.pages.dev / 预览域（内部测试）→ 完全放行原完整 Web App（index.html）
 *
 * 设计要点：
 *  1. 只把「页面导航请求」重写到介绍站；静态资源（apk/隐私/svg/js/robots 等）一律放行，
 *     保证介绍站里的下载按钮、隐私政策、品牌 logo 都能正常取到原文件。
 *  2. 测试域（pages.dev）直接 next()，行为与改造前完全一致，不影响既有测试。
 *  3. 不动域名绑定、不动原 index.html，push 即生效；回退只需删除本文件。
 *  4. /translation/{cn,tw,en,ja,ko} 直接访问/刷新也能返回介绍站（前端语言切换用 replaceState，
 *     正常不会重新请求，但刷新需要服务端兜底）。
 *  5. ★ 回归防护：APP 内嵌 WebView 同样访问正式域（?mode=mobile|tv，UA 含 PinweiAndroid），
 *     这类请求必须放行原 Web App——否则 APP 里会错误显示介绍站（首屏下载按钮、无登录功能）。
 */

const PROD_HOSTS = new Set(['truegrid.cc.cd', 'www.truegrid.cc.cd']);

// 介绍站页面路由：根、/index.html、/translation/xx
function isLandingPage(pathname) {
  if (pathname === '/' || pathname === '/index.html') return true;
  return /^\/translation\/[a-z]+\/?$/i.test(pathname);
}

export async function onRequest(context) {
  const { request, next, env } = context;
  const url = new URL(request.url);
  const host = (request.headers.get('host') || '').toLowerCase().split(':')[0];

  // 测试域与其它域：完全放行原 Web App，行为不变
  if (!PROD_HOSTS.has(host)) return next();

  // ★ 关键：APP 内嵌 WebView 也访问正式域（truegrid.cc.cd/?mode=mobile|tv），
  //   必须放行原 Web App，否则 APP 里会显示介绍站（首屏下载按钮、无登录功能）。
  //   判定：UA 含 PinweiAndroid（原生注入）或 URL 带 mode 参数（APP 必带）。
  const ua = request.headers.get('user-agent') || '';
  if (/PinweiAndroid/i.test(ua) || url.searchParams.has('mode')) return next();

  // 正式域：仅浏览器页面导航重写到介绍站
  if (!isLandingPage(url.pathname)) return next();

  // 通过 Pages 静态资源 binding 取介绍站内容（ASSETS.fetch 不经过本 middleware，无递归）
  try {
    const assetUrl = new URL('/landing.html', url);
    const asset = await env.ASSETS.fetch(new Request(assetUrl));
    return new Response(asset.body, {
      status: 200,
      headers: {
        'Content-Type': 'text/html; charset=utf-8',
        'Cache-Control': 'no-cache, must-revalidate',
      },
    });
  } catch (e) {
    // 极端情况下 binding 不可用：放行原站，保证不白屏
    return next();
  }
}
