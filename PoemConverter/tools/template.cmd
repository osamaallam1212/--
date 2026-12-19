@echo off
rem template.cmd [tools root] [out apk]   - builds the poem reader template ONCE [unsigned; the converters fill it per poem]
set "TR=%~1"
set "TOUT=%~2"
set "TW=%BASE%\work-converter-template"
if exist "%TW%" rmdir /s /q "%TW%"
mkdir "%TW%"
xcopy /E /I /Q /Y "%TR%template" "%TW%" >nul
if errorlevel 1 (
  echo [ERROR] Could not copy the reader template.
  exit /b 1
)
call "%TR%tools\gradle.cmd" "%TW%" "%TR%build-log.txt" "-PAPP_ID=com.poemapp.template"
if errorlevel 1 exit /b 1
set "TAPK=%TW%\app\build\outputs\apk\release\app-release-unsigned.apk"
if not exist "%TAPK%" set "TAPK=%TW%\app\build\outputs\apk\release\app-release.apk"
if not exist "%TAPK%" (
  echo [ERROR] The template was built but its APK was not found.
  exit /b 1
)
copy /Y "%TAPK%" "%TOUT%" >nul
exit /b 0
