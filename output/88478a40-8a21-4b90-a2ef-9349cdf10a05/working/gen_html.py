#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import html
import re
import sys

SRC = sys.argv[1]
OUT = sys.argv[2]
TITLE = "影视荐团队交付说明"

CSS = r"""
:root {
  --ff-heading: "Microsoft YaHei", "黑体", sans-serif;
  --ff-body: "SimSun", "宋体", serif;
  --ff-mono: "Consolas", monospace;
  --fs-cover-title: 32pt;
  --fs-cover-sub: 15pt;
  --fs-h1: 18pt;
  --fs-h2: 15pt;
  --fs-h3: 13pt;
  --fs-body: 12pt;
  --fs-table: 12pt;
  --lh-body: 1.55;
  --lh-heading: 1.3;
  --fw-bold: 700;
  --fw-normal: 400;
  --color-primary: #1565C0;
  --color-text: #212121;
  --color-muted: #616161;
  --color-border: #E0E0E0;
  --color-bg: #F5F7FA;
  --spacing-paragraph: 0.75em;
  --spacing-section: 2.2em;
  --spacing-block: 1.2em;
  --spacing-cell: 0.45em;
  --spacing-toc: 0.35em;
  --margin-page: 2.54cm 2.23cm 2.54cm 3.17cm;
  --page-content-width: 15.6cm;
  --border-width: 1px;
}
@page { margin: var(--margin-page); @bottom-center { content: counter(page); } }
@page cover { @bottom-center { content: none; } }
section[role="cover"] { page: cover; }
body { max-width: var(--page-content-width); margin-left: auto; margin-right: auto;
       font-family: var(--ff-body); font-size: var(--fs-body); color: var(--color-text); }
.cover-title { font-family: var(--ff-heading); font-size: var(--fs-cover-title); font-weight: var(--fw-bold);
               color: var(--color-primary); text-align: center; margin-top: var(--spacing-section); }
.cover-sub { font-family: var(--ff-body); font-size: var(--fs-cover-sub); color: var(--color-muted);
             text-align: center; margin-top: var(--spacing-block); }
.cover-meta { font-family: var(--ff-body); font-size: var(--fs-body); color: var(--color-muted);
              text-align: center; margin-top: var(--spacing-section); }
.toc-title { font-family: var(--ff-heading); font-size: var(--fs-h1); font-weight: var(--fw-bold);
             color: var(--color-primary); text-align: center; margin-bottom: var(--spacing-block); }
.toc-list, .toc-list ol, .toc-list ul { list-style: none; }
.toc-list li { font-family: var(--ff-body); font-size: var(--fs-body); line-height: var(--lh-body);
               margin-bottom: var(--spacing-toc); }
.toc-list a { color: var(--color-text); text-decoration: none; }
.toc-list ol { margin-left: var(--spacing-block); }
h1.chapter { font-family: var(--ff-heading); font-size: var(--fs-h1); font-weight: var(--fw-bold);
             color: var(--color-primary); line-height: var(--lh-heading);
             margin-top: var(--spacing-section); margin-bottom: var(--spacing-block); }
h2.subsec { font-family: var(--ff-heading); font-size: var(--fs-h2); font-weight: var(--fw-bold);
            color: var(--color-text); line-height: var(--lh-heading);
            margin-top: var(--spacing-block); margin-bottom: var(--spacing-paragraph); }
p.body-p { font-family: var(--ff-body); font-size: var(--fs-body); line-height: var(--lh-body);
           color: var(--color-text); text-indent: 2em; text-align: justify;
           margin-bottom: var(--spacing-paragraph); }
li.body-li { font-family: var(--ff-body); font-size: var(--fs-body); line-height: var(--lh-body);
             color: var(--color-text); margin-bottom: var(--spacing-paragraph); }
table.tbl { width: 100%; border-collapse: collapse; margin-bottom: var(--spacing-block); }
th.th, td.td { border: var(--border-width) solid var(--color-border); padding: var(--spacing-cell);
               font-family: var(--ff-body); font-size: var(--fs-table); line-height: var(--lh-body);
               color: var(--color-text); vertical-align: top; }
th.th { background: var(--color-bg); font-weight: var(--fw-bold); }
code.inline { font-family: var(--ff-mono); font-size: var(--fs-body); color: var(--color-primary); }
strong.strong { font-weight: var(--fw-bold); }
"""


def inline(text):
    parts = text.split('`')
    out = []
    for i, part in enumerate(parts):
        if i % 2 == 1:
            out.append('<code class="inline">' + html.escape(part) + '</code>')
        else:
            escaped = html.escape(part)
            escaped = re.sub(r'\*\*(.+?)\*\*', r'<strong class="strong">\1</strong>', escaped)
            out.append(escaped)
    return ''.join(out)


