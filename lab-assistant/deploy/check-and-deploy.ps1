# 检查换电脑所需的工具链。-Deploy 在全部通过后初始化数据库并启动。
# 只检查：powershell -ExecutionPolicy Bypass -File deploy\check-and-deploy.ps1 -Check
# 部署：  powershell -ExecutionPolicy Bypass -File deploy\check-and-deploy.ps1 -Deploy

param(
    [switch]$Check,
    [switch]$Deploy
)

$ErrorActionPreference = "Stop"
$Lab = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

function Test-Console {
    try { return -not [Console]::IsInputRedirected } catch { return $false }
}

if (-not $Check -and -not $Deploy) {
    if (Test-Console) {
        Write-Output "1  只检查工具链"
        Write-Output "2  检查通过后部署"
        $choice = Read-Host "输入 1 或 2"
        if ($choice -eq "2") { $Deploy = $true } else { $Check = $true }
    } else {
        $Check = $true
    }
}

function Add-Candidate([System.Collections.Generic.List[string]]$list, [string]$path) {
    if ([string]::IsNullOrWhiteSpace($path)) { return }
    if (-not $list.Contains($path)) { [void]$list.Add($path) }
}

function Get-CommandPath([string]$name) {
    $cmd = Get-Command $name -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($cmd) { return [string]$cmd.Source }
    return ""
}

function Add-Under([System.Collections.Generic.List[string]]$list, [string]$root, [string]$leaf) {
    if (-not (Test-Path -LiteralPath $root)) { return }
    $direct = Join-Path $root $leaf
    if (Test-Path -LiteralPath $direct) { Add-Candidate $list $direct }
    Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue | ForEach-Object {
        $hit = Join-Path $_.FullName $leaf
        if (Test-Path -LiteralPath $hit) { Add-Candidate $list $hit }
        Get-ChildItem -LiteralPath $_.FullName -Directory -ErrorAction SilentlyContinue | ForEach-Object {
            $nested = Join-Path $_.FullName $leaf
            if (Test-Path -LiteralPath $nested) { Add-Candidate $list $nested }
        }
    }
}

$javaCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $javaCandidates (Join-Path $env:JAVA_HOME "bin\java.exe")
Add-Candidate $javaCandidates (Get-CommandPath "java")
Add-Candidate $javaCandidates "C:\Users\Xander\tools\jdk-21\bin\java.exe"
foreach ($root in @("C:\Program Files\Java", "C:\Program Files\Microsoft", "C:\Program Files\Eclipse Adoptium")) {
    Add-Under $javaCandidates $root "bin\java.exe"
}

$mvnCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $mvnCandidates (Get-CommandPath "mvn")
Add-Candidate $mvnCandidates "C:\Users\Xander\tools\maven\bin\mvn.cmd"
Add-Under $mvnCandidates "C:\Program Files\Apache" "bin\mvn.cmd"

$mysqlCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $mysqlCandidates (Get-CommandPath "mysql")
Add-Candidate $mysqlCandidates "C:\Users\Xander\tools\mysql\bin\mysql.exe"
Add-Under $mysqlCandidates "C:\Program Files\MySQL" "bin\mysql.exe"

$mysqldCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $mysqldCandidates "C:\Users\Xander\tools\mysql\bin\mysqld.exe"
Add-Under $mysqldCandidates "C:\Program Files\MySQL" "bin\mysqld.exe"

$redisCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $redisCandidates (Get-CommandPath "redis-server")
Add-Under $redisCandidates "C:\Program Files" "redis-server.exe"
Add-Under $redisCandidates "C:\Users\Xander\tools" "redis-server.exe"

$nodeCandidates = New-Object System.Collections.Generic.List[string]
Add-Candidate $nodeCandidates (Get-CommandPath "node")
Get-ChildItem "C:\Program Files\nodejs" -Filter node.exe -ErrorAction SilentlyContinue |
    ForEach-Object { Add-Candidate $nodeCandidates $_.FullName }

