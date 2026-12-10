#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""本地验证服务器：静态文件 + /api 代理到线上 Worker（仅用于无头浏览器实测）。"""
import http.server
import os
import re
import requests

ROOT = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))),
                    "yingju-demo", "static")
UP = "https://api.truegrid.cc.cd"


class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=ROOT, **kw)

    def _proxy(self):
        url = UP + self.path[len("/api"):]
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else None
        headers = {"Content-Type": self.headers.get("Content-Type", "application/json"),
                   "User-Agent": "Mozilla/5.0"}
        try:
            r = requests.request(self.command, url, data=body, headers=headers, timeout=60)
            self.send_response(r.status_code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Access-Control-Allow-Origin", "*")
            self.end_headers()
            self.wfile.write(r.content)
        except Exception as e:
            self.send_response(502)
            self.end_headers()
            self.wfile.write(str(e).encode())

    def do_GET(self):
        if self.path.startswith("/api/"):
            self._proxy()
        elif self.path.split("?")[0] in ("/", "/index.html", "/webapp.html"):
            data = open(os.path.join(ROOT, "webapp.html"), "rb").read()
            # v1.3：兼容两种 API 定义格式（带/不带空格，单/双引号），统一改为本地 /api 代理
            data = re.sub(rb'const API\s*=\s*window\.YJ_API_BASE\s*\|\|\s*[\'"]{2};',
                          b'const API="/api";', data)
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.end_headers()
            self.wfile.write(data)
        else:
            super().do_GET()

    def do_POST(self):
        if self.path.startswith("/api/"):
            self._proxy()
        else:
            self.send_error(405)

    def log_message(self, *a):
        pass


http.server.ThreadingHTTPServer(("127.0.0.1", 8900), Handler).serve_forever()
