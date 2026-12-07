@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 数据库自动备份

rem ========================================
rem  每日自动备份脚本
rem  - 使用 mariadb-dump 导出 warehouse 数据库
rem  - 保存到 backup/ 目录，文件名含日期
rem  - 自动删除 7 天前的旧备份
rem  - 配合 install_backup_task.bat 注册定时任务
rem ========================================

set "PROJECT_DIR=%~dp0"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
set "DB_USER=root"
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
set "DB_NAME=warehouse"
set "BACKUP_DIR=%PROJECT_DIR%backup"
set "DUMP_EXE=%MARIADB_DIR%\bin\mariadb-dump.exe"
set "MYSQL_EXE=%MARIADB_DIR%\bin\mariadb.exe"
set "PATH=%MARIADB_DIR%\bin;%PATH%"
set "KEEP_DAYS=7"

rem 日期格式 YYYYMMDD
for /f "tokens=2 delims==" %%a in ('wmic os get localdatetime /value 2^>nul ^| find "="') do set "DT=%%a"
set "TODAY=%DT:~0,4%%DT:~4,2%%DT:~6,2%"
set "BACKUP_FILE=%BACKUP_DIR%\warehouse_%TODAY%.sql"

rem 确保备份目录存在
if not exist "%BACKUP_DIR%" mkdir "%BACKUP_DIR%"

rem 检查 MariaDB 是否在运行，未运行则启动
tasklist /FI "IMAGENAME eq mariadbd.exe" 2>nul | find /I "mariadbd" >nul
if !ERRORLEVEL! neq 0 (
    start "MariaDB" /MIN "%MARIADB_DIR%\bin\mariadbd.exe" --defaults-file="%MARIADB_DIR%\my.ini" --console
    ping -n 6 127.0.0.1 >nul
    set "READY=0"
    for /L %%i in (1,1,15) do (
        if !READY! equ 0 (
            "%MYSQL_EXE%" -u %DB_USER% -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
            if !ERRORLEVEL! equ 0 set "READY=1"
        )
    )
    if !READY! equ 0 (
        echo [%date% %time%] MariaDB 启动失败，备份中止 >> "%BACKUP_DIR%\backup.log"
        exit /b 1
    )
)

rem 执行备份
echo [%date% %time%] 开始备份 %DB_NAME% 数据库... >> "%BACKUP_DIR%\backup.log"
"%DUMP_EXE%" -u %DB_USER% -p%DB_PASS% --single-transaction --routines --triggers --events %DB_NAME% > "%BACKUP_FILE%" 2>> "%BACKUP_DIR%\backup.log"

if !ERRORLEVEL! equ 0 (
    for %%F in ("%BACKUP_FILE%") do set "FILESIZE=%%~zF"
    set /a "FILESIZE_MB=!FILESIZE! / 1048576"
    echo [%date% %time%] 备份成功: warehouse_%TODAY%.sql ^(!FILESIZE_MB! MB^) >> "%BACKUP_DIR%\backup.log"
) else (
    echo [%date% %time%] [ERROR] 备份失败！请检查 MariaDB 是否正常运行 >> "%BACKUP_DIR%\backup.log"
    if exist "%BACKUP_FILE%" del "%BACKUP_FILE%"
    exit /b 1
)

rem 清理超过 KEEP_DAYS 天的旧备份
set "CLEANED=0"
forfiles /p "%BACKUP_DIR%" /m "warehouse_*.sql" /d -%KEEP_DAYS% /c "cmd /c del @path && echo [%date% %time%] 已清理旧备份: @file >> \"%BACKUP_DIR%\backup.log\"" 2>nul

rem 统计当前备份数量
set "BACKUP_COUNT=0"
for %%f in ("%BACKUP_DIR%\warehouse_*.sql") do set /a "BACKUP_COUNT+=1"
echo [%date% %time%] 当前保留备份数: !BACKUP_COUNT! >> "%BACKUP_DIR%\backup.log"

rem ========================================
rem  库存流水账归档（v1.4.8 新增）
rem  - 把超过保留期的 bus_stock_flow 搬入 bus_stock_flow_archive，控制主表体积
rem  - 安全护栏写在 SQL 内部：绝不归档「未完结盘点单」窗口内的流水
rem    （否则该单审核时期间变动聚合会算少，差额不可逆地记错）
rem  - 归档失败只记 WARN，不影响已完成的数据库备份
rem ========================================
if exist "%PROJECT_DIR%mysql\archive_stock_flow.sql" (
    echo [%date% %time%] 开始归档库存流水账... >> "%BACKUP_DIR%\backup.log"
    "%MYSQL_EXE%" -u %DB_USER% -p%DB_PASS% %DB_NAME% < "%PROJECT_DIR%mysql\archive_stock_flow.sql" >> "%BACKUP_DIR%\backup.log" 2>&1
    if !ERRORLEVEL! equ 0 (
        echo [%date% %time%] 流水账归档完成 >> "%BACKUP_DIR%\backup.log"
    ) else (
        echo [%date% %time%] [WARN] 流水账归档失败（备份本身已成功），详见上方输出 >> "%BACKUP_DIR%\backup.log"
    )
) else (
    echo [%date% %time%] [WARN] 未找到 mysql\archive_stock_flow.sql，跳过流水账归档 >> "%BACKUP_DIR%\backup.log"
)

echo. >> "%BACKUP_DIR%\backup.log"

endlocal
