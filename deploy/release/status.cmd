@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0deploy.ps1" status
if errorlevel 1 (pause & exit /b 1)
