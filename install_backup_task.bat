@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 注册定时备份任务

echo ========================================
echo   注册每日自动备份任务
echo ========================================
echo.
echo 此脚本将创建一个 Windows 定时任务：
echo   任务名称: WarehouseDailyBackup
echo   执行频率: 每天 23:00
echo   保留备份: 最近 7 天
echo   备份位置: backup\ 目录
echo.

set "PROJECT_DIR=%~dp0"
set "TASK_NAME=WarehouseDailyBackup"
set "TASK_CMD=%PROJECT_DIR%backup.bat"

echo 正在注册定时任务...
schtasks /create /tn "%TASK_NAME%" /tr "\"%TASK_CMD%\"" /sc daily /st 23:00 /f 2>nul
if !ERRORLEVEL! equ 0 (
    echo.
    echo [成功] 定时备份任务已注册！
    echo   任务名: %TASK_NAME%
    echo   执行时间: 每天 23:00
    echo   脚本路径: %TASK_CMD%
    echo.
    echo 首次备份将在今晚 23:00 自动执行。
    echo 也可手动运行 backup.bat 立即备份。
) else (
    echo.
    echo [尝试以管理员权限注册...]
    echo 请右键此脚本"以管理员身份运行"，或手动执行：
    echo   schtasks /create /tn "%TASK_NAME%" /tr "\"%TASK_CMD%\"" /sc daily /st 23:00 /f
)

echo.
echo ========================================
echo   查看已注册任务: schtasks /query /tn %TASK_NAME%
echo   手动执行备份:   双击 backup.bat
echo   删除定时任务:   schtasks /delete /tn %TASK_NAME% /f
echo ========================================
echo.
pause
endlocal
