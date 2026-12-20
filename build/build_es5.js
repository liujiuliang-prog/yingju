/**
 * 品味 index.html ES5 全量降级构建脚本
 * 目标：IE11（=纯 ES5 引擎，覆盖被阉割的国产电视 WebView）
 * 与旧版(chrome:58)的区别：旧版保留 async/箭头/const，阉割 WebView 遇到 async
 * 直接 SyntaxError 整个 script 块崩掉（静态菜单在、JS 功能全挂）。本版强制把
 * 所有 ES6+ 语法降到 ES5，并内联 regenerator-runtime 供 async→generator 使用。
 * 用法：NODE_PATH=<babel所在node_modules> node build_es5.js <input.html> <output.html>
 */
const fs = require('fs');
const babel = require('@babel/core');

const [,, inPath, outPath] = process.argv;
if (!inPath || !outPath) { console.error('usage: node build_es5.js <in> <out>'); process.exit(1); }

let html = fs.readFileSync(inPath, 'utf8');
let count = 0, totalBefore = 0, totalAfter = 0;

// 仅匹配无 src 属性、非 module 的内联脚本（保留外链 qrcode.min.js 不动）
const re = /<script((?![^>]*\bsrc=)[^>]*)>([\s\S]*?)<\/script>/g;
html = html.replace(re, (full, attrs, body) => {
  if (!body || !body.trim()) return full;
  try {
    const out = babel.transformSync(body, {
      presets: [[require.resolve('@babel/preset-env'), {
        targets: { ie: '11' },   // 纯 ES5 引擎，强制转 async/箭头/const/let/模板串
        modules: false,
      }]],
      configFile: false,
      babelrc: false,
      comments: false,
      sourceType: 'script',
      compact: false,
    });
    count++;
    totalBefore += body.length;
    totalAfter += out.code.length;
    console.log(`  script#${count}: ${body.length} -> ${out.code.length} chars`);
    return `<script${attrs}>${out.code}</script>`;
  } catch (e) {
    console.error(`  script#${count + 1} 转译失败: ${e.message}`);
    process.exit(2);
  }
});

// 注入 regenerator-runtime：preset-env 把 async→generator 后依赖全局 regeneratorRuntime。
// 只在页面里还没有时注入一次，放在第一个 <script> 之前，保证后续脚本可用。
const regenCode = fs.readFileSync(require.resolve('regenerator-runtime/runtime.js'), 'utf8');
if (html.indexOf('regeneratorRuntime') < 0 || html.indexOf('function _asyncToGenerator') >= 0) {
  if (html.indexOf('/* regenerator-runtime inline */') < 0) {
    const first = html.indexOf('<script');
    html = html.slice(0, first) + '<script>/* regenerator-runtime inline */\n' + regenCode + '\n</script>\n' + html.slice(first);
    console.log('  已注入 regenerator-runtime:', regenCode.length, 'chars');
  }
}

fs.writeFileSync(outPath, html, 'utf8');
console.log(`完成：转译 ${count} 段，${totalBefore} -> ${totalAfter} chars，输出 ${outPath} (${html.length} chars)`);
