@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 打包独立安装程序

echo ========================================
echo   备品备件库存管理系统 - 打包独立安装程序
echo ========================================
echo.

set "PROJECT_DIR=%~dp0"
set "OUTPUT_DIR=%PROJECT_DIR%dist-package"
set "ZIP_NAME=备品备件库存管理系统-安装包.zip"

echo [1/4] 检查必要文件...
if not exist "%PROJECT_DIR%warehouse.jar" (
    echo       [ERROR] warehouse.jar 不存在！请先运行 build.bat 编译
    pause
    exit /b 1
)
if not exist "%PROJECT_DIR%jre\bin\javaw.exe" (
    echo       [ERROR] jre 目录不完整
    pause
    exit /b 1
)
if not exist "%PROJECT_DIR%mariadb\bin\mariadbd.exe" (
    echo       [ERROR] mariadb 目录不完整
    pause
    exit /b 1
)
echo       文件检查通过

echo [2/4] 清理旧打包...
if exist "%OUTPUT_DIR%" rmdir /s /q "%OUTPUT_DIR%"
mkdir "%OUTPUT_DIR%" 2>nul

echo [3/4] 复制文件（运行环境 + 应用）...
echo       复制 JRE（Java 21 运行环境）...
xcopy "%PROJECT_DIR%jre" "%OUTPUT_DIR%\jre\" /E /I /Y /Q >nul
echo       复制 MariaDB（数据库引擎，不含数据目录 — 首次安装自动初始化）...
xcopy "%PROJECT_DIR%mariadb" "%OUTPUT_DIR%\mariadb\" /E /I /Y /Q >nul
rem 排除数据目录（减少包体积，首次安装由 setup.bat 初始化）
if exist "%OUTPUT_DIR%\mariadb\data" (
    rmdir /s /q "%OUTPUT_DIR%\mariadb\data"
    echo       已排除 mariadb\data 目录（首次安装时自动创建）
)
echo       复制应用文件...
copy "%PROJECT_DIR%warehouse.jar" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%warehouse.sql" "%OUTPUT_DIR%\" >nul
mkdir "%OUTPUT_DIR%\mysql" 2>nul
copy "%PROJECT_DIR%mysql\init_migrations.sql" "%OUTPUT_DIR%\mysql\" >nul
copy "%PROJECT_DIR%setup.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%start.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%stop.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%backup.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%install_backup_task.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%update.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%安装说明.md" "%OUTPUT_DIR%\" >nul
mkdir "%OUTPUT_DIR%\upload" 2>nul
echo. > "%OUTPUT_DIR%\upload\.gitkeep"

echo [4/4] 创建 ZIP 压缩包...
rem 预估大小约为 340MB（JRE 49MB + MariaDB(无data) 219MB + jar 67MB + 配置 5MB）
powershell -Command "Compress-Archive -Path '%OUTPUT_DIR%\*' -DestinationPath '%PROJECT_DIR%%ZIP_NAME%' -Force"
if !ERRORLEVEL! neq 0 (
    echo       [WARN] ZIP 创建失败，打包目录已生成: %OUTPUT_DIR%
) else (
    echo       ZIP 已创建: %ZIP_NAME%
)

echo.
echo ========================================
echo   打包完成！
echo.
echo   分发文件: %PROJECT_DIR%%ZIP_NAME%
echo   打包目录: %OUTPUT_DIR%
echo   ──────────────────────────────────────
echo   安装步骤:
echo     1. 将 ZIP 复制到目标电脑
echo     2. 解压到任意目录
echo     3. 双击 setup.bat （仅首次需要）
echo     4. 双击 start.bat （每次启动）
echo     5. 可选: 双击 install_backup_task.bat 注册每日备份
echo   ──────────────────────────────────────
echo   管理员账号与初始口令见安装说明（口令随机生成，不在脚本中回显）
echo   数据库端口: 3306 / 应用端口: 8081
echo ========================================
echo.
pause
endlocal
