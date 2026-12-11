# 排班考勤管理系统 - Windows 本地一键启动
# 用法：
#   双击 start-local.bat（或在 PowerShell 里跑 .\start-local.ps1）
#   start-local.bat mysql        # 用 MySQL 模式（默认是 H2 演示模式，不用装数据库）
#   start-local.bat -SkipBuild   # 跳过重新打包，直接跑已有的 jar
#
# 默认 H2 演示模式：不用装 MySQL，数据存在 backend\data\attendance.mv.db
# MySQL 模式：先建库并执行 backend\src\main\resources\db\mysql\schema.sql，
#   再把 application.properties 里的数据库连接改成你自己的，再跑 start-local.bat mysql
param(
    [string]$Mode = "h2",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Root

Write-Host "==============================================" -ForegroundColor Cyan
Write-Host " 排班考勤管理系统 - 本地启动" -ForegroundColor Cyan
Write-Host "==============================================" -ForegroundColor Cyan

function Fail-With-Hint($msg, $hint) {
    Write-Host ""
    Write-Host "❌ $msg" -ForegroundColor Red
    if ($hint) { Write-Host "   $hint" -ForegroundColor Yellow }
    Write-Host ""
    Write-Host "按任意键退出..." -ForegroundColor Gray
    $null = $Host.UI.RawUI.ReadKey("NoEcho,IncludeKeyDown")
    exit 1
}

# ---------- 1. 检查必需工具 ----------
$java = Get-Command java -ErrorAction SilentlyContinue
if (-not $java) {
    Fail-With-Hint "没找到 java" "先装 JDK 17（推荐 Temurin）：https://adoptium.net/zh-CN/temurin/releases/?version=17 ，装完重开 PowerShell 再跑"
}
$javaVer = (& java -version 2>&1 | Out-String)
if ($javaVer -notmatch '"(1[7-9]|2\d)\.') {
    Write-Host "⚠️  java 版本看起来不是 17+，当前是：" -ForegroundColor Yellow
    Write-Host "   $($javaVer.Trim().Split("`n")[0])" -ForegroundColor Yellow
    Write-Host "   Spring Boot 3.3 需要 JDK 17 或更高，版本不对后端起不来" -ForegroundColor Yellow
}

$mvn = Get-Command mvn -ErrorAction SilentlyContinue
if ((-not $mvn) -and (-not $SkipBuild)) {
    Fail-With-Hint "没找到 mvn" "先装 Maven 3.9：https://maven.apache.org/download.cgi ，解压后把 bin 目录加到 PATH，装完重开 PowerShell 再跑"
}
$node = Get-Command node -ErrorAction SilentlyContinue
if (-not $node) {
    Fail-With-Hint "没找到 node" "先装 Node.js 20 LTS：https://nodejs.org/zh-cn ，装完重开 PowerShell 再跑"
}
$npm = Get-Command npm -ErrorAction SilentlyContinue
if (-not $npm) {
    Fail-With-Hint "没找到 npm" "Node.js 自带 npm，重装 Node.js 20 LTS：https://nodejs.org/zh-cn"
}
Write-Host "✔ java / mvn / node / npm 都找到了" -ForegroundColor Green

# ---------- 2. 端口占用检查 ----------
function Test-PortInUse($port) {
    $c = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue
    return ($null -ne $c)
}
$backendRunning = Test-PortInUse 8080
$frontendRunning = Test-PortInUse 5173
if ($backendRunning) { Write-Host "ℹ️  8080 端口已被占用，假定后端已经在跑，这次不重复启动" -ForegroundColor Yellow }
if ($frontendRunning) { Write-Host "ℹ️  5173 端口已被占用，假定前端已经在跑，这次不重复启动" -ForegroundColor Yellow }

# ---------- 3. 打包后端 ----------
$jarPath = Join-Path $Root "backend\target\attendance-system-1.0.0.jar"
if (-not $SkipBuild) {
    Write-Host ""
    Write-Host "正在打包后端（mvn -DskipTests package，第一次会下载依赖，稍等）..." -ForegroundColor Cyan
    Push-Location (Join-Path $Root "backend")
    & mvn -DskipTests package
    if ($LASTEXITCODE -ne 0) {
        Pop-Location
        Fail-With-Hint "后端打包失败" "看上面 mvn 的报错；常见原因是网络问题（公司内网代理）或 JDK 版本不对"
    }
    Pop-Location
    Write-Host "✔ 后端打包完成" -ForegroundColor Green
}
if (-not (Test-Path $jarPath)) {
    Fail-With-Hint "找不到后端 jar：$jarPath" "先跑一次 mvn -DskipTests package，或去掉 -SkipBuild 参数重新跑"
}

# ---------- 4. 启动后端 ----------
if (-not $backendRunning) {
    $profileArg = @()
    if ($Mode -eq "mysql") {
        Write-Host ""
        Write-Host "MySQL 模式：请确认已建库 attendance、已执行 db\mysql\schema.sql，" -ForegroundColor Yellow
        Write-Host "且 application.properties 里的数据库地址/用户名/密码已改成你自己的" -ForegroundColor Yellow
    } else {
        $profileArg = @("--spring.profiles.active=h2")
        Write-Host ""
        Write-Host "H2 演示模式：不用装 MySQL，数据存在 backend\data\attendance.mv.db" -ForegroundColor Cyan
    }
    Write-Host "正在启动后端（新窗口，端口 8080）..." -ForegroundColor Cyan
    $backendArgs = @("-jar", "target\attendance-system-1.0.0.jar") + $profileArg
    Start-Process -FilePath "java" -ArgumentList $backendArgs -WorkingDirectory (Join-Path $Root "backend")
}

# ---------- 5. 启动前端 ----------
if (-not $frontendRunning) {
    if (-not (Test-Path (Join-Path $Root "frontend\node_modules"))) {
        Write-Host "正在安装前端依赖（npm install，第一次稍等）..." -ForegroundColor Cyan
        Push-Location (Join-Path $Root "frontend")
        & npm install
        if ($LASTEXITCODE -ne 0) {
            Pop-Location
            Fail-With-Hint "前端依赖安装失败" "看上面 npm 的报错；可试试换淘宝镜像：npm config set registry https://registry.npmmirror.com"
        }
        Pop-Location
    }
    Write-Host "正在启动前端（新窗口，端口 5173）..." -ForegroundColor Cyan
    Start-Process -FilePath "npm.cmd" -ArgumentList @("run", "dev") -WorkingDirectory (Join-Path $Root "frontend")
}

# ---------- 6. 等后端端口起来，打开浏览器 ----------
Write-Host "等后端启动（最多 90 秒）..." -ForegroundColor Cyan
$up = $false
for ($i = 0; $i -lt 45; $i++) {
    Start-Sleep -Seconds 2
    try {
        $tcp = New-Object System.Net.Sockets.TcpClient
        $ar = $tcp.BeginConnect("127.0.0.1", 8080, $null, $null)
        if ($ar.AsyncWaitHandle.WaitOne(1000)) {
            $tcp.EndConnect($ar)
            $tcp.Close()
            $up = $true
            break
        }
        $tcp.Close()
    } catch {
        # 还没起来，继续等
    }
}
if ($up) {
    Write-Host "✔ 后端已就绪，正在打开浏览器..." -ForegroundColor Green
} else {
    Write-Host "⚠️  90 秒后 8080 端口还没响应，请看后端窗口的日志再决定" -ForegroundColor Yellow
}
Start-Process "http://localhost:5173"

Write-Host ""
Write-Host "==============================================" -ForegroundColor Cyan
Write-Host " 启动完成！浏览器应已打开 http://localhost:5173" -ForegroundColor Green
Write-Host " 演示账号：admin / admin123（管理员）" -ForegroundColor Cyan
Write-Host " 登录后点仪表盘的“一键生成演示数据”，就有 8 名员工、排班和打卡数据可以试" -ForegroundColor Cyan
Write-Host " 停掉：直接关掉后端和前端那两个窗口即可" -ForegroundColor Gray
Write-Host "==============================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "按任意键关闭本窗口（后端和前端会继续跑）..." -ForegroundColor Gray
$null = $Host.UI.RawUI.ReadKey("NoEcho,IncludeKeyDown")
