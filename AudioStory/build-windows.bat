@echo off
setlocal
cd /d "%~dp0"
title Audio Story - build Windows installer

echo ============================================
echo   Audio Story Generator - building the Windows installer
echo ============================================
echo.

where node >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Node.js is not installed.
  echo Install Node.js 22 LTS from https://nodejs.org then run this file again.
  pause
  exit /b 1
)

where pnpm >nul 2>nul
if errorlevel 1 (
  echo [1/3] Installing pnpm...
  call npm install -g pnpm@9.12.0
  if errorlevel 1 (
    echo [ERROR] Could not install pnpm. Try running this file as Administrator.
    pause
    exit /b 1
  )
) else (
  echo [1/3] pnpm found.
)

echo.
echo [2/3] Installing desktop dependencies (first time takes a few minutes)...
cd desktop
rem desktop is NOT part of any workspace, so it is installed on its own.
if exist pnpm-workspace.yaml del /q pnpm-workspace.yaml
call pnpm install --ignore-workspace --no-frozen-lockfile
if errorlevel 1 (
  echo [ERROR] Desktop dependency install failed. Check your internet and try again.
  pause
  exit /b 1
)

echo.
echo [3/3] Building the installer (copies the web UI, downloads the whisper.cpp engine, packages with Electron)...
set CSC_IDENTITY_AUTO_DISCOVERY=false
call pnpm run build:win > "..\build-windows-log.txt" 2>&1
set "RC=%errorlevel%"
type "..\build-windows-log.txt"
if not "%RC%"=="0" (
  echo.
  echo [ERROR] Build failed. The full log is in build-windows-log.txt in this folder - send it to Claude.
  echo - If the message mentions "symbolic link": right-click this file and choose "Run as administrator",
  echo   or enable Developer Mode in Windows Settings, then run it again.
  echo - If it mentions a file being used by another process: close antivirus scanning for this folder and retry.
  cd ..
  pause
  exit /b 1
)

cd ..
echo.
echo ============================================
echo   Done. Opening the output folder...
echo   Installer: artifacts\windows\AudioStory-Setup-1.0.0-x64.exe
echo ============================================
if exist "artifacts\windows" start "" "artifacts\windows"
pause
endlocal
