@echo off
rem Shared: finds [or downloads once] Java 21, the Android SDK and Gradle. Called by build-android.bat and build-windows.bat.
set "PS=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
set "GRADLE_OPTS=-Duser.language=en -Duser.country=US -Dfile.encoding=UTF-8"
set "BASE=%LOCALAPPDATA%\HtmlToApk"
if not exist "%BASE%" mkdir "%BASE%"
echo [*] Looking for Java 21...
set "JDK="
if exist "%LOCALAPPDATA%\Sajel\jdk21\bin\java.exe" set "JDK=%LOCALAPPDATA%\Sajel\jdk21"
if not defined JDK if exist "%BASE%\jdk21\bin\java.exe" set "JDK=%BASE%\jdk21"
if not defined JDK goto :getjdk
goto :havejdk

:getjdk
echo Java 21 not found. Downloading a private copy (about 190 MB, one time only)...
"%PS%" -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $d=Join-Path $env:LOCALAPPDATA 'HtmlToApk'; New-Item -ItemType Directory -Force $d | Out-Null; $z=Join-Path $d 'jdk21.zip'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing 'https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jdk/hotspot/normal/eclipse' -OutFile $z; $t=Join-Path $d 'jdk-tmp'; if (Test-Path $t) { Remove-Item -Recurse -Force $t }; Expand-Archive -Force $z $t; $inner=(Get-ChildItem $t -Directory | Select-Object -First 1).FullName; $j=Join-Path $d 'jdk21'; if (Test-Path $j) { Remove-Item -Recurse -Force $j }; Move-Item $inner $j; Remove-Item -Recurse -Force $t; Remove-Item $z"
if errorlevel 1 (
  echo [ERROR] Could not download Java 21. Check your internet connection and try again.
  exit /b 1
)
set "JDK=%BASE%\jdk21"

:havejdk
set "JAVA_HOME=%JDK%"
set "PATH=%JAVA_HOME%\bin;%PATH%"
echo Using Java at %JAVA_HOME%

echo.
echo [*] Looking for the Android SDK...
set "SDK="
if defined ANDROID_HOME if exist "%ANDROID_HOME%\platforms" set "SDK=%ANDROID_HOME%"
if not defined SDK if defined ANDROID_SDK_ROOT if exist "%ANDROID_SDK_ROOT%\platforms" set "SDK=%ANDROID_SDK_ROOT%"
if not defined SDK if exist "%LOCALAPPDATA%\Android\Sdk\platforms" set "SDK=%LOCALAPPDATA%\Android\Sdk"
if not defined SDK (
  echo [ERROR] Android SDK not found. Install Android Studio once ^(it installs the SDK^), then run this again.
  exit /b 1
)
set "ANDROID_HOME=%SDK%"
set "ANDROID_SDK_ROOT=%SDK%"
echo Using SDK at %SDK%
if not exist "%SDK%\licenses" mkdir "%SDK%\licenses"
>> "%SDK%\licenses\android-sdk-license" echo.
>> "%SDK%\licenses\android-sdk-license" echo 24333f8a63b6825ea9c5514f83c2829b004d1fee
>> "%SDK%\licenses\android-sdk-license" echo 8933bad161af4178b1185d1a37fbf41ea5269c55
>> "%SDK%\licenses\android-sdk-license" echo d56f5187479451eabf01fb78af6dfcb131a6481e
>> "%SDK%\licenses\android-sdk-license" echo 84831b9409646a918e30573bab4c9c91346d8abd
>> "%SDK%\licenses\android-sdk-preview-license" echo.
>> "%SDK%\licenses\android-sdk-preview-license" echo 84831b9409646a918e30573bab4c9c91346d8abd
set "SDKM="
if exist "%SDK%\cmdline-tools\latest\bin\sdkmanager.bat" set "SDKM=%SDK%\cmdline-tools\latest\bin\sdkmanager.bat"
if defined SDKM (
  echo Accepting Android SDK licenses...
  (for /l %%i in (1,1,40) do @echo y) | call "%SDKM%" --licenses >nul 2>nul
)

echo.
echo [*] Looking for Gradle...
set "GRADLE=%BASE%\gradle-8.10.2"
if exist "%GRADLE%\bin\gradle.bat" goto :havegradle
echo Downloading Gradle 8.10.2 (about 130 MB, one time only)...
"%PS%" -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $d=Join-Path $env:LOCALAPPDATA 'HtmlToApk'; New-Item -ItemType Directory -Force $d | Out-Null; $z=Join-Path $d 'gradle.zip'; [Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12; Invoke-WebRequest -UseBasicParsing 'https://services.gradle.org/distributions/gradle-8.10.2-bin.zip' -OutFile $z; Expand-Archive -Force $z $d; Remove-Item $z"
if errorlevel 1 (
  echo [ERROR] Could not download Gradle. Check your internet connection and try again.
  exit /b 1
)
:havegradle
echo Using Gradle at %GRADLE%

rem one signing key for the converter app [the poems get the converter's own shared key]
set "KS=%BASE%\release.jks"
if not exist "%KS%" (
  "%JAVA_HOME%\bin\keytool.exe" -genkeypair -keystore "%KS%" -alias htmlapk -storepass htmlapk -keypass htmlapk -keyalg RSA -keysize 2048 -validity 36500 -dname "CN=HtmlToApk" >nul 2>nul
  if errorlevel 1 (
    echo [ERROR] Could not create the signing key.
    exit /b 1
  )
)
set "KSF=%KS:\=/%"
set "SDKF=%SDK:\=/%"
exit /b 0
