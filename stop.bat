@echo off
title 备品备件库存管理系统 - 停止

echo ========================================
echo   备品备件库存管理系统 - 一键停止
echo ========================================
echo.

set "APP_PORT=8081"

echo [1/3] 执行退出时数据库备份（保留最近7份）...
call "%~dp0backup-on-exit.bat"
echo       退出备份完成

echo [2/3] 停止应用服务...
for /f "tokens=5" %%a in ('netstat -aon ^| findstr ":%APP_PORT% " ^| findstr "LISTENING" 2^>nul') do (
    taskkill /PID %%a /F >nul 2>&1
)
taskkill /F /IM "javaw.exe" >nul 2>&1
taskkill /F /IM "java.exe" >nul 2>&1
echo       应用服务已停止

echo [3/3] 停止 MariaDB 数据库...
set "MARIADB_DIR=%~dp0mariadb"
if exist "%MARIADB_DIR%\bin\mariadb.exe" (
    "%MARIADB_DIR%\bin\mariadb.exe" -u root -p123456 -e "SHUTDOWN;" >nul 2>&1
)
taskkill /F /IM "mariadbd.exe" >nul 2>&1
echo       MariaDB 已停止

echo.
echo 所有服务已停止！
echo.
pause
