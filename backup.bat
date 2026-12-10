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
rem v1.8.77 修复：原实现用 `wmic os get localdatetime` 取时间。WMIC 已在新版 Windows
rem   移除（Windows 11 24H2 起不再随系统提供），命令静默失败 -> DT 为空 ->
rem   `%DT:~0,4%` 子串展开失效 -> 文件名被转义成字面量
rem   `warehouse_~0,4%DT:~4,2%DT:~6,2%.sql`，备份文件实际从未正常落盘。
rem 现改为：优先用 PowerShell 取格式化日期；PowerShell 不可用时回退 wmic；
rem   两者都拿不到就直接失败退出（fail-closed），绝不生成畸形文件名。
set "TODAY="
for /f "delims=" %%a in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd" 2^>nul') do set "TODAY=%%a"
if not defined TODAY (
    set "DT="
    for /f "tokens=2 delims==" %%a in ('wmic os get localdatetime /value 2^>nul ^| find "="') do set "DT=%%a"
    if defined DT set "TODAY=!DT:~0,4!!DT:~4,2!!DT:~6,2!"
)
if not defined TODAY (
    echo [%date% %time%] [ERROR] 无法获取当前日期（工具均不可用），备份中止 >> "%BACKUP_DIR%\backup.log"
    exit /b 1
)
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
rem v1.8.77：改用 --result-file 让 mariadb-dump 自己写文件，不再用 stdout 重定向。
rem   理由与 jar 侧一致：stdout 重定向依赖父进程继承的输出句柄，在部分启动链下
rem   子进程首次 write 即失败（errno 22 / exit=5），且错误信息本身也写不进 stderr，
rem   表现为「静默失败、产物 0 字节」。--result-file 由 dump 自行 fopen 目标文件，
rem   完全不经过继承句柄。
echo [%date% %time%] 开始备份 %DB_NAME% 数据库... >> "%BACKUP_DIR%\backup.log"
"%DUMP_EXE%" -u %DB_USER% -p%DB_PASS% --single-transaction --routines --triggers --events --result-file="%BACKUP_FILE%" %DB_NAME% >> "%BACKUP_DIR%\backup.log" 2>&1

rem v1.8.77：成功判定加严 —— 退出码为 0 且产物非空才算成功。
rem   0 字节的「备份」等于没有备份，原实现只看 ERRORLEVEL 会把空文件当成功。
set "DUMP_EXIT=!ERRORLEVEL!"
for %%F in ("%BACKUP_FILE%") do set "FILESIZE=%%~zF"
if !DUMP_EXIT! equ 0 if not "!FILESIZE!"=="0" (
    set /a "FILESIZE_MB=!FILESIZE! / 1048576"
    echo [%date% %time%] 备份成功: warehouse_%TODAY%.sql ^(!FILESIZE_MB! MB^) >> "%BACKUP_DIR%\backup.log"
) else (
    echo [%date% %time%] [ERROR] 备份失败！退出码=!DUMP_EXIT! 产物大小=!FILESIZE!B，请检查数据库是否正常运行 >> "%BACKUP_DIR%\backup.log"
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
