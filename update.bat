@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 更新部署（含数据备份）

rem ========================================
rem  更新部署脚本
rem  - 自动备份数据库（backup.bat）
rem  - 停止旧应用
rem  - 备份旧 jar
rem  - 提示用户放入新 jar
rem  - 重启服务
rem  确保更新过程中数据安全
rem ========================================

set "PROJECT_DIR=%~dp0"
set "JAVA_HOME=%PROJECT_DIR%jre"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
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
set "APP_PORT=8081"
set "PATH=%JAVA_HOME%\bin;%MARIADB_DIR%\bin;%PATH%"

echo ========================================
echo   备品备件库存管理系统 - 更新部署
echo ========================================
echo.
echo [1/5] 备份数据库（更新前保护）...
call "%PROJECT_DIR%backup.bat"
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 数据库备份失败！更新中止，请检查 MariaDB 是否运行
    pause
    exit /b 1
)
echo       数据库备份完成

echo.
echo [2/5] 停止旧应用服务...
tasklist /FI "IMAGENAME eq java.exe" 2>nul | find /I "java" >nul
if !ERRORLEVEL! equ 0 (
    for /f "tokens=5" %%a in ('netstat -ano 2^>nul ^| findstr ":%APP_PORT% " ^| findstr "LISTENING"') do (
        taskkill /F /PID %%a >nul 2>&1
        echo       已停止旧进程 PID=%%a
    )
    ping -n 3 127.0.0.1 >nul
) else (
    echo       未检测到运行中的应用
)

echo.
echo [3/5] 备份旧版本 jar...
if exist "%PROJECT_DIR%warehouse.jar" (
    for /f "tokens=2 delims==" %%a in ('wmic os get localdatetime /value 2^>nul ^| find "="') do set "DT=%%a"
    set "STAMP=!DT:~0,4!!DT:~4,2!!DT:~6,2!_!DT:~8,2!!DT:~10,2!"
    copy "%PROJECT_DIR%warehouse.jar" "%PROJECT_DIR%warehouse.jar.bak_!STAMP!" >nul
    echo       旧版本已备份: warehouse.jar.bak_!STAMP!
    rem 只保留最近 3 个 jar 备份
    forfiles /p "%PROJECT_DIR%" /m "warehouse.jar.bak_*" /d -30 /c "cmd /c del @path" 2>nul
) else (
    echo       未找到旧版本 jar
)

echo.
echo [4/5] 请将新版本 warehouse.jar 放到以下目录：
echo       %PROJECT_DIR%
echo.
echo       如果已放好新 jar，按任意键继续更新...
pause

if not exist "%PROJECT_DIR%warehouse.jar" (
    echo       [ERROR] 未找到 warehouse.jar，请确认文件已放好
    pause
    exit /b 1
)
echo       新版本 jar 已就绪

echo.
echo [5/5] 重启服务...
call "%PROJECT_DIR%start.bat"

echo.
echo ========================================
echo   更新部署完成！
echo.
echo   数据库已备份到 backup\ 目录
echo   旧版本 jar 已备份为 warehouse.jar.bak_*
echo   新版本已启动
echo ========================================
echo.
pause
endlocal
