# 在这台 Windows 上启动实验室助手。MySQL 和 Redis 用本机已安装的程序，不启动 Docker。
# 用法：在 PowerShell 里执行
#   powershell -ExecutionPolicy Bypass -File deploy\start-windows.ps1

$ErrorActionPreference = 'Stop'

$MysqlHome = 'C:\Users\Xander\tools\mysql'
$MysqlData = 'C:\Users\Xander\tools\mysql-data'
$JdkHome = 'C:\Users\Xander\tools\jdk-21'
$MavenBin = 'C:\Users\Xander\tools\maven\bin'
$RedisExe = ''
$NodeHome = ''
$MachineFile = Join-Path $PSScriptRoot 'machine.local.ps1'
if (Test-Path -LiteralPath $MachineFile) { . $MachineFile }
$ResultsFile = Join-Path $PSScriptRoot 'results.local.ps1'
if (Test-Path -LiteralPath $ResultsFile) { . $ResultsFile }
if ($NodeHome -and (Test-Path -LiteralPath $NodeHome)) {
    $env:Path = "$NodeHome;" + $env:Path
}

$Lab = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Backend = Join-Path $Lab 'backend'
$Frontend = Join-Path $Lab 'frontend'

function Test-Listening([int] $Port) {
    $hit = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    return $null -ne $hit
}

function Wait-Url([string] $Url, [int] $Seconds) {
    $deadline = (Get-Date).AddSeconds($Seconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($response.StatusCode -ge 200 -and $response.StatusCode -lt 500) {
                return $true
            }
        } catch {
            Start-Sleep -Seconds 2
        }
    }
    return $false
}

if (-not (Test-Listening 3306)) {
    $mysqld = Join-Path $MysqlHome 'bin\mysqld.exe'
    $ini = Join-Path $MysqlHome 'my.ini'
    if (-not (Test-Path $mysqld)) {
        throw "找不到 MySQL：$mysqld。请先改脚本顶部的 MysqlHome。"
    }
    Start-Process -FilePath $mysqld -ArgumentList "--defaults-file=$ini","--console" -WindowStyle Minimized
    $ready = $false
    foreach ($i in 1..30) {
        if (Test-Listening 3306) { $ready = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { throw 'MySQL 没有在 3306 端口起来。' }
}
Write-Output 'MySQL 3306 已在监听'

if (-not (Test-Listening 6379)) {
    $redis = Get-Service -ErrorAction SilentlyContinue | Where-Object { $_.Name -match 'redis' -or $_.DisplayName -match 'redis' }
    if ($redis) {
        Start-Service $redis.Name
    }
    if (-not (Test-Listening 6379) -and $RedisExe -and (Test-Path -LiteralPath $RedisExe)) {
        Start-Process -FilePath $RedisExe -WindowStyle Minimized
        foreach ($i in 1..15) {
            if (Test-Listening 6379) { break }
            Start-Sleep -Seconds 1
        }
    }
    if (-not (Test-Listening 6379)) {
        throw 'Redis 没有在 6379 端口起来。请先安装并启动本机 Redis，或运行 deploy\check-and-deploy.ps1。'
    }
}
Write-Output 'Redis 6379 已在监听'

if (-not (Test-Listening 8080)) {
    if (-not (Test-Path (Join-Path $JdkHome 'bin\java.exe'))) {
        throw "找不到 JDK：$JdkHome"
    }
    $launcher = Join-Path $env:TEMP "lab-assistant-backend.ps1"
    $launcherBody = @"
`$env:JAVA_HOME = '$JdkHome'
`$env:Path = '$JdkHome\bin;$MavenBin;' + `$env:Path
Set-Location '$Backend'
mvn -q spring-boot:run
"@
    [System.IO.File]::WriteAllText($launcher, $launcherBody, (New-Object System.Text.UTF8Encoding $false))
    $backendStart = New-Object System.Diagnostics.ProcessStartInfo
    $backendStart.FileName = "powershell.exe"
    $backendStart.Arguments = "-NoExit -ExecutionPolicy Bypass -File `"$launcher`""
    $backendStart.UseShellExecute = $false
    $backendStart.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Minimized
    [void][System.Diagnostics.Process]::Start($backendStart)
    if (-not (Wait-Url 'http://127.0.0.1:8080/api/health' 120)) {
        throw '后端 120 秒内没有通过 /api/health。看最小化的 PowerShell 窗口里的 Maven 输出。'
    }
}
Write-Output '后端 8080 已在监听'

if (-not (Test-Listening 5173)) {
    if (-not (Test-Path (Join-Path $Frontend 'node_modules'))) {
        Push-Location $Frontend
        npm install
        Pop-Location
    }
    Start-Process -FilePath 'powershell.exe' -ArgumentList '-NoExit', '-Command', "Set-Location '$Frontend'; npm run dev" -WindowStyle Minimized
    if (-not (Wait-Url 'http://127.0.0.1:5173/' 60)) {
        throw '前端没有在 5173 起来。'
    }
}
Write-Output '前端 5173 已在监听'
Write-Output ''
Write-Output '打开 http://127.0.0.1:5173/'
Write-Output '学生 student01 / Lab@123456    未培训 student02    管理员 admin01'
Write-Output '演示步骤见 docs\demo.md'
Write-Output '没有配置 OPENAI_COMPAT_API_KEY 时，知识库索引和模型选工具不会运行。预约按钮不依赖密钥。'
