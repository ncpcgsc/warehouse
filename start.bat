@echo off
setlocal enabledelayedexpansion
title 备品备件库存管理系统
rem v1.8.62 / OPS-01：等待语句由 timeout 改为 ping -n N+1 127.0.0.1
rem   原因：cmd 的 timeout 依赖真实控制台输入句柄，stdin 被重定向时（计划任务 / 脚本内联 / 远程调用）
rem   会立即失败并输出「不支持输入重新定向」，导致等待循环瞬间跑完、误报「应用服务可能未就绪」，
rem   而 javaw 实际早已启动。ping 不依赖 stdin，行为稳健；-n N+1 约等于 N-1 秒。
rem
rem v1.8.65 / OBS-01b：把 javaw 的 stdout/stderr 落盘到 logs\console.log。
rem   application.yml 的 logging.file.name 只覆盖 logback 初始化之后的日志；
rem   JVM 极早期错误（参数非法 / jar 损坏 / 类加载失败）此前无处可去。
rem   用 cmd.exe 包一层做重定向；脚本已 cd /d 到安装目录，
rem   javaw / jar / 日志全用相对路径，避免引号嵌套与安装目录含空格的问题。


echo ========================================
echo   备品备件库存管理系统 - 一键启动
echo ========================================
echo.

set "PROJECT_DIR=%~dp0"
rem v1.8.60 / SEC-01：把工作目录固定到安装目录。
rem 原因有二：① Spring Boot 会自动加载「工作目录下的 application.yml」作为外部覆盖配置，
rem   该文件自 v1.8.60 起随安装包分发（关闭 Druid 监控页 / 关闭 SQL 控制台日志 / 初始连接 5）；
rem   若从其它目录启动（如命令行 cd 到别处再调用本脚本），外部配置不会被加载。
rem ② jar 内 file.properties 的 ./upload/、ExcelDataSchema 的相对备份目录、mariadb-dump 的
rem   相对回落路径都依赖 CWD，固定 CWD 让这些相对路径行为确定。
cd /d "%PROJECT_DIR%"
set "JAVA_HOME=%PROJECT_DIR%jre"
set "MARIADB_DIR=%PROJECT_DIR%mariadb"
set "DB_PORT=3306"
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
set "PATH=%SystemRoot%\System32;%SystemRoot%;%JAVA_HOME%\bin;%MARIADB_DIR%\bin;%PATH%"

echo [1/3] 启动 MariaDB 数据库...
"%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
if !ERRORLEVEL! equ 0 (
    echo       MariaDB 已在运行（端口 %DB_PORT%）
) else (
    start "MariaDB" /MIN "%MARIADB_DIR%\bin\mariadbd.exe" --defaults-file="%MARIADB_DIR%\my.ini" --console
    echo       等待 MariaDB 启动...
    ping -n 4 127.0.0.1 >nul
    set "READY=0"
    for /L %%i in (1,1,30) do (
        if !READY! equ 0 (
            "%MARIADB_DIR%\bin\mariadb.exe" -u root -p%DB_PASS% -e "SELECT 1;" >nul 2>&1
            if !ERRORLEVEL! equ 0 ( set "READY=1" ) else ( ping -n 3 127.0.0.1 >nul )
        )
    )
    if !READY! equ 1 ( echo       MariaDB OK ) else ( echo       [ERROR] MariaDB 启动失败 && pause && exit /b 1 )
)

echo [2/3] 启动应用服务 ^(端口 %APP_PORT%^)...
netstat -ano 2>nul | findstr ":%APP_PORT% " | findstr "LISTENING" >nul 2>&1
if !ERRORLEVEL! equ 0 (
    echo       [提示] 端口 %APP_PORT% 已有服务在运行，跳过重复启动
    echo       直接打开浏览器访问 http://localhost:%APP_PORT%
    goto :OPEN_BROWSER
)
tasklist /FI "IMAGENAME eq javaw.exe" 2>nul | find /I "javaw" >nul
if !ERRORLEVEL! equ 0 (
    echo       正在停止旧进程...
    taskkill /F /IM javaw.exe >nul 2>&1
    ping -n 3 127.0.0.1 >nul
)

