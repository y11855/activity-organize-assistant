@echo off
rem One-click start: load images if needed, then bring up containers
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-docker.ps1"
pause
