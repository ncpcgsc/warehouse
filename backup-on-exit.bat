@echo off
setlocal enabledelayedexpansion
rem ========================================
rem Exit-time auto backup (called by stop.bat)
rem - Dump warehouse DB with mariadb-dump
rem - Filename: warehouse_YYYYMMDD_HHMMSS.sql
rem - Keep last 7 copies, delete older ones
rem - Best-effort: failure does not block shutdown
rem ========================================

set "PROJECT_DIR=%~dp0"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
set "DB_USER=root"
set "DB_PASS=123456"
set "DB_NAME=warehouse"
set "BACKUP_DIR=%PROJECT_DIR%backup"
set "DUMP_EXE=%MARIADB_DIR%\bin\mariadb-dump.exe"
set "KEEP_COPIES=7"

if not exist "%BACKUP_DIR%" mkdir "%BACKUP_DIR%" 2>nul

rem Build locale-independent-ish timestamp from %date% (YYYY-MM-DD ...) and %time% (HH:MM:SS.SS)
set "D=%date:~0,4%%date:~5,2%%date:~8,2%"
set "T=%time:~0,2%%time:~3,2%%time:~6,2%"
set "T=%T: =0%"
set "STAMP=%D%_%T%"
if "%STAMP%"=="" set "STAMP=unknown"

rem Probe MariaDB connection; skip backup if DB is not running
"%MARIADB_DIR%\bin\mariadb.exe" -u %DB_USER% -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
if !ERRORLEVEL! neq 0 (
    echo [%date% %time%] MariaDB not running, skip exit backup >> "%BACKUP_DIR%\backup.log"
    exit /b 0
)

set "BACKUP_FILE=%BACKUP_DIR%\warehouse_%STAMP%.sql"
echo [%date% %time%] Exit backup start: warehouse_%STAMP%.sql >> "%BACKUP_DIR%\backup.log"
"%DUMP_EXE%" -u %DB_USER% -p%DB_PASS% --single-transaction --routines --triggers --events %DB_NAME% > "%BACKUP_FILE%" 2>> "%BACKUP_DIR%\backup.log"
if !ERRORLEVEL! equ 0 (
    echo [%date% %time%] Exit backup success: warehouse_%STAMP%.sql >> "%BACKUP_DIR%\backup.log"
) else (
    echo [%date% %time%] [WARN] Exit backup failed, continue shutdown >> "%BACKUP_DIR%\backup.log"
    if exist "%BACKUP_FILE%" del /f /q "%BACKUP_FILE%" 2>nul
    exit /b 0
)

rem Keep only the latest KEEP_COPIES warehouse_*.sql files
set /a cnt=0
for /f "delims=" %%F in ('dir /b /o-d "%BACKUP_DIR%\warehouse_*.sql" 2^>nul') do (
    set /a cnt+=1
    if !cnt! gtr %KEEP_COPIES% (
        del /f /q "%BACKUP_DIR%\%%F" 2>nul
        echo [%date% %time%] Removed old backup: %%F >> "%BACKUP_DIR%\backup.log"
    )
)

endlocal
exit /b 0
