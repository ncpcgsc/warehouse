@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 首次安装

echo ========================================
echo   备品备件库存管理系统 - 首次安装
echo ========================================
echo.
echo 此脚本将初始化 MariaDB 数据库并导入系统数据。
echo 仅在首次使用时运行一次！
echo.
pause

set "PROJECT_DIR=%~dp0"
set "JAVA_HOME=%PROJECT_DIR%jre"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
set "DB_PORT=3306"
set "DB_USER=root"
rem v1.8.69 / P1-3：不再内置数据库口令（原先写死弱口令 —— jar 与脚本同包分发，
rem   一旦泄露即等于生产凭证泄露，且「忘记配置」会静默使用弱口令）。
rem   取值顺序：环境变量 DB_PASSWORD -> 安装目录 db.password（单行，仅口令）。
rem   首次安装两者都没有时**交互询问**并写入 db.password（安装本身是交互式的）；
rem   运行期脚本 start/backup/stop/update 一律 fail-closed，绝不阻塞等待输入
rem   （v1.8.62 OPS-01 修好的「计划任务/远程非交互启动」不能被破坏）。
if not defined DB_PASSWORD if exist "%PROJECT_DIR%db.password" for /f "usebackq delims=" %%p in ("%PROJECT_DIR%db.password") do set "DB_PASSWORD=%%p"
if not defined DB_PASSWORD (
    set /p DB_PASSWORD=请输入数据库 root 口令（将写入 db.password 供后续启动使用）: 
    if not defined DB_PASSWORD (
        echo [ERROR] 未提供数据库口令，安装中止
        exit /b 1
    )
    echo !DB_PASSWORD!>"%PROJECT_DIR%db.password"
)
set "DB_PASS=%DB_PASSWORD%"
set "APP_PORT=8081"
set "PATH=%SystemRoot%\System32;%SystemRoot%;%JAVA_HOME%\bin;%MARIADB_DIR%\bin;%PATH%"

echo.
echo [1/5] 初始化 MariaDB 数据目录...
if exist "%MARIADB_DIR%\data\mysql" (
    echo       数据目录已存在，跳过初始化
) else (
    "%MARIADB_DIR%\bin\mariadb-install-db.exe" --datadir="%MARIADB_DIR%\data" --password=%DB_PASS%
    if !ERRORLEVEL! neq 0 (
        echo       [ERROR] 数据目录初始化失败！
        pause
        exit /b 1
    )
    echo       数据目录初始化完成
)

echo [2/5] 启动 MariaDB...
"%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
if !ERRORLEVEL! equ 0 (
    echo       MariaDB 已在运行（端口 %DB_PORT%）
) else (
    start "MariaDB" /MIN "%MARIADB_DIR%\bin\mariadbd.exe" --defaults-file="%MARIADB_DIR%\my.ini" --console
    echo       等待 MariaDB 启动...
    ping -n 6 127.0.0.1 >nul
    set "READY=0"
    for /L %%i in (1,1,20) do (
        if !READY! equ 0 (
            "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
            if !ERRORLEVEL! equ 0 set "READY=1"
        )
    )
    if !READY! equ 1 ( echo       MariaDB 启动成功 ) else ( echo       [ERROR] MariaDB 启动失败 && pause && exit /b 1 )
)

echo [3/5] 创建数据库...
"%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "CREATE DATABASE IF NOT EXISTS warehouse DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;" 2>nul
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 数据库创建失败！
    pause
    exit /b 1
)
echo       数据库 warehouse 创建成功

echo [4/5] 导入初始化数据...
set "DATA_EXISTS=0"
"%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='warehouse' AND table_name='bus_goods';" 2>nul | findstr "1" >nul
if !ERRORLEVEL! equ 0 (
    set "DATA_EXISTS=1"
)
if !DATA_EXISTS! equ 1 (
    echo       [保护] 检测到数据库已有业务数据，跳过 warehouse.sql 导入（避免覆盖现有数据）
    echo       [提示] 如需重新初始化，请先手动清空数据库或删除 MariaDB 数据目录
) else (
    if exist "%PROJECT_DIR%warehouse.sql" (
        "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% warehouse < "%PROJECT_DIR%warehouse.sql" 2>nul
        if !ERRORLEVEL! neq 0 (
            echo       [WARN] SQL 导入可能有警告，请检查
        ) else (
            echo       基础数据导入完成
        )
    ) else (
        echo       [WARN] warehouse.sql 未找到，跳过数据导入
    )
)

echo       导入数据库迁移脚本（新增字段/表/索引）...
if exist "%PROJECT_DIR%mysql\init_migrations.sql" (
    "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% warehouse < "%PROJECT_DIR%mysql\init_migrations.sql" 2>nul
    if !ERRORLEVEL! neq 0 (
        echo       [WARN] 迁移脚本执行有警告（可能已存在），请检查
    ) else (
        echo       迁移脚本执行完成
    )
)

echo [5/5] 设置完成！
echo.
echo       创建上传目录...
mkdir "%PROJECT_DIR%upload" 2>nul
echo       上传目录: %PROJECT_DIR%upload
echo.
echo ========================================
echo   安装成功！
echo.
echo   数据库: localhost:%DB_PORT%/warehouse
echo   用户: %DB_USER% / %DB_PASS%
echo   应用端口: %APP_PORT%
echo.
echo   请运行 start.bat 启动系统
echo ========================================
echo.
pause
endlocal
