@echo off
REM 排班考勤管理系统 - Windows 本地一键启动（双击即跑）
REM 默认 H2 演示模式（不用装 MySQL）；MySQL 模式：start-local.bat mysql
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-local.ps1" %*
