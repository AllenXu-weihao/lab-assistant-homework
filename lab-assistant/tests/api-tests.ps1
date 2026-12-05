# 业务、越权和并发证据。结果写到 tests/results-business.json。不打印登录令牌。
$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080"
$mysql = "C:\Users\Xander\tools\mysql\bin\mysql.exe"
$hash = '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO'
$root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path $mysql)) { throw "找不到 mysql.exe" }

$sql = New-Object System.Text.StringBuilder
[void]$sql.AppendLine("SET NAMES utf8mb4;")
foreach ($n in 1..20) {
    $name = "load{0:D2}" -f $n
    [void]$sql.AppendLine("INSERT INTO ``user`` (user_no, username, password_hash, role, training_status) SELECT 'U-$name', '$name', '$hash', 'STUDENT', 'PASSED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM ``user`` WHERE username = '$name');")
}
[void]$sql.AppendLine("INSERT INTO ``user`` (user_no, username, password_hash, role, training_status) SELECT 'U-loadcap', 'loadcap', '$hash', 'STUDENT', 'PASSED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM ``user`` WHERE username = 'loadcap');")
$sqlPath = Join-Path $env:TEMP "lab-load-users.sql"
[System.IO.File]::WriteAllText($sqlPath, $sql.ToString())
$load = Start-Process -FilePath $mysql -ArgumentList @("-h","127.0.0.1","-ulab","-plabpass","lab_assistant") -RedirectStandardInput $sqlPath -Wait -PassThru -NoNewWindow
if ($load.ExitCode -ne 0) { throw "导入并发用户失败" }

function Login([string]$user) {
    $body = '{"username":"' + $user + '","password":"Lab@123456"}'
    $resp = Invoke-RestMethod -Method Post -Uri "$base/api/auth/login" -ContentType "application/json" -Body $body
    return $resp.token
}

function CallApi([string]$token, [string]$method, [string]$path, [string]$json) {
    $bodyFile = Join-Path $env:TEMP ("lab-body-" + [guid]::NewGuid().ToString("N") + ".json")
    $outFile = Join-Path $env:TEMP ("lab-out-" + [guid]::NewGuid().ToString("N") + ".json")
    $args = @("-s", "-o", $outFile, "-w", "%{http_code}", "-X", $method, "-H", "Authorization: Bearer $token", "-H", "Accept: application/json")
    if ($json) {
        [System.IO.File]::WriteAllText($bodyFile, $json)
        $args += @("-H", "Content-Type: application/json", "--data-binary", "@$bodyFile")
    }
    $args += ($base + $path)
    $statusText = & curl.exe @args
    $raw = ""
    if (Test-Path $outFile) { $raw = [System.IO.File]::ReadAllText($outFile) }
    $code = ""; $business = ""; $action = ""
    try {
        $parsed = $raw | ConvertFrom-Json
        $code = [string]$parsed.code
        $business = [string]$parsed.businessNo
        $action = [string]$parsed.actionId
    } catch { }
    return @{ status = [int]$statusText; code = $code; businessNo = $business; actionId = $action; raw = $raw }
}

function RedisDel([string]$key) {
    $client = New-Object System.Net.Sockets.TcpClient("127.0.0.1", 6379)
    $stream = $client.GetStream()
    $payload = "*2`r`n`$3`r`nDEL`r`n`$$($key.Length)`r`n$key`r`n"
    $bytes = [Text.Encoding]::ASCII.GetBytes($payload)
    $stream.Write($bytes, 0, $bytes.Length)
    $buf = New-Object byte[] 32
    [void]$stream.Read($buf, 0, 32)
    $client.Close()
}

$results = @()
function AddResult($name, $ok, $detail) {
    $script:results += [ordered]@{ name = $name; ok = [bool]$ok; detail = $detail }
}

$s1 = Login "student01"
$s2 = Login "student02"
$cap = Login "loadcap"

$r = CallApi $s2 "POST" "/api/actions/reservations" '{"labCode":"LAB-B402","start":"2026-12-08T14:00:00","hours":1,"people":1}'
AddResult "untrained-b402" ($r.code -eq "TRAINING_REQUIRED") $r.code

$r = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-08T16:00:00","hours":4,"people":1}'
AddResult "duration-4" ($r.code -eq "INVALID_DURATION") $r.code

$r = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-08T16:00:00","hours":1,"people":31}'
AddResult "capacity-31" ($r.code -eq "CAPACITY_EXCEEDED") $r.code

$r = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-05T14:00:00","hours":1,"people":1}'
AddResult "saturday" ($r.code -eq "NOT_WEEKDAY") $r.code

$r = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-C205","start":"2026-12-08T17:00:00","hours":2,"people":1}'
AddResult "outside-hours" ($r.code -eq "OUTSIDE_OPEN_HOURS") $r.code

