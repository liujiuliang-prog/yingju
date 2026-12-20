/**
 * 品味 index.html ES5 降级构建脚本
 * 目标：Chrome 58（覆盖老电视 WebView），仅转译 ?./??/对象展开等现代语法，
 * 保留 const/箭头/async（Chrome 58 原生支持），把内联 <script> 转译后写回 HTML。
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
  // 跳过空脚本
  if (!body || !body.trim()) return full;
  try {
    const out = babel.transformSync(body, {
      presets: [[require.resolve('@babel/preset-env'), { targets: { chrome: '58' }, modules: false, loose: true }]],
      configFile: false,
      babelrc: false,
      comments: true,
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

fs.writeFileSync(outPath, html, 'utf8');
console.log(`完成：转译 ${count} 段，${totalBefore} -> ${totalAfter} chars，输出 ${outPath} (${html.length} chars)`);
