#!/bin/bash
cd "$(dirname "$0")" || exit 1
echo "============================================"
echo "  影视荐 · 本地评估版"
echo "============================================"
if ! command -v python3 >/dev/null 2>&1; then
  echo "[错误] 未检测到 python3，请先安装 Python 3.9+"; exit 1
fi
if ! python3 -c "import fastapi, uvicorn" >/dev/null 2>&1; then
  echo "首次运行，正在安装依赖（约 1 分钟）..."
  python3 -m pip install -r yingju-demo/requirements.txt || { echo "[错误] 依赖安装失败"; exit 1; }
fi
echo ""
echo "服务地址： http://127.0.0.1:8000"
echo "按 Ctrl+C 停止服务"
echo ""
( sleep 4; if command -v open >/dev/null 2>&1; then open "http://127.0.0.1:8000/tvbox";
  elif command -v xdg-open >/dev/null 2>&1; then xdg-open "http://127.0.0.1:8000/tvbox"; fi ) &
cd yingju-demo
exec python3 -m uvicorn server:app --host 127.0.0.1 --port 8000
