@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"
where py >nul 2>&1
if %errorlevel% equ 0 (
  set "PYTHON=py -3"
) else (
  where python >nul 2>&1 || (echo Install Python 3.11+ first. & pause & exit /b 1)
  set "PYTHON=python"
)
if not exist .venv (
  %PYTHON% -m venv .venv || (echo Could not create virtual environment & pause & exit /b 1)
)
if not exist .env (
  for /f "delims=" %%K in ('".venv\Scripts\python.exe" -c "import secrets; print(secrets.token_urlsafe(32))"') do set "KEY=%%K"
  >.env echo ELLESON_API_KEY=!KEY!
)
".venv\Scripts\python.exe" -m pip install --disable-pip-version-check -r requirements.txt || (pause & exit /b 1)
echo.
echo === YOUR SERVER API KEY (keep private) ===
type .env
echo.
echo Start on local network: http://YOUR-PC-IP:8000
echo Requires FFmpeg on PATH. Press Ctrl+C to shut down.
".venv\Scripts\python.exe" -m uvicorn main:app --host 0.0.0.0 --port 8000
pause
