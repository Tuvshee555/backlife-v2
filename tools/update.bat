@echo off
rem Updates BackLife Feed on the phone. Double-click with the phone plugged in.
rem You must be signed in to GitHub in your browser (the project is private).
cd /d "%USERPROFILE%\Downloads"

if not exist platform-tools\adb.exe (
  echo Getting the install tool...
  curl -L -o pt.zip https://dl.google.com/android/repository/platform-tools-latest-windows.zip
  tar -xf pt.zip
)

del /q BackLifeFeed*.apk 2>nul
echo Downloading the newest BackLife Feed in your browser...
start "" https://github.com/Tuvshee555/backlife-v2/releases/download/latest/BackLifeFeed.apk

:wait
timeout /t 2 /nobreak >nul
if not exist BackLifeFeed.apk goto wait
timeout /t 2 /nobreak >nul

echo Installing on the phone (tap Allow / Install on the phone if it asks)...
platform-tools\adb install -r BackLifeFeed.apk
if errorlevel 1 (
  echo.
  echo That did not work. Trying once more in 5 seconds...
  timeout /t 5 /nobreak >nul
  platform-tools\adb install -r BackLifeFeed.apk
)

echo.
echo Giving the app its permission (harmless if it already has it)...
platform-tools\adb shell pm grant com.backlife.feed android.permission.WRITE_SECURE_SETTINGS

echo.
platform-tools\adb shell dumpsys package com.backlife.feed | findstr versionName
echo.
echo Done. If you see "Success" and a version number above, it worked.
echo If you see an error, take a photo of this window and send it.
pause