function Invoke-Captured([string]$exe, [string[]]$argList) {
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $exe
    $psi.Arguments = ($argList -join " ")
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $out = $proc.StandardOutput.ReadToEnd()
    $err = $proc.StandardError.ReadToEnd()
    $proc.WaitForExit()
    return ($out + "`n" + $err)
}

function Get-Major([string]$text) {
    if ($text -match 'version "(?<n>\d+)') { return [int]$Matches.n }
    if ($text -match 'v(?<n>\d+)\.') { return [int]$Matches.n }
    if ($text -match 'Ver (?<n>\d+)\.') { return [int]$Matches.n }
    if ($text -match 'Apache Maven (?<n>\d+)\.') { return [int]$Matches.n }
    return -1
}

function Test-Port([int]$port) {
    $hit = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    return $null -ne $hit
}

$report = New-Object System.Collections.Generic.List[object]
$ok = $true
$javaHome = ""
$mavenBin = ""
$mysqlExe = ""
$mysqldExe = ""
$mysqlHome = ""
$redisExe = ""
$nodeHome = ""

foreach ($exe in $javaCandidates) {
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    $text = Invoke-Captured $exe @("-version")
    $major = Get-Major $text
    if ($major -ge 21) {
        $javaHome = Split-Path (Split-Path $exe -Parent) -Parent
        $report.Add([pscustomobject]@{ name = "JDK"; pass = $true; detail = "主版本 $major  $javaHome" })
        break
    }
}
if (-not $javaHome) {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "JDK"; pass = $false; detail = "需要 21 或更高，未找到可用的 java.exe" })
}

foreach ($exe in $mvnCandidates) {
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    $text = Invoke-Captured $exe @("-version")
    if ((Get-Major $text) -ge 3) {
        $mavenBin = Split-Path $exe -Parent
        $report.Add([pscustomobject]@{ name = "Maven"; pass = $true; detail = $mavenBin })
        break
    }
}
if (-not $mavenBin) {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "Maven"; pass = $false; detail = "未找到 mvn" })
}

foreach ($exe in $mysqlCandidates) {
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    $text = Invoke-Captured $exe @("--version")
    $major = Get-Major $text
    if ($major -ge 8) {
        $mysqlExe = $exe
        $mysqlHome = Split-Path (Split-Path $exe -Parent) -Parent
        $report.Add([pscustomobject]@{ name = "MySQL 客户端"; pass = $true; detail = "主版本 $major  $mysqlExe" })
        break
    }
}
if (-not $mysqlExe) {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "MySQL 客户端"; pass = $false; detail = "需要 8.x 的 mysql.exe" })
}
foreach ($exe in $mysqldCandidates) {
    if (Test-Path -LiteralPath $exe) { $mysqldExe = $exe; break }
}

foreach ($exe in $nodeCandidates) {
    if (-not (Test-Path -LiteralPath $exe)) { continue }
    $text = Invoke-Captured $exe @("--version")
    $major = Get-Major $text
    if ($major -ge 18) {
        $nodeHome = Split-Path $exe -Parent
        $npm = Join-Path $nodeHome "npm.cmd"
        if (Test-Path -LiteralPath $npm) {
            $report.Add([pscustomobject]@{ name = "Node.js"; pass = $true; detail = "主版本 $major  $nodeHome" })
            break
        }
    }
}
if (-not $nodeHome) {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "Node.js"; pass = $false; detail = "需要 18 或更高，并且同目录有 npm.cmd" })
}

foreach ($exe in $redisCandidates) {
    if (Test-Path -LiteralPath $exe) { $redisExe = $exe; break }
}
$redisService = Get-Service -ErrorAction SilentlyContinue | Where-Object { $_.Name -match "redis" -or $_.DisplayName -match "redis" } | Select-Object -First 1
if ((Test-Port 6379) -or $redisExe -or $redisService) {
    $redisDetail = "端口 6379"
    if ($redisExe) { $redisDetail = $redisExe }
    elseif ($redisService) { $redisDetail = "Windows 服务 " + $redisService.Name }
    if (-not (Test-Port 6379)) { $redisDetail = "未监听，部署时将尝试启动。$redisDetail" }
    $report.Add([pscustomobject]@{ name = "Redis"; pass = $true; detail = $redisDetail })
} else {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "Redis"; pass = $false; detail = "6379 未监听，也没有 redis-server.exe 或 Redis 服务" })
}