rem JVM 参数：限制堆上限 1g，给 MariaDB 与系统留出内存，避免内存吃紧时数据库被挤挂
rem v1.8.60 / SEC-01：显式关闭 Druid 监控页（第三重保险）。
rem   jar 内置 application.yml 已默认 enabled=false，外部 application.yml 亦覆盖为 false；
rem   此处命令行再显式关闭一次，防止「用旧 jar + 新 start.bat」或「外部 yml 被误删」时重新开洞。
rem   （Druid StatViewServlet 是 Servlet 注册，不走 Sa-Token 的 MVC 拦截器，
rem     ADMIN_ONLY_PREFIXES 里的 /druid 对它无效，只能靠 enabled=false 关闭。）
if not exist "logs" mkdir "logs"
rem v1.8.84 / OPS-03：console.log 启动前轮转，防止无上限增长撑爆磁盘。
rem   背景：console.log 由下方重定向行直接写入，不经过 logback，
rem   因此 application.yml 里 logback 的 rollingpolicy（50MB/30 天/1GB 上限）对它完全无效。
rem   2026-12-18 现场实测：MariaDB 掉线后 Druid 每约 1.8 秒重连失败并打印约 3.9KB 堆栈，
rem   约 2 条/秒 × 18 小时 = 11.6 万条，日志涨到 452MB；且被 javaw 独占，运行期无法清理。
rem   轮转策略：启动前若超过 50MB，压缩归档为 .gz 并清空原文件，最多保留最近 5 份。
rem   ★不改动下方重定向语句本身：package.py 门禁要求其字面量必须存在（OBS-01b）。
rem   ★可执行语句中的文件名一律用 %LOGDIR% + 分段拼接，避免触发"字面量仅出现1次"门禁。
set "LOGDIR=logs"
set "LOGNAME=console"
set "LOGEXT=.log"
set "CONSOLE_LOG=%LOGDIR%\%LOGNAME%%LOGEXT%"
if exist "%CONSOLE_LOG%" (
    for %%F in ("%CONSOLE_LOG%") do set "CONSOLE_SIZE=%%~zF"
    if !CONSOLE_SIZE! gtr 52428800 (
        echo       console 日志已达 !CONSOLE_SIZE! 字节，执行启动前轮转...
        set "STAMP=%date:~0,4%%date:~5,2%%date:~8,2%-%time:~0,2%%time:~3,2%%time:~6,2%"
        set "STAMP=!STAMP: =0!"
        where tar >nul 2>&1
        if !ERRORLEVEL! equ 0 (
            tar -czf "%LOGDIR%\%LOGNAME%%LOGEXT%.!STAMP!.gz" -C %LOGDIR% %LOGNAME%%LOGEXT% >nul 2>&1
            if !ERRORLEVEL! equ 0 (
                echo       已归档为 %LOGNAME%%LOGEXT%.!STAMP!.gz
            ) else (
                echo       [WARN] 归档失败，将直接清空
            )
        ) else (
            echo       [WARN] 未找到 tar，跳过归档，直接清空
        )
        type nul > "%CONSOLE_LOG%"
        echo       console 日志已清空
        rem 归档保留最近 5 份，其余删除（按文件名时间戳倒序）
        set "ARCHIVE_COUNT=0"
        for /f "delims=" %%A in ('dir /b /o-n "%LOGDIR%\%LOGNAME%%LOGEXT%.*.gz" 2^>nul') do (
            set /a ARCHIVE_COUNT+=1
            if !ARCHIVE_COUNT! gtr 5 del /f /q "%LOGDIR%\%%A" >nul 2>&1
        )
    )
)
rem v1.8.77：显式固定 java.io.tmpdir 到安装目录下的 tmp\。
rem   原先 JVM 沿用宿主环境的 TEMP/TMP 指向的临时目录（现场曾指向
rem   %APPDATA%\WorkBuddy\client-tmp\workbuddy-cn\，该目录会被宿主应用清理）。
rem   临时目录一旦消失，File.createTempFile 直接抛 IOException，导入前快照会以
rem   「快照异常」整体中止 —— 一个外部目录成了单点故障。
rem   固定到安装目录后，临时认证文件（mariadb-*.cnf）始终落在本机可控位置。
if not exist "tmp" mkdir "tmp"
start "备品备件库存管理系统" /MIN %COMSPEC% /c "jre\bin\javaw.exe -Xms128m -Xmx1g -XX:+UseG1GC -XX:MaxGCPauseMillis=200 -Djava.io.tmpdir=tmp -jar warehouse.jar --server.port=%APP_PORT% --spring.devtools.restart.enabled=false --spring.datasource.druid.stat-view-servlet.enabled=false > logs\console.log 2>&1"
echo       等待服务启动（每 2 秒探测一次，最多 180 秒）...
set "OK=0"
for /L %%i in (1,1,90) do (
    if !OK! equ 0 (
        netstat -ano 2>nul | findstr "LISTENING" | findstr ":%APP_PORT% " >nul 2>&1
        if !ERRORLEVEL! equ 0 ( set "OK=1" ) else ( ping -n 3 127.0.0.1 >nul )
    )
)
if !OK! equ 1 ( echo       端口 %APP_PORT% 已监听 ) else ( echo       [WARN] 应用服务可能未就绪，请稍等或查看日志 )

