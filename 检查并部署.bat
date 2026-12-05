@echo off
cd /d "%~dp0lab-assistant"
powershell.exe -NoExit -ExecutionPolicy Bypass -File "%~dp0lab-assistant\deploy\check-and-deploy.ps1"