if ((Test-Port 3306) -or $mysqldExe) {
    $mysqlDetail = "端口 3306 已在监听"
    if (-not (Test-Port 3306)) { $mysqlDetail = "未监听，部署时将尝试启动 $mysqldExe" }
    $report.Add([pscustomobject]@{ name = "MySQL 服务"; pass = $true; detail = $mysqlDetail })
} else {
    $ok = $false
    $report.Add([pscustomobject]@{ name = "MySQL 服务"; pass = $false; detail = "3306 未监听，也没有找到 mysqld.exe" })
}

Write-Output ""
Write-Output "工具链检查"
foreach ($row in $report) {
    $mark = "缺失"
    if ($row.pass) { $mark = "通过" }
    Write-Output ("[" + $mark + "] " + $row.name + "  " + $row.detail)
}

if (-not $ok) {
    Write-Output ""
    Write-Output "有缺失项，停止。脚本不会下载这些软件。"
    exit 2
}
if (-not $Deploy) {
    Write-Output ""
    Write-Output "检查通过。要建库并启动，再执行 -Deploy，或在菜单里选 2。"
    exit 0
}

function Wait-Port([int]$port, [int]$seconds) {
    foreach ($i in 1..$seconds) {
        if (Test-Port $port) { return $true }
        Start-Sleep -Seconds 1
    }
    return (Test-Port $port)
}

if (-not (Test-Port 3306)) {
    $ini = Join-Path $mysqlHome "my.ini"
    if (-not (Test-Path -LiteralPath $ini)) { throw "找不到 MySQL 配置：$ini" }
    Start-Process -FilePath $mysqldExe -ArgumentList "--defaults-file=$ini","--console" -WindowStyle Minimized
    if (-not (Wait-Port 3306 30)) { throw "MySQL 没有在 3306 起来" }
}
Write-Output "MySQL 3306 已在监听"

if (-not (Test-Port 6379)) {
    if ($redisService) { Start-Service $redisService.Name }
    if (-not (Test-Port 6379) -and $redisExe) { Start-Process -FilePath $redisExe -WindowStyle Minimized }
    if (-not (Wait-Port 6379 15)) { throw "Redis 没有在 6379 起来" }
}
Write-Output "Redis 6379 已在监听"

function Invoke-Mysql([string]$user, [string]$password, [string]$database, [string]$sql) {
    $argList = @("--default-character-set=utf8mb4", "-h", "127.0.0.1", "-u$user", "-p$password", "-N")
    if ($database) { $argList += $database }
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $mysqlExe
    $psi.Arguments = ($argList | ForEach-Object { if ($_ -match '\s') { '"' + $_ + '"' } else { $_ } }) -join " "
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $proc = [System.Diagnostics.Process]::Start($psi)
    $proc.StandardInput.Write($sql)
    $proc.StandardInput.Close()
    $out = $proc.StandardOutput.ReadToEnd()
    $err = $proc.StandardError.ReadToEnd()
    $proc.WaitForExit()
    return [pscustomobject]@{ code = $proc.ExitCode; out = $out.Trim(); err = $err }
}

function Import-SqlFile([string]$user, [string]$password, [string]$file) {
    $argList = @("--default-character-set=utf8mb4", "-h", "127.0.0.1", "-u$user", "-p$password", "lab_assistant")
    $proc = Start-Process -FilePath $mysqlExe -ArgumentList $argList -RedirectStandardInput $file -Wait -NoNewWindow -PassThru
    if ($proc.ExitCode -ne 0) { throw "导入失败：$file" }
}

