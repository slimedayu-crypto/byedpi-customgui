@echo off
setlocal
pushd "%~dp0" || exit /b 1
title ByeByeDPI Test
echo Tests install two separate test packages on one USB Android device.
echo They use loopback only. No VPN, no settings changes in ByeByeDPI.
echo.
if not exist "ByeByeDPI-Test.apk" goto missing
if not exist "ProxyChecks.apk" goto missing
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if exist "%ADB%" goto device
set "ADB=%CD%\platform-tools\adb.exe"
if exist "%ADB%" goto device
for %%A in (adb.exe) do if not "%%~$PATH:A"=="" set "ADB=%%~$PATH:A"
if exist "%ADB%" goto device
choice /M "ADB missing. Download Android Platform Tools from Google into this folder"
if errorlevel 2 goto failed
powershell.exe -NoProfile -Command "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; $zip='platform-tools_r37.0.4-win.zip'; Invoke-WebRequest -UseBasicParsing -Uri ('https://dl.google.com/android/repository/'+$zip) -OutFile $zip; if ((Get-FileHash -Algorithm SHA256 -LiteralPath $zip).Hash -ne '03970b47fa3fa4115287c1ed1a47226bbee4d7af467abf42b31ddcdbac02722a') {throw 'Platform Tools checksum mismatch'}; Expand-Archive -LiteralPath $zip -DestinationPath . -Force"
if errorlevel 1 goto failed
:device
echo Unlock the phone and accept USB debugging from this PC.
"%ADB%" -d get-state | findstr /X /C:"device" >nul
if errorlevel 1 goto offline
echo Installing ByeByeDPI Test and the loopback checks...
"%ADB%" -d install -r "ByeByeDPI-Test.apk" || goto failed
"%ADB%" -d install -r "ProxyChecks.apk" || goto failed
echo Testing the native proxy on the phone...
"%ADB%" -d shell am instrument -w io.github.romanvht.byedpi.trial.test/androidx.test.runner.AndroidJUnitRunner > "result.txt" 2>&1
type "result.txt"
findstr /C:"OK (2 tests)" "result.txt" >nul || goto failed
echo PASS. Test report saved in result.txt.
pause
popd
exit /b 0
:offline
echo No single authorized USB phone. Enable USB debugging, reconnect and allow the prompt.
echo If necessary install the manufacturer's USB driver. Run this file again.
goto failed
:missing
echo Extract the entire ZIP before running this file.
:failed
echo Check did not complete. No app has been uninstalled.
pause
popd
exit /b 1
