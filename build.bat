@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统 - 编译打包

echo ========================================
echo   备品备件库存管理系统 - 编译打包
echo ========================================
echo.
echo 此脚本将编译后端 JAR 并更新前端资源。
echo 需要已安装 Maven 和 Node.js。
echo.

set "PROJECT_DIR=%~dp0"
set "FRONT_DIR=%PROJECT_DIR%warehouse-front"
set "BACK_DIR=%PROJECT_DIR%warehouse-back"
set "STATIC_DIR=%BACK_DIR%\src\main\resources\static"

echo [1/5] 检查环境...
where mvn >nul 2>&1
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 未找到 Maven，请先安装 Maven 并配置 PATH
    echo       下载地址: https://maven.apache.org/download.cgi
    pause
    exit /b 1
)
where npm >nul 2>&1
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 未找到 npm，请先安装 Node.js
    echo       下载地址: https://nodejs.org/
    pause
    exit /b 1
)
echo       环境检查通过

echo [2/5] 构建前端...
cd /d "%FRONT_DIR%"
call npm install --silent 2>nul
call npm run build
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 前端构建失败
    pause
    exit /b 1
)
echo       前端构建完成

echo [3/5] 复制前端资源到后端...
if exist "%STATIC_DIR%" rmdir /s /q "%STATIC_DIR%"
mkdir "%STATIC_DIR%" 2>nul
xcopy "%FRONT_DIR%\dist\*" "%STATIC_DIR%\" /E /Y /Q >nul
echo       前端资源已复制

echo [4/5] 编译后端 JAR...
cd /d "%BACK_DIR%"
call mvn clean package -DskipTests -q
if !ERRORLEVEL! neq 0 (
    echo       [ERROR] 后端编译失败，请检查错误信息
    pause
    exit /b 1
)

echo [5/5] 复制 JAR 到项目根目录...
for %%f in ("target\*.jar") do (
    if not "%%~nxf"=="original-*.jar" (
        copy "%%f" "%PROJECT_DIR%warehouse.jar" >nul
        echo       已生成: warehouse.jar (%%~zf bytes)
    )
)

echo.
echo ========================================
echo   编译打包完成！
echo.
echo   JAR 文件: %PROJECT_DIR%warehouse.jar
echo   首次使用请运行: setup.bat
echo   日常启动请运行: start.bat
echo ========================================
echo.
pause
endlocal
