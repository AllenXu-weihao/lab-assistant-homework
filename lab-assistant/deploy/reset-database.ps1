# 清空并重建 lab_assistant。会删掉已有预约。只在要恢复到种子数据时运行。
$ErrorActionPreference = 'Stop'
$Mysql = 'C:\Users\Xander\tools\mysql\bin\mysql.exe'
$Lab = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
if (-not (Test-Path $Mysql)) { throw "找不到 $Mysql" }
function Import-Sql([string] $File) {
    $args = @('--default-character-set=utf8mb4', '-h', '127.0.0.1', '-ulab', '-plabpass', 'lab_assistant')
    $inputFile = Get-Item -LiteralPath $File
    Start-Process -FilePath $Mysql -ArgumentList $args -RedirectStandardInput $inputFile.FullName -Wait -NoNewWindow
}
Import-Sql (Join-Path $Lab 'database\schema.sql')
Import-Sql (Join-Path $Lab 'database\seed.sql')
Write-Output '数据库已恢复到种子数据：student01、student02、admin01，三间实验室，没有预约。'
