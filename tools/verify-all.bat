@echo off
setlocal enabledelayedexpansion
REM ============================================================================
REM v1.8.75 / P1-1 : one-command full verification
REM
REM Why this exists: the project has 800+ tests and several packaging gates, but
REM nothing forces them to run. A forgotten "mvn test" is the single most likely
REM way a regression reaches the site package.
REM
REM Usage:
REM   tools\verify-all.bat                 compile + full test suite
REM   tools\verify-all.bat --with-package  also run package_v1874.py + verify_zip_v1874.py
REM
REM Exit code 0 = everything green. Non-zero = stop, do not package.
REM ============================================================================

set "ROOT=%~dp0.."
set "BACK=%ROOT%\warehouse-back"

REM ---- JDK -------------------------------------------------------------------
if not defined JAVA_HOME (
  if exist "%ROOT%\..\jdk-21.0.6+7\bin\java.exe" set "JAVA_HOME=%ROOT%\..\jdk-21.0.6+7"
)
if not defined JAVA_HOME (
  echo [ERROR] JAVA_HOME is not set and the default JDK was not found.
  echo         Set JAVA_HOME to a JDK 21 installation and retry.
  exit /b 1
)

REM ---- Maven -----------------------------------------------------------------
set "MVN=%ROOT%\..\apache-maven-3.9.16\bin\mvn.cmd"
if not exist "%MVN%" (
  where mvn >nul 2>&1
  if errorlevel 1 (
    echo [ERROR] Maven not found. Expected "%MVN%" or "mvn" on PATH.
    exit /b 1
  )
  set "MVN=mvn"
)

echo [1/2] Full test suite (compile + all tests) ...
pushd "%BACK%"
call "%MVN%" test
set "RC=%ERRORLEVEL%"
popd
if not "%RC%"=="0" (
  echo.
  echo [FAIL] Test suite failed. Do NOT package.
  exit /b %RC%
)
echo [OK] All tests passed.

echo [1.5/3] Migration manifest gate ...
python "%ROOT%\tools\verify_migrations.py"
if errorlevel 1 (
  echo [FAIL] Migration manifest gate failed. Do NOT package.
  exit /b 1
)
echo [OK] Migration manifest gate passed.

if /I "%~1"=="--with-package" (
  echo.
  echo [2/2] Packaging gates ...
  where python >nul 2>&1
  if errorlevel 1 (
    echo [ERROR] python not found on PATH; cannot run package gates.
    exit /b 1
  )
  python "%ROOT%\package_v1874.py"
  if errorlevel 1 (
    echo [FAIL] package_v1874.py gate failed.
    exit /b 1
  )
  python "%ROOT%\verify_zip_v1874.py"
  if errorlevel 1 (
    echo [FAIL] verify_zip_v1874.py verification failed.
    exit /b 1
  )
  echo [OK] Packaging gates passed.
) else (
  echo.
  echo [SKIP] Packaging gates not run. Use --with-package to include them.
)

echo.
echo [DONE] Verification complete.
exit /b 0
