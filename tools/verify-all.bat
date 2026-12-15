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
REM   tools\verify-all.bat --with-package  also run the CURRENT version packaging gates
REM   Version comes from warehouse-back/pom.xml via tools\current_version.py.
REM   NEVER hard-code a historical v18xx script here (v1.8.83 / R0-2).
REM
REM Exit code 0 = everything green. Non-zero = stop, do not package.
REM ============================================================================

set "ROOT=%~dp0.."
set "BACK=%ROOT%\warehouse-back"

REM ---- Current version: single source of truth = pom.xml ---------------------
for /f "usebackq delims=" %%V in (`python "%ROOT%\tools\current_version.py" "%ROOT%\warehouse-back\pom.xml"`) do set "FLATVER=%%V"
if not defined FLATVER (
  echo [ERROR] Cannot resolve current version from pom.xml; do NOT package.
  exit /b 1
)
echo [INFO] Current flat version = %FLATVER% (from pom.xml)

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
REM Maven: discover any apache-maven-* dir (3.9.16 renamed to 3.9.9 on this host)
set "MVN="
for /d %%M in ("%ROOT%\..\apache-maven-*") do (
  if exist "%%~M\bin\mvn.cmd" set "MVN=%%~M\bin\mvn.cmd"
)
if not defined MVN (
  where mvn >nul 2>&1
  if errorlevel 1 (
    echo [ERROR] Maven not found. Expected any apache-maven-* dir or mvn on PATH.
    exit /b 1
  )
  set "MVN=mvn"
)

echo [1/3] Full test suite (compile + all tests) ...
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

echo [2/3] Static gates: migration manifest + verify-all entry ...
python "%ROOT%\tools\verify_migrations.py"
if errorlevel 1 (
  echo [FAIL] Migration manifest gate failed. Do NOT package.
  exit /b 1
)
echo [OK] Migration manifest gate passed.
python "%ROOT%\tools\verify_verify_all.py"
if errorlevel 1 (
  echo [FAIL] Verify-all entry gate failed. Do NOT package.
  exit /b 1
)
echo [OK] Verify-all entry gate passed (current version bound from pom.xml).
python "%ROOT%\tools\dependency_audit.py"
if errorlevel 1 (
  echo [FAIL] Dependency baseline audit failed. Do NOT package.
  exit /b 1
)
echo [OK] Dependency baseline audit passed.
python "%ROOT%\tools\verify_ci.py"
if errorlevel 1 (
  echo [FAIL] CI config gate failed. Do NOT package.
  exit /b 1
)
echo [OK] CI config gate passed.
python "%ROOT%\tools\verify_wire_format.py"
if errorlevel 1 (
  echo [FAIL] Wire format manifest gate failed. Do NOT package.
  exit /b 1
)
echo [OK] Wire format manifest gate passed.
python "%ROOT%\tools\verify_frontend_lint.py"
if errorlevel 1 (
  echo [FAIL] Frontend lint ratchet failed. Do NOT package.
  exit /b 1
)
echo [OK] Frontend lint ratchet passed.
python "%ROOT%\tools\verify_static.py"
if errorlevel 1 (
  echo [FAIL] Frontend dist/static sync gate failed. Do NOT package.
  exit /b 1
)
echo [OK] Frontend dist/static sync gate passed.
python "%ROOT%\tools\verify_bundle_size.py"
if errorlevel 1 (
  echo [FAIL] Frontend bundle size ratchet failed. Do NOT package.
  exit /b 1
)
echo [OK] Frontend bundle size ratchet passed.
python "%ROOT%\tools\analyze_long_tx.py" --self-test
if errorlevel 1 (
  echo [FAIL] Long-tx analyzer self-test failed. Do NOT package.
  exit /b 1
)
echo [OK] Long-tx analyzer self-test passed (report-only analyzer at runtime).
python "%ROOT%\tools\verify_cve_watchlist.py"
if errorlevel 1 (
  echo [FAIL] CVE watchlist gate failed. Do NOT package.
  exit /b 1
)
echo [OK] CVE watchlist gate passed.
python "%ROOT%\tools\verify_source_assertions.py"
if errorlevel 1 (
  echo [FAIL] Source-text assertion ratchet failed. Do NOT package.
  exit /b 1
)
echo [OK] Source-text assertion ratchet passed.
python "%ROOT%\tools\verify_any_text.py"
if errorlevel 1 (
  echo [FAIL] Frontend any-text ratchet failed. Do NOT package.
  exit /b 1
)
echo [OK] Frontend any-text ratchet passed.

if /I "%~1"=="--with-package" (
  echo.
  echo [3/3] Packaging gates ...
  where python >nul 2>&1
  if errorlevel 1 (
    echo [ERROR] python not found on PATH; cannot run package gates.
    exit /b 1
  )
  REM Prefer the parameterized entry; fall back to the version-named script.
  set "PKG=%ROOT%\tools\package.py"
  if not exist "!PKG!" set "PKG=%ROOT%\package_v%FLATVER%.py"
  set "VFY=%ROOT%\tools\verify_zip.py"
  if not exist "!VFY!" set "VFY=%ROOT%\verify_zip_v%FLATVER%.py"
  if not exist "!PKG!" (
    echo [ERROR] No packaging script for version %FLATVER%: "!PKG!"
    exit /b 1
  )
  if not exist "!VFY!" (
    echo [ERROR] No zip verification script for version %FLATVER%: "!VFY!"
    exit /b 1
  )
  echo [INFO] Packaging script: "!PKG!"
  echo [INFO] Verify script   : "!VFY!"
  python "!PKG!"
  if errorlevel 1 (
    echo [FAIL] packaging gate failed for version %FLATVER%.
    exit /b 1
  )
  python "!VFY!"
  if errorlevel 1 (
    echo [FAIL] zip verification failed for version %FLATVER%.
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