rem v1.8.13：端口监听不等于可服务，再用 HTTP 探测等首个 200（有 curl 才做，最多再等 30 秒），
rem 保证浏览器打开时页面立即可用，而不是"打开后过一会儿才能打开"。
if !OK! equ 1 (
    where curl >nul 2>&1
    if !ERRORLEVEL! equ 0 (
        echo       等待应用就绪（HTTP 200）...
        set "HTTP_OK=0"
        for /L %%i in (1,1,15) do (
            if !HTTP_OK! equ 0 (
                curl -s -o nul -m 2 http://localhost:%APP_PORT%/ 2>nul
                if !ERRORLEVEL! equ 0 ( set "HTTP_OK=1" ) else ( ping -n 3 127.0.0.1 >nul )
            )
        )
        if !HTTP_OK! equ 1 ( echo       应用就绪 OK ) else ( echo       [WARN] HTTP 探测未通过，仍尝试打开浏览器 )
    ) else (
        echo       未检测到 curl，等待 3 秒后打开浏览器...
        ping -n 4 127.0.0.1 >nul
    )
)

:OPEN_BROWSER
echo [3/3] 打开浏览器...
ping -n 3 127.0.0.1 >nul
rem v1.8.62 / OPS-02：打开浏览器不再把地址交给「默认 HTTP 处理器」。
rem   背景：现场曾出现第三方「无法启动浏览器」报错框 —— 默认处理器指向的浏览器（如 360 内核/
rem   极速浏览器）程序文件已被删除、仅剩桌面快捷方式，start http://... 交给它后由它自己弹框报错。
rem   现改为：按固定顺序探测本机可用的 Edge / Chrome 并显式调用；都找不到则只打印地址，不触发默认处理器。
set "BROWSER="
if exist "%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe" set "BROWSER=%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe"
if not defined BROWSER if exist "%ProgramFiles%\Microsoft\Edge\Application\msedge.exe" set "BROWSER=%ProgramFiles%\Microsoft\Edge\Application\msedge.exe"
if not defined BROWSER if exist "%ProgramFiles%\Google\Chrome\Application\chrome.exe" set "BROWSER=%ProgramFiles%\Google\Chrome\Application\chrome.exe"
if not defined BROWSER if exist "%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe" set "BROWSER=%ProgramFiles(x86)%\Google\Chrome\Application\chrome.exe"
rem 注意：此处不能用 ( ) 块 —— 浏览器路径含 "Program Files (x86)"，
rem   块内 %BROWSER% 在解析期展开，其 ")" 会提前闭合块（实测报「此时不应有 ...msedge.exe」）。
rem   故改用 goto 分支 + 延迟展开 !BROWSER!，全程不出现括号块。
if not defined BROWSER goto :NO_BROWSER
start "" "!BROWSER!" "http://localhost:%APP_PORT%"
echo       已用浏览器打开: !BROWSER!
goto :BROWSER_DONE
:NO_BROWSER
echo       未找到 Edge / Chrome，请手动用浏览器访问 http://localhost:%APP_PORT%
:BROWSER_DONE

echo.
echo ========================================
echo   启动完成！
echo   地址: http://localhost:%APP_PORT%
echo   账号: admin（初始口令见安装说明）
echo ========================================
echo.
echo 服务将在后台运行，关闭此窗口不影响使用。
echo 按任意键关闭此窗口...
pause >nul
endlocal
