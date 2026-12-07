@echo off
title 备品备件库存管理系统 - 停止

echo ========================================
echo   备品备件库存管理系统 - 一键停止
echo ========================================
echo.

set "APP_PORT=8081"
set "PROJECT_DIR=%~dp0"

rem v1.8.69 / P1-3：不再内置数据库口令（原先写死弱口令 —— jar 与脚本同包分发，
rem   一旦泄露即等于生产凭证泄露，且「忘记配置」会静默使用弱口令）。
rem   取值顺序：环境变量 DB_PASSWORD -> 安装目录 db.password（单行，仅口令）。
rem   两者都没有 -> 直接失败退出（fail-closed），不再回落到任何默认口令。
if not defined DB_PASSWORD if exist "%PROJECT_DIR%db.password" for /f "usebackq delims=" %%p in ("%PROJECT_DIR%db.password") do set "DB_PASSWORD=%%p"
if not defined DB_PASSWORD (
    echo [ERROR] 未找到数据库口令：请设置环境变量 DB_PASSWORD，或在安装目录创建 db.password 文件（单行，仅口令）
    exit /b 1
)
set "DB_PASS=%DB_PASSWORD%"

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
    "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SHUTDOWN;" >nul 2>&1
)
taskkill /F /IM "mariadbd.exe" >nul 2>&1
echo       MariaDB 已停止

echo.
echo 所有服务已停止！
echo.
pause
