# 备品备件库存管理系统 - 打包独立安装程序
param(
    [string]$ProjectDir = (Split-Path -Parent $MyInvocation.MyCommand.Path)
)

Write-Host "========================================" -ForegroundColor Cyan
Write-Host "  备品备件库存管理系统 - 打包独立安装程序" -ForegroundColor Cyan
Write-Host "========================================" -ForegroundColor Cyan
Write-Host ""

$OutDir = Join-Path $ProjectDir "dist-package"
$ZipName = "备品备件库存管理系统-安装包.zip"
$ZipPath = Join-Path $ProjectDir $ZipName

Write-Host "[1/4] 检查必要文件..."
$checks = @(
    @{Path="warehouse.jar"; Name="warehouse.jar"}
    @{Path="jre\bin\javaw.exe"; Name="JRE 运行环境"}
    @{Path="mariadb\bin\mariadbd.exe"; Name="MariaDB 数据库"}
)
$allOk = $true
foreach ($c in $checks) {
    $p = Join-Path $ProjectDir $c.Path
    if (Test-Path $p) {
        Write-Host "       ✓ $($c.Name)" -ForegroundColor Green
    } else {
        Write-Host "       ✗ [ERROR] $($c.Name) 不存在: $p" -ForegroundColor Red
        $allOk = $false
    }
}
if (-not $allOk) {
    Write-Host "       [ERROR] 文件检查失败！请先运行 build.bat 编译`n" -ForegroundColor Red
    pause
    exit 1
}

Write-Host "`n[2/4] 清理旧打包..."
if (Test-Path $OutDir) {
    Remove-Item -Recurse -Force $OutDir
    Write-Host "       已清理旧打包目录"
}
New-Item -ItemType Directory -Path $OutDir -Force | Out-Null

Write-Host "`n[3/4] 复制文件（运行环境 + 应用）..."
Write-Host "       复制 JRE（Java 21 运行环境）..."
Copy-Item -Recurse (Join-Path $ProjectDir "jre") (Join-Path $OutDir "jre") -Force

Write-Host "       复制 MariaDB（数据库引擎，不含数据目录 — 首次安装自动初始化）..."
Copy-Item -Recurse (Join-Path $ProjectDir "mariadb") (Join-Path $OutDir "mariadb") -Force -Exclude "data"
Write-Host "       已排除 mariadb\data 目录（首次安装时自动创建）"

Write-Host "       复制应用文件..."
Copy-Item (Join-Path $ProjectDir "warehouse.jar") $OutDir -Force
Copy-Item (Join-Path $ProjectDir "warehouse.sql") $OutDir -Force
New-Item -ItemType Directory -Path (Join-Path $OutDir "mysql") -Force | Out-Null
Copy-Item (Join-Path $ProjectDir "mysql\init_migrations.sql") (Join-Path $OutDir "mysql") -Force
# 脚本文件
foreach ($script in @("setup.bat","start.bat","stop.bat","backup.bat","install_backup_task.bat","update.bat","安装说明.md")) {
    Copy-Item (Join-Path $ProjectDir $script) $OutDir -Force
}
New-Item -ItemType Directory -Path (Join-Path $OutDir "upload") -Force | Out-Null
New-Item -ItemType File -Path (Join-Path $OutDir "upload\.gitkeep") -Force | Out-Null

Write-Host "`n[4/4] 创建 ZIP 压缩包..."
$compressParams = @{
    Path = (Join-Path $OutDir "*")
    DestinationPath = $ZipPath
    Force = $true
}
try {
    Compress-Archive @compressParams
    Write-Host "       ZIP 已创建: $ZipName" -ForegroundColor Green
} catch {
    Write-Host "       [WARN] ZIP 创建失败，打包目录已生成: $OutDir" -ForegroundColor Yellow
}

# Calculate sizes
$jreSize = "{0:N0}" -f ((Get-ChildItem -Recurse (Join-Path $ProjectDir "jre") | Measure-Object -Property Length -Sum).Sum / 1MB)
$mdbSize = "{0:N0}" -f ((Get-ChildItem -Recurse (Join-Path $ProjectDir "mariadb") -Exclude "data" | Measure-Object -Property Length -Sum).Sum / 1MB)
$jarSize = "{0:N0}" -f ((Get-Item (Join-Path $ProjectDir "warehouse.jar")).Length / 1MB)

Write-Host "`n========================================" -ForegroundColor Cyan
Write-Host "  打包完成！" -ForegroundColor Cyan
Write-Host "========================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "  分发文件: $ZipPath"
Write-Host "  打包目录: $OutDir"
Write-Host "  ──────────────────────────────────────"
Write-Host "  资源构成: JRE($jreSize MB) + MariaDB($mdbSize MB) + jar($jarSize MB)"
Write-Host "  ──────────────────────────────────────"
Write-Host "  安装步骤:"
Write-Host "    1. 将 ZIP 复制到目标电脑"
Write-Host "    2. 解压到任意目录"
Write-Host "    3. 双击 setup.bat （仅首次需要）"
Write-Host "    4. 双击 start.bat （每次启动）"
Write-Host "    5. 可选: 双击 install_backup_task.bat 注册每日备份"
Write-Host "  ──────────────────────────────────────"
Write-Host "  管理员: admin / 密码: 123456"
Write-Host "  数据库端口: 3306 / 应用端口: 8081"
Write-Host "========================================" -ForegroundColor Cyan
Write-Host ""
pause