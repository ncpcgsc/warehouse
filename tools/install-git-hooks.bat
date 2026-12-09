@echo off
setlocal
REM ============================================================================
REM v1.8.75 / P1-1 : install local git hooks (pre-commit / pre-push)
REM
REM Git hooks live in .git/hooks and are NOT version controlled, so every clone
REM must run this once. The hook sources are kept in tools\git-hooks so they are
REM reviewable and travel with the repository.
REM
REM Uninstall: delete .git\hooks\pre-commit and .git\hooks\pre-push
REM Bypass once: git commit --no-verify / git push --no-verify
REM ============================================================================

set "ROOT=%~dp0.."
set "HOOKS=%ROOT%\.git\hooks"
set "SRC=%ROOT%\tools\git-hooks"

if not exist "%HOOKS%" (
  echo [ERROR] Not a git repository: "%HOOKS%" not found.
  exit /b 1
)
if not exist "%SRC%\pre-commit" (
  echo [ERROR] Hook source missing: "%SRC%\pre-commit"
  exit /b 1
)

copy /Y "%SRC%\pre-commit" "%HOOKS%\pre-commit" >nul
if errorlevel 1 (
  echo [ERROR] Failed to install pre-commit.
  exit /b 1
)
copy /Y "%SRC%\pre-push" "%HOOKS%\pre-push" >nul
if errorlevel 1 (
  echo [ERROR] Failed to install pre-push.
  exit /b 1
)

echo [OK] Installed:
echo      %HOOKS%\pre-commit   (compile + static gates, fast)
echo      %HOOKS%\pre-push     (full test suite)
echo.
echo Full verification without git: tools\verify-all.bat [--with-package]
exit /b 0
