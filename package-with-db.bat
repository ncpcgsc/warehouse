@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 打包(含数据库)独立安装包

echo ========================================
echo   备品备件库存管理系统 - 打包(含数据库)独立安装包
echo ========================================
echo.
echo 此脚本会把当前运行中的数据库快照(含全部账号/业务数据)一起打包。
echo 过程会短暂停止服务(约1-2分钟)以获取一致的数据库快照，完成后自动重启。
echo.

set "PROJECT_DIR=%~dp0"
set "OUTPUT_DIR=%PROJECT_DIR%dist-package"
set "ZIP_NAME=备品备件库存管理系统-安装包-含数据库.zip"
set "JAVA_HOME=%PROJECT_DIR%jre"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
if not exist "db.password" (
  echo [ERROR] db.password not found. Create it with the DB root password before packaging.
  exit /b 1
)
set /p DB_PASS=<db.password
set "DB_PASS=%DB_PASS: =%"
set "APP_PORT=8081"
set "PATH=%JAVA_HOME%\bin;%MARIADB_DIR%\bin;%PATH%"

echo [1/7] 检查必要文件...
if not exist "%PROJECT_DIR%warehouse.jar" ( echo       [ERROR] warehouse.jar 不存在，请先运行 build.bat & pause & exit /b 1 )
if not exist "%MARIADB_DIR%\bin\mariadbd.exe" ( echo       [ERROR] mariadb 目录不完整 & pause & exit /b 1 )
if not exist "%JAVA_HOME%\bin\javaw.exe" ( echo       [ERROR] jre 目录不完整 & pause & exit /b 1 )
echo       文件检查通过

echo [2/7] 停止应用服务 ^(端口 %APP_PORT%^)...
for /f "tokens=5" %%a in ('netstat -aon ^| findstr ":%APP_PORT% " ^| findstr "LISTENING" 2^>nul') do ( taskkill /PID %%a /F >nul 2>&1 )
taskkill /F /IM "javaw.exe" >nul 2>&1
taskkill /F /IM "java.exe" >nul 2>&1
echo       应用已停止

echo [3/7] 干净关闭 MariaDB ^(SHUTDOWN，确保数据一致^)...
"%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SHUTDOWN;" >nul 2>&1
set /a w=0
:waitdb
timeout /t 1 /nobreak >nul
tasklist /FI "IMAGENAME eq mariadbd.exe" 2>nul | find /I "mariadbd" >nul
if !ERRORLEVEL! equ 0 ( set /a w+=1 & if !w! lss 30 goto waitdb )
echo       MariaDB 已停止

echo [4/7] 清理旧打包并复制文件...
if exist "%OUTPUT_DIR%" rmdir /s /q "%OUTPUT_DIR%"
mkdir "%OUTPUT_DIR%" 2>nul
echo       复制 JRE ^(Java 21 运行环境^)...
xcopy "%JAVA_HOME%" "%OUTPUT_DIR%\jre\" /E /I /Y /Q >nul
echo       复制 MariaDB ^(含当前数据库快照^)...
xcopy "%MARIADB_DIR%" "%OUTPUT_DIR%\mariadb\" /E /I /Y /Q >nul
echo       复制应用文件...
copy "%PROJECT_DIR%warehouse.jar" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%warehouse.sql" "%OUTPUT_DIR%\" >nul
mkdir "%OUTPUT_DIR%\mysql" 2>nul
if exist "%PROJECT_DIR%mysql\init_migrations.sql" copy "%PROJECT_DIR%mysql\init_migrations.sql" "%OUTPUT_DIR%\mysql\" >nul
copy "%PROJECT_DIR%setup.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%start.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%stop.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%backup.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%install_backup_task.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%update.bat" "%OUTPUT_DIR%\" >nul
copy "%PROJECT_DIR%安装说明.md" "%OUTPUT_DIR%\" >nul
mkdir "%OUTPUT_DIR%\upload" 2>nul
echo. > "%OUTPUT_DIR%\upload\.gitkeep"
echo       复制完成

echo [5/7] 重启服务...
start "MariaDB" /MIN "%MARIADB_DIR%\bin\mariadbd.exe" --defaults-file="%MARIADB_DIR%\my.ini" --console
set "READY=0"
for /L %%i in (1,1,30) do (
    if !READY! equ 0 (
        "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
        if !ERRORLEVEL! equ 0 set "READY=1"
        timeout /t 1 /nobreak >nul
    )
)
if !READY! equ 1 ( echo       MariaDB 已重启 ) else ( echo       [WARN] MariaDB 重启失败，请手动运行 start.bat )
start "备品备件库存管理系统" /MIN "%JAVA_HOME%\bin\javaw.exe" -jar "%PROJECT_DIR%warehouse.jar" --server.port=%APP_PORT% --spring.devtools.restart.enabled=false
echo       应用已重启

echo [6/7] 创建 ZIP 压缩包 ^(可能需要数分钟^)...
powershell -Command "Compress-Archive -Path '%OUTPUT_DIR%\*' -DestinationPath '%PROJECT_DIR%%ZIP_NAME%' -Force"
if exist "%PROJECT_DIR%%ZIP_NAME%" ( echo       ZIP 已创建: %ZIP_NAME% ) else ( echo       [WARN] ZIP 创建失败，打包目录已生成: %OUTPUT_DIR% )

echo [7/7] 完成！
echo.
echo ========================================
echo   打包完成 ^(含数据库^)
echo.
echo   分发文件: %PROJECT_DIR%%ZIP_NAME%
echo   打包目录: %OUTPUT_DIR%
echo   ──────────────────────────────────────
echo   目标机安装步骤 ^(数据已内置^):
echo     1. 将 ZIP 复制到目标电脑
echo     2. 解压到任意目录
echo     3. 双击 start.bat 即可 ^(无需 setup.bat，数据已随包内置^)
echo   ──────────────────────────────────────
echo   管理员账号与初始口令见安装说明（口令随机生成，不在脚本中回显）
echo   数据库端口: 3306 / 应用端口: 8081
echo ========================================
echo.
pause
endlocal
