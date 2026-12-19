@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
title Poem Converter - Android
echo ============================================
echo   Poem Converter for ANDROID
echo   Builds one app (PoemConverter.apk). On the phone it turns poem HTML files
echo   + images + names into full poem apps (APK) and Windows readers (EXE) - no building.
echo ============================================
echo Tip: keep this folder at a SHORT path like C:\PoemConverter.
echo.
set "TR=%~dp0"
set "OUTD=%~dp0output"
if not exist "%OUTD%" mkdir "%OUTD%"

call "%TR%tools\env.cmd"
if errorlevel 1 goto :fail

set "CW=%BASE%\work-converter-android"
if exist "%CW%" rmdir /s /q "%CW%"
mkdir "%CW%"
xcopy /E /I /Q /Y "%TR%android-converter" "%CW%" >nul
if errorlevel 1 (
  echo [ERROR] Could not copy the converter project.
  goto :fail
)
set "CA=%CW%\app\src\main\assets"
if not exist "%CA%" mkdir "%CA%"

echo.
echo [1/3] Building the poem reader template ^(once; the first build can take 10-20 minutes^)...
call "%TR%tools\template.cmd" "%TR%" "%CA%\template.apk"
if errorlevel 1 goto :fail
copy /Y "%TR%assets\icon-placeholder.png" "%CA%\icon-placeholder.png" >nul
copy /Y "%TR%assets\icon-fg-placeholder.png" "%CA%\icon-fg-placeholder.png" >nul
copy /Y "%TR%assets\icon-bg-placeholder.png" "%CA%\icon-bg-placeholder.png" >nul

echo.
echo [2/3] Building the Windows reader ^(for the EXE option^)...
call "%TR%tools\reader.cmd" "%TR%" "%CA%\reader.exe"
if errorlevel 1 (
  echo       Continuing without the EXE option.
) else (
  echo       OK
)

echo.
echo [3/3] Building the converter app...
call "%TR%tools\gradle.cmd" "%CW%" "%TR%build-log.txt" "-PKS_FILE=%KSF%"
if errorlevel 1 goto :fail
set "APK=%CW%\app\build\outputs\apk\release\app-release.apk"
if not exist "%APK%" (
  echo [ERROR] The build finished but the APK was not found.
  goto :fail
)
copy /Y "%APK%" "%OUTD%\PoemConverter.apk" >nul
echo.
echo ============================================
echo   Done: %OUTD%\PoemConverter.apk
echo   Install it on your phone. Use "Export key" in the computer converter and
echo   "Import key" on the phone ^(or the other way^) so both sign with the same key.
echo ============================================
explorer /select,"%OUTD%\PoemConverter.apk"
pause
exit /b 0

:fail
echo.
echo Send build-log.txt ^(in this folder^) to Claude if it says the build failed.
pause
exit /b 1