$login = Invoke-Mysql "lab" "labpass" "lab_assistant" "SELECT 1"
if ($login.code -ne 0) {
    if (-not (Test-Console)) { throw "账号 lab 连不上，当前窗口不能询问管理员密码。请先建好 lab_assistant 和用户 lab。" }
    Write-Output "账号 lab 还不能连接。接下来用管理员创建数据库和用户，密码不写入文件。"
    $adminUser = Read-Host "MySQL 管理员账号（回车默认 root）"
    if ([string]::IsNullOrWhiteSpace($adminUser)) { $adminUser = "root" }
    $secure = Read-Host "管理员密码（不显示）" -AsSecureString
    $adminPassword = ""
    if ($secure.Length -gt 0) {
        $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
        try { $adminPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
        finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
    }
    $setup = @"
CREATE DATABASE IF NOT EXISTS lab_assistant CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER IF NOT EXISTS 'lab'@'127.0.0.1' IDENTIFIED BY 'labpass';
CREATE USER IF NOT EXISTS 'lab'@'localhost' IDENTIFIED BY 'labpass';
GRANT ALL PRIVILEGES ON lab_assistant.* TO 'lab'@'127.0.0.1';
GRANT ALL PRIVILEGES ON lab_assistant.* TO 'lab'@'localhost';
FLUSH PRIVILEGES;
"@
    $created = Invoke-Mysql $adminUser $adminPassword "" $setup
    if ($created.code -ne 0) { throw "管理员没有建成 lab 用户。" }
    $login = Invoke-Mysql "lab" "labpass" "lab_assistant" "SELECT 1"
    if ($login.code -ne 0) { throw "lab 用户创建后仍然无法连接。" }
}

$table = Invoke-Mysql "lab" "labpass" "" "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='lab_assistant' AND table_name='user'"
if ($table.out -eq "0") {
    Import-SqlFile "lab" "labpass" (Join-Path $Lab "database\schema.sql")
    Import-SqlFile "lab" "labpass" (Join-Path $Lab "database\seed.sql")
    Write-Output "已导入种子数据：三间实验室，student01、student02、admin01、engineer01。"
} else {
    Write-Output "user 表已经存在，跳过全量导入，保留现有预约。"
}
Import-SqlFile "lab" "labpass" (Join-Path $Lab "database\extend-collaboration.sql")
Write-Output "已核对实验协作表和 engineer01。"

$mysqlData = Join-Path $mysqlHome "data"
$iniPath = Join-Path $mysqlHome "my.ini"
if (Test-Path -LiteralPath $iniPath) {
    foreach ($line in [System.IO.File]::ReadAllLines($iniPath)) {
        if ($line -match '^\s*datadir\s*=\s*"?([^"#]+)"?\s*$') { $mysqlData = $Matches[1].Trim() }
    }
}
$machine = @"
`$MysqlHome = '$mysqlHome'
`$MysqlData = '$mysqlData'
`$JdkHome = '$javaHome'
`$MavenBin = '$mavenBin'
`$RedisExe = '$redisExe'
`$NodeHome = '$nodeHome'
"@
$machinePath = Join-Path $PSScriptRoot "machine.local.ps1"
[System.IO.File]::WriteAllText($machinePath, $machine, (New-Object System.Text.UTF8Encoding $true))
Write-Output "已写入 deploy\machine.local.ps1"

$env:JAVA_HOME = $javaHome
$env:Path = "$javaHome\bin;$mavenBin;$nodeHome;" + $env:Path
$frontendModules = Join-Path $Lab "frontend\node_modules"
if (-not (Test-Path -LiteralPath $frontendModules)) {
    Write-Output "正在安装前端依赖"
    Push-Location (Join-Path $Lab "frontend")
    & npm install
    if ($LASTEXITCODE -ne 0) { throw "npm install 失败" }
    Pop-Location
}

& (Join-Path $PSScriptRoot "start-windows.ps1")
