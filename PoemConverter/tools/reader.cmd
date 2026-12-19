@echo off
rem reader.cmd [tools root] [out exe]   - the Windows poem reader, compiled with the C# compiler that comes with Windows [.NET Framework 4]
set "TR=%~1"
set "ROUT=%~2"
set "FW=%WINDIR%\Microsoft.NET\Framework64\v4.0.30319"
if not exist "%FW%\csc.exe" set "FW=%WINDIR%\Microsoft.NET\Framework\v4.0.30319"
if not exist "%FW%\csc.exe" (
  echo [!] The C# compiler of Windows ^(.NET Framework 4^) was not found - the EXE option will be off.
  exit /b 1
)
set "WPF=%FW%\WPF"
"%FW%\csc.exe" /nologo /target:winexe /platform:anycpu /optimize+ /codepage:65001 /win32icon:"%TR%assets\reader.ico" /r:System.dll /r:System.Core.dll /r:System.Drawing.dll /r:System.Windows.Forms.dll /r:"%WPF%\PresentationCore.dll" /r:"%WPF%\WindowsBase.dll" /r:"%FW%\System.Xaml.dll" /out:"%ROUT%" "%TR%windows\Reader.cs" > "%TR%reader-log.txt" 2>&1
if errorlevel 1 (
  type "%TR%reader-log.txt"
  echo [!] The Windows reader did not compile ^(details in reader-log.txt^) - the EXE option will be off, APKs still work.
  if exist "%ROUT%" del /q "%ROUT%"
  exit /b 1
)
exit /b 0
