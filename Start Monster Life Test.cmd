@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\run-native-host.ps1" -Stage game -LibraryProfile renderer-bounds -Interactive -LocalRanchFriend -LocalShare -WelcomeLetter
if errorlevel 1 (
  echo The launcher stopped. See the error and session path above. You can close this console.
  pause
)
