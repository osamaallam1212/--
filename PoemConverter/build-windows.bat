@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
title Poem Converter - Windows
echo ============================================
echo   Poem Converter for WINDOWS
echo   Builds PoemConverter.exe. It turns poem HTML files + images + names
echo   into full poem apps (APK) and native Windows readers (EXE) - no building.
echo ============================================
echo Tip: keep this folder at a SHORT path like C:\PoemConverter.
echo.
set "TR=%~dp0"
set "OUTD=%~dp0output"
if not exist "%OUTD%" mkdir "%OUTD%"

call "%TR%tools\env.cmd"
if errorlevel 1 goto :fail

set "WW=%BASE%\work-converter-windows"
if exist "%WW%" rmdir /s /q "%WW%"
mkdir "%WW%\in"
mkdir "%WW%\classes"

echo.
echo [1/4] Building the poem reader template ^(once; the first build can take 10-20 minutes^)...
call "%TR%tools\template.cmd" "%TR%" "%WW%\in\template.apk"
if errorlevel 1 goto :fail
copy /Y "%TR%assets\icon-placeholder.png" "%WW%\in\icon-placeholder.png" >nul
copy /Y "%TR%assets\icon-fg-placeholder.png" "%WW%\in\icon-fg-placeholder.png" >nul
copy /Y "%TR%assets\icon-bg-placeholder.png" "%WW%\in\icon-bg-placeholder.png" >nul

echo.
echo [2/4] Building the Windows reader ^(for the EXE option^)...
call "%TR%tools\reader.cmd" "%TR%" "%WW%\in\reader.exe"
if errorlevel 1 (
  echo       Continuing without the EXE option.
) else (
  echo       OK
)

echo.
echo [3/4] Compiling the converter...
"%JAVA_HOME%\bin\javac.exe" -encoding UTF-8 --release 21 -d "%WW%\classes" -sourcepath "%TR%android-converter\app\src\main\java;%TR%windows\src" "%TR%windows\src\poem\desktop\ConverterApp.java" > "%TR%build-log.txt" 2>&1
if errorlevel 1 (
  type "%TR%build-log.txt"
  echo [ERROR] The converter did not compile.
  goto :fail
)
> "%WW%\manifest.txt" echo Main-Class: poem.desktop.ConverterApp
"%JAVA_HOME%\bin\jar.exe" --create --file "%WW%\in\converter.jar" --manifest "%WW%\manifest.txt" -C "%WW%\classes" .
if errorlevel 1 (
  echo [ERROR] Could not package the converter.
  goto :fail
)

echo.
echo [4/4] Making PoemConverter.exe ^(a normal Windows program with its own Java inside^)...
set "OUTW=%OUTD%\PoemConverter-Windows"
if exist "%OUTW%\PoemConverter" rmdir /s /q "%OUTW%\PoemConverter"
if not exist "%OUTW%" mkdir "%OUTW%"
"%JAVA_HOME%\bin\jpackage.exe" --type app-image --name PoemConverter --input "%WW%\in" --main-jar converter.jar --main-class poem.desktop.ConverterApp --icon "%TR%assets\reader.ico" --dest "%OUTW%" --add-modules java.base,java.desktop --java-options "-Dfile.encoding=UTF-8" --java-options "-Dsun.jnu.encoding=UTF-8" >> "%TR%build-log.txt" 2>&1
if errorlevel 1 (
  type "%TR%build-log.txt"
  echo [ERROR] Could not make the program.
  goto :fail
)
if not exist "%OUTW%\PoemConverter\PoemConverter.exe" (
  echo [ERROR] PoemConverter.exe was not made.
  goto :fail
)
echo.
echo ============================================
echo   Done: %OUTW%\PoemConverter\PoemConverter.exe
echo   Keep the whole PoemConverter folder together ^(you can make a desktop shortcut to the exe^).
echo ============================================
explorer "%OUTW%\PoemConverter"
pause
exit /b 0

:fail
echo.
echo Send build-log.txt ^(in this folder^) to Claude if it says the build failed.
pause
exit /b 1
