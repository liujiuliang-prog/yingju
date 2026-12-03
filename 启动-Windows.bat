@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
echo ============================================
echo   影视荐 . 本地评估版
echo ============================================
echo.
where python >nul 2>nul
if errorlevel 1 (
  echo [错误] 未检测到 Python。
  echo 请先安装 Python 3.9+： https://www.python.org/downloads/
  echo 安装时务必勾选 "Add python.exe to PATH"。
  echo.
  pause
  exit /b 1
)
python -c "import fastapi, uvicorn" >nul 2>nul
if errorlevel 1 (
  echo 首次运行，正在安装依赖（约 1 分钟，只需一次）...
  python -m pip install -r yingju-demo\requirements.txt
  if errorlevel 1 ( echo [错误] 依赖安装失败，请检查网络。 & pause & exit /b 1 )
)
echo.
echo 服务地址： http://127.0.0.1:8000
echo 关闭本窗口即停止服务。
echo.
start "" /b cmd /c "timeout /t 4 >nul & start "" http://127.0.0.1:8000/tvbox"
cd yingju-demo
python -m uvicorn server:app --host 127.0.0.1 --port 8000
pause
