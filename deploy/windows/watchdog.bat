@echo off
setlocal enabledelayedexpansion
REM ===========================================================================
REM v1.8.83-fix / R0-1 : production probe (alert-only, never auto-restarts)
REM
REM Checks three independent signals:
REM   3306 LISTENING                -> MariaDB alive
REM   GET /            app-version  -> business port serves the CURRENT front end
REM   GET /actuator/health  UP      -> management port (127.0.0.1:8082) alive
REM
REM Default is DRY-RUN / ALERT ONLY: it writes logs and exits non-zero, but does
REM NOT start or stop any service (must not fight stop.bat or a maintenance window).
REM Service-level auto-restart belongs to the Windows service / scheduled task
REM registration described in 守护与探活说明.md.
REM
REM WAREHOUSE_HOME overrides the installation directory (default D:/Dwarehouse).
REM Exit 0 = all UP; 1 = at least one DOWN.
REM ===========================================================================
set "SITE=%WAREHOUSE_HOME%"
if not defined SITE set "SITE=D:/Dwarehouse"
set "SITE=%SITE:/=\%"
REM v1.8.84 / OPS-05: 显式固定 PATH(任务环境 PATH 未展开会导致 netstat/curl 报 9009)
set "PATH=%SystemRoot%\System32;%SystemRoot%;%SystemRoot%\System32\Wbem;%PATH%"
set "LOGDIR=%SITE%\logs"
if not exist "%LOGDIR%" mkdir "%LOGDIR%" >nul 2>&1
set "LOG=%LOGDIR%\watchdog.log"
set "FAIL=0"

netstat -ano | findstr ":3306 " | findstr "LISTENING" >nul 2>&1
if errorlevel 1 goto :DB_DOWN
echo [%date% %time%] [OK]   3306 LISTENING (MariaDB)>> "%LOG%"
goto :CHECK_HTTP
:DB_DOWN
echo [%date% %time%] [ALERT] 3306 not listening (MariaDB down)>> "%LOG%"
set "FAIL=1"

:CHECK_HTTP
curl -s -m 3 http://127.0.0.1:8081/ | findstr /C:"app-version" >nul 2>&1
if errorlevel 1 goto :HTTP_DOWN
echo [%date% %time%] [OK]   8081 / app-version meta present>> "%LOG%"
goto :CHECK_HEALTH
:HTTP_DOWN
echo [%date% %time%] [ALERT] 8081 / or app-version meta unavailable>> "%LOG%"
set "FAIL=1"

:CHECK_HEALTH
curl -s -m 3 http://127.0.0.1:8082/actuator/health | findstr /C:"UP" >nul 2>&1
if errorlevel 1 goto :HEALTH_DOWN
echo [%date% %time%] [OK]   8082 /actuator/health UP>> "%LOG%"
goto :RESULT
:HEALTH_DOWN
echo [%date% %time%] [ALERT] 8082 /actuator/health not UP>> "%LOG%"
set "FAIL=1"

:RESULT
if "%FAIL%"=="1" goto :FAILED
echo [%date% %time%] [OK]   watchdog ALL_UP>> "%LOG%"
echo [watchdog] ALL_UP (3306 / 8081 app-version / 8082 health)
exit /b 0
:FAILED
echo [%date% %time%] [ALERT] watchdog DEGRADED (see "%LOG%")>> "%LOG%"
echo [watchdog] DEGRADED - see "%LOG%"
exit /b 1
