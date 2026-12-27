@echo off
chcp 65001 >nul
cd /d "%~dp0"
if not exist "dist\PageLabV4.jar" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "build.ps1"
)
java -jar "dist\PageLabV4.jar"