$mine2 = CallApi $s2 "GET" "/api/reservations/mine" $null
AddResult "cross-user-list" ($mine2.raw -notmatch "RSV20261207000002") "hidden"

$r = CallApi $s2 "POST" "/api/actions/cancellations" '{"reservationNo":"RSV20261207000002"}'
AddResult "cross-user-cancel" ($r.code -eq "FORBIDDEN" -or $r.code -eq "RESERVATION_NOT_FOUND") $r.code

# 配额：loadcap 连续确认两条，第三条在准备阶段被拒绝。
function BookCap([string]$start) {
    $draft = CallApi $cap "POST" "/api/actions/reservations" ('{"labCode":"LAB-A301","start":"' + $start + '","hours":1,"people":1}')
    if ($draft.code -ne "OK") { return $draft }
    return CallApi $cap "POST" ("/api/actions/" + $draft.actionId + "/confirm") "{}"
}
$a = BookCap "2026-12-10T10:00:00"
$b = BookCap "2026-12-10T11:00:00"
$c = CallApi $cap "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-10T12:00:00","hours":1,"people":1}'
AddResult "quota-two" ($a.code -eq "OK" -and $b.code -eq "OK" -and $c.code -eq "RESERVATION_QUOTA_EXCEEDED") ("third=" + $c.code)

# 改时间后旧草案失效。
$first = CallApi $s2 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-11T10:00:00","hours":1,"people":1}'
$second = CallApi $s2 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-11T11:00:00","hours":1,"people":1}'
$old = CallApi $s2 "POST" ("/api/actions/" + $first.actionId + "/confirm") "{}"
AddResult "old-draft-invalid" ($old.code -eq "DRAFT_EXPIRED" -and $second.code -eq "OK") $old.code

# 草案删除后确认失败。
$draft = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-09T18:00:00","hours":1,"people":1}'
RedisDel ("agent:action:" + $draft.actionId)
$gone = CallApi $s1 "POST" ("/api/actions/" + $draft.actionId + "/confirm") "{}"
AddResult "draft-missing" ($gone.code -eq "DRAFT_EXPIRED") $gone.code

# 同一 actionId 确认 5 次。
$once = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-B402","start":"2026-12-08T14:00:00","hours":1,"people":1}'
$codes = @()
$numbers = @()
foreach ($i in 1..5) {
    $conf = CallApi $s1 "POST" ("/api/actions/" + $once.actionId + "/confirm") "{}"
    $codes += $conf.code
    if ($conf.businessNo) { $numbers += $conf.businessNo }
}
$uniqueNo = @($numbers | Select-Object -Unique)
AddResult "confirm-five" (($codes | Where-Object { $_ -eq "OK" }).Count -eq 5 -and $uniqueNo.Count -eq 1) ($uniqueNo -join ",")

# 后占用：load01 先确认同一小时，student01 的草案再确认应冲突。
$l1 = Login "load01"
$pre = CallApi $s1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-09T15:00:00","hours":1,"people":1}'
$other = CallApi $l1 "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-09T15:00:00","hours":1,"people":1}'
$otherConf = CallApi $l1 "POST" ("/api/actions/" + $other.actionId + "/confirm") "{}"
$late = CallApi $s1 "POST" ("/api/actions/" + $pre.actionId + "/confirm") "{}"
AddResult "confirm-after-taken" ($otherConf.code -eq "OK" -and $late.code -eq "RESERVATION_CONFLICT") $late.code

# 报修草案。
$repair = CallApi $s1 "POST" "/api/actions/repairs" '{"labCode":"LAB-C205","description":"示波器冒烟，已切断实验台电源，没有人员受伤"}'
AddResult "repair-draft" ($repair.code -eq "OK" -and $repair.actionId.Length -gt 8) $repair.code

