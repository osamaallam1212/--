@echo off
rem gradle.cmd [project dir] [log file] [extra gradle args...]   - assembleRelease, tries twice [network hiccups]
set "GW=%~1"
set "GLOG=%~2"
set "GX=%~3"
> "%GW%\local.properties" echo sdk.dir=%SDKF%
set "GARGS=-Dorg.gradle.internal.http.connectionTimeout=180000 -Dorg.gradle.internal.http.socketTimeout=180000 -Dorg.gradle.internal.repository.max.retries=8 -Dorg.gradle.internal.repository.initial.backoff=2000"
> "%GW%\run.cmd" echo @call "%GRADLE%\bin\gradle.bat" -p "%GW%" :app:assembleRelease "%GX%" %GARGS% --console=plain
set "GTRY=1"
:again
"%PS%" -NoProfile -ExecutionPolicy Bypass -Command "Set-Location -LiteralPath $env:GW; cmd /c run.cmd 2>&1 | Tee-Object -FilePath $env:GLOG; exit $LASTEXITCODE"
if not errorlevel 1 exit /b 0
if "%GTRY%"=="1" (
  set "GTRY=2"
  echo.
  echo The build failed once. Network problems are often temporary - trying again automatically...
  echo.
  goto :again
)
echo.
echo ============================================
echo [ERROR] The build failed. The important part:
echo ============================================
"%PS%" -NoProfile -Command "$t = Get-Content -LiteralPath $env:GLOG; $hits = $t | Select-String -Pattern 'What went wrong' -Context 0,12; if ($hits) { $hits | Select-Object -First 3 | ForEach-Object { $_.Context.PostContext } } else { $t | Select-Object -Last 40 }"
exit /b 1
