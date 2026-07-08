@echo off
cd /d "%~dp0"
echo === Mesh MAX Gateway Build ===
call npm install
if errorlevel 1 exit /b 1
call npm run rebuild:native
if errorlevel 1 exit /b 1
call npm run dist:win
if errorlevel 1 exit /b 1
echo.
echo Done: release\win-unpacked\Mesh MAX Gateway.exe
pause