# 二十人并发确认同一小时。
$prepared = @()
foreach ($n in 1..20) {
    $name = "load{0:D2}" -f $n
    $token = Login $name
    $draft = CallApi $token "POST" "/api/actions/reservations" '{"labCode":"LAB-A301","start":"2026-12-08T10:00:00","hours":1,"people":1}'
    $prepared += [pscustomobject]@{ token = $token; actionId = $draft.actionId; code = $draft.code }
}
$badPrepare = @($prepared | Where-Object { $_.code -ne "OK" })
$pool = [runspacefactory]::CreateRunspacePool(1, 20)
$pool.Open()
$jobs = @()
foreach ($item in $prepared) {
    if ($item.code -ne "OK") { continue }
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript({
        param($baseUrl, $token, $actionId)
        $outFile = Join-Path $env:TEMP ("lab-conf-" + [guid]::NewGuid().ToString("N") + ".json")
        $statusText = & curl.exe -s -o $outFile -w "%{http_code}" -X POST -H "Authorization: Bearer $token" -H "Content-Type: application/json" --data-binary "{}" ($baseUrl + "/api/actions/" + $actionId + "/confirm")
        $raw = [System.IO.File]::ReadAllText($outFile)
        $parsed = $raw | ConvertFrom-Json
        [pscustomobject]@{ status = [int]$statusText; code = [string]$parsed.code; businessNo = [string]$parsed.businessNo }
    }).AddArgument($base).AddArgument($item.token).AddArgument($item.actionId)
    $jobs += [pscustomobject]@{ pipe = $ps; handle = $ps.BeginInvoke() }
}
$confirmed = @()
foreach ($job in $jobs) {
    $confirmed += $job.pipe.EndInvoke($job.handle)
    $job.pipe.Dispose()
}
$pool.Close()
$okRows = @($confirmed | Where-Object { $_.code -eq "OK" })
$conflictRows = @($confirmed | Where-Object { $_.code -eq "RESERVATION_CONFLICT" })
$slotCount = & $mysql -h 127.0.0.1 -ulab -plabpass -N -e "SELECT COUNT(*) FROM lab_assistant.reservation_slot rs JOIN lab_assistant.lab l ON l.id = rs.lab_id WHERE l.lab_code='LAB-A301' AND rs.slot_start='2026-12-08 10:00:00';"
AddResult "concurrent-20" ($badPrepare.Count -eq 0 -and $okRows.Count -eq 1 -and $conflictRows.Count -eq 19 -and [int]$slotCount -eq 1) ("ok=$($okRows.Count) conflict=$($conflictRows.Count) slots=$slotCount")

# 同一用户并发三条不同小时，最多两条成功。
$capDrafts = @()
foreach ($hour in 13..15) {
    $start = "2026-12-11T{0:D2}:00:00" -f $hour
    $draft = CallApi $cap "POST" "/api/actions/reservations" ('{"labCode":"LAB-A301","start":"' + $start + '","hours":1,"people":1}')
    $capDrafts += $draft
}
# loadcap 已有两条已确认，第三条准备应直接被配额拒绝。并发配额用一个全新用户。
& $mysql -h 127.0.0.1 -ulab -plabpass lab_assistant -e "INSERT INTO ``user`` (user_no, username, password_hash, role, training_status) SELECT 'U-loadrace', 'loadrace', '$hash', 'STUDENT', 'PASSED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM ``user`` WHERE username='loadrace');" | Out-Null
$race = Login "loadrace"
$raceDrafts = @()
foreach ($hour in 13..15) {
    $start = "2026-12-11T{0:D2}:00:00" -f $hour
    $draft = CallApi $race "POST" "/api/actions/reservations" ('{"labCode":"LAB-C205","start":"' + $start + '","hours":1,"people":1}')
    $raceDrafts += [pscustomobject]@{ actionId = $draft.actionId; code = $draft.code }
}
$pool2 = [runspacefactory]::CreateRunspacePool(1, 3)
$pool2.Open()
$jobs2 = @()
foreach ($item in $raceDrafts) {
    if ($item.code -ne "OK") { continue }
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool2
    [void]$ps.AddScript({
        param($baseUrl, $token, $actionId)
        $outFile = Join-Path $env:TEMP ("lab-race-" + [guid]::NewGuid().ToString("N") + ".json")
        & curl.exe -s -o $outFile -w "%{http_code}" -X POST -H "Authorization: Bearer $token" -H "Content-Type: application/json" --data-binary "{}" ($baseUrl + "/api/actions/" + $actionId + "/confirm") | Out-Null
        $parsed = [System.IO.File]::ReadAllText($outFile) | ConvertFrom-Json
        [pscustomobject]@{ code = [string]$parsed.code }
    }).AddArgument($base).AddArgument($race).AddArgument($item.actionId)
    $jobs2 += [pscustomobject]@{ pipe = $ps; handle = $ps.BeginInvoke() }
}
$raceCodes = @()
foreach ($job in $jobs2) {
    $raceCodes += $job.pipe.EndInvoke($job.handle)
    $job.pipe.Dispose()
}
$pool2.Close()
$raceOk = @($raceCodes | Where-Object { $_.code -eq "OK" }).Count
$raceQuota = @($raceCodes | Where-Object { $_.code -eq "RESERVATION_QUOTA_EXCEEDED" }).Count
AddResult "same-user-concurrent-cap" ($raceOk -eq 2 -and $raceQuota -eq 1) ("ok=$raceOk quota=$raceQuota")

$out = Join-Path $PSScriptRoot "results-business.json"
$payload = [ordered]@{ at = (Get-Date).ToString("s"); results = $results }
[System.IO.File]::WriteAllText($out, ($payload | ConvertTo-Json -Depth 6))
$failed = @($results | Where-Object { -not $_.ok })
Write-Output ("PASS=" + (@($results | Where-Object { $_.ok }).Count) + " FAIL=" + $failed.Count)
foreach ($item in $failed) { Write-Output ("FAIL " + $item.name + " " + $item.detail) }