def flush(lines, out, state):
    if not lines:
        return
    kind = state['kind']
    if kind == 'table':
        rows = [r for r in lines if not re.match(r'^\|[\s:\-|]+\|$', r)]
        if not rows:
            return
        head = [inline(c.strip()) for c in rows[0].strip('|').split('|')]
        out.append('<table class="tbl"><thead><tr>')
        out.extend('<th class="th">' + c + '</th>' for c in head)
        out.append('</tr></thead><tbody>')
        for row in rows[1:]:
            cells = [inline(c.strip()) for c in row.strip('|').split('|')]
            out.append('<tr>' + ''.join('<td class="td">' + c + '</td>' for c in cells) + '</tr>')
        out.append('</tbody></table>')
    elif kind == 'ul':
        out.append('<ul>')
        out.extend('<li class="body-li">' + inline(re.sub(r'^-\s+', '', l)) + '</li>' for l in lines)
        out.append('</ul>')
    elif kind == 'ol':
        out.append('<ol>')
        out.extend('<li class="body-li">' + inline(re.sub(r'^\d+\.\s+', '', l)) + '</li>' for l in lines)
        out.append('</ol>')
    else:
        out.append('<p class="body-p">' + inline(' '.join(lines)) + '</p>')


lines = open(SRC, encoding='utf-8').read().splitlines()
chapters = []
current = None
for ln in lines:
    if ln.startswith('## '):
        current = {'title': ln[3:].strip(), 'subs': []}
        chapters.append(current)
    elif ln.startswith('### ') and current is not None:
        current['subs'].append(ln[4:].strip())

out = []
out.append('<!DOCTYPE html>')
out.append('<html lang="zh-CN"><head><meta charset="utf-8">')
out.append('<meta name="docx-page-size" content="A4">')
out.append('<title>' + TITLE + '</title>')
out.append('<style>' + CSS + '</style></head><body>')

out.append('<section role="cover">')
out.append('<p class="cover-title">' + TITLE + '</p>')
out.append('<p class="cover-sub">源代码 · 数据库 · 数据结构 · 功能一览 · 改进点</p>')
out.append('<p class="cover-meta">基于《影视荐-变更说明-2026-12-04》及项目源码整理　|　2026-12-04</p>')
out.append('</section>')

out.append('<section role="cover">')
out.append('<nav class="doc-toc" aria-label="文档目录">')
out.append('<p class="toc-title">目录</p>')
out.append('<ol class="toc-list">')
for ci, ch in enumerate(chapters, 1):
    out.append('<li><a href="#section-' + str(ci) + '">' + inline(ch['title']) + '</a>')
    if ch['subs']:
        out.append('<ol>')
        for si, sb in enumerate(ch['subs'], 1):
            out.append('<li><a href="#sub-' + str(ci) + '-' + str(si) + '">' + inline(sb) + '</a></li>')
        out.append('</ol>')
    out.append('</li>')
out.append('</ol></nav></section>')

out.append('<section role="body" data-page-restart="1">')
buf = []
state = {'kind': None}
chapter_no = 0
sub_no = 0
seen_first_h1 = False
for raw in lines + ['']:
    line = raw.rstrip()
    if line.startswith('# ') and not seen_first_h1:
        seen_first_h1 = True
        continue
    if line.startswith('## '):
        flush(buf, out, state); buf = []; state = {'kind': None}
        chapter_no += 1; sub_no = 0
        out.append('<h1 class="chapter" id="section-' + str(chapter_no) + '">' + inline(line[3:].strip()) + '</h1>')
        continue
    if line.startswith('### '):
        flush(buf, out, state); buf = []; state = {'kind': None}
        sub_no += 1
        out.append('<h2 class="subsec" id="sub-' + str(chapter_no) + '-' + str(sub_no) + '">' + inline(line[4:].strip()) + '</h2>')
        continue
    if not line.strip():
        flush(buf, out, state); buf = []; state = {'kind': None}
        continue
    if line.startswith('|'):
        if state['kind'] != 'table':
            flush(buf, out, state); buf = []; state = {'kind': 'table'}
        buf.append(line)
        continue
    if re.match(r'^-\s+', line):
        if state['kind'] != 'ul':
            flush(buf, out, state); buf = []; state = {'kind': 'ul'}
        buf.append(line)
        continue
    if re.match(r'^\d+\.\s+', line):
        if state['kind'] != 'ol':
            flush(buf, out, state); buf = []; state = {'kind': 'ol'}
        buf.append(line)
        continue
    if state['kind'] not in (None, 'p'):
        flush(buf, out, state); buf = []; state = {'kind': 'p'}
    buf.append(line)
    state['kind'] = 'p'

out.append('<p class="body-p">以上为影视荐当前版本的完整交付说明。</p>')
out.append('</section></body></html>')

open(OUT, 'w', encoding='utf-8').write('\n'.join(out))
print(OUT)
