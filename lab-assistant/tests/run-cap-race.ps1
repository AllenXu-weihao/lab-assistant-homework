$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080"
$mysql = "C:\Users\Xander\tools\mysql\bin\mysql.exe"
$hash = '$2a$10$YQbVVtz5OWUMO7e3wzKdcO5sQqtHWY/yKwKaV8WWms8W1z1XVUgbO'
$sqlPath = Join-Path $env:TEMP "lab-race3.sql"
[System.IO.File]::WriteAllText($sqlPath, "INSERT INTO ``user`` (user_no, username, password_hash, role, training_status) SELECT 'U-loadrace3', 'loadrace3', '$hash', 'STUDENT', 'PASSED' FROM DUAL WHERE NOT EXISTS (SELECT 1 FROM ``user`` WHERE username='loadrace3');")
Start-Process -FilePath $mysql -ArgumentList @("-h","127.0.0.1","-ulab","-plabpass","lab_assistant") -RedirectStandardInput $sqlPath -Wait -NoNewWindow | Out-Null

function RedisRaw([byte[]]$payload) {
    $client = New-Object System.Net.Sockets.TcpClient("127.0.0.1", 6379)
    $stream = $client.GetStream()
    $stream.Write($payload, 0, $payload.Length)
    $ms = New-Object System.IO.MemoryStream
    $buf = New-Object byte[] 8192
    do {
        $n = $stream.Read($buf, 0, $buf.Length)
        if ($n -le 0) { break }
        $ms.Write($buf, 0, $n)
    } while ($stream.DataAvailable)
    $client.Close()
    return $ms.ToArray()
}
function RedisGet([string]$key) {
    $body = "*2`r`n`$3`r`nGET`r`n`$$($key.Length)`r`n$key`r`n"
    $raw = [Text.Encoding]::UTF8.GetString((RedisRaw ([Text.Encoding]::UTF8.GetBytes($body))))
    $nl = $raw.IndexOf("`n")
    $len = [int]$raw.Substring(1, $nl - 1).Trim()
    return $raw.Substring($nl + 1, $len)
}
function RedisSet([string]$key, [string]$value) {
    $body = "*5`r`n`$3`r`nSET`r`n`$$($key.Length)`r`n$key`r`n`$$($value.Length)`r`n$value`r`n`$2`r`nEX`r`n`$3`r`n300`r`n"
    [void](RedisRaw ([Text.Encoding]::UTF8.GetBytes($body)))
}

$login = Invoke-RestMethod -Method Post -Uri "$base/api/auth/login" -ContentType "application/json" -Body '{"username":"loadrace3","password":"Lab@123456"}'
$token = $login.token
$bodyFile = Join-Path $env:TEMP "lab-race3-body.json"
$outFile = Join-Path $env:TEMP "lab-race3-prep.json"
[System.IO.File]::WriteAllText($bodyFile, '{"labCode":"LAB-C205","start":"2026-12-11T09:00:00","hours":1,"people":1}')
$status = & curl.exe -s -o $outFile -w "%{http_code}" -X POST -H "Authorization: Bearer $token" -H "Content-Type: application/json" --data-binary "@$bodyFile" "$base/api/actions/reservations"
$prep = [System.IO.File]::ReadAllText($outFile) | ConvertFrom-Json
Write-Output "PREP $status $($prep.code)"
$json = RedisGet ("agent:action:" + $prep.actionId)
$ids = @($prep.actionId)
foreach ($hour in 10, 11) {
    $id = [guid]::NewGuid().ToString()
    $start = "2026-12-11T{0:D2}:00:00" -f $hour
    $end = "2026-12-11T{0:D2}:00:00" -f ($hour + 1)
    $copy = $json.Replace('"start":"2026-12-11T09:00:00","end":"2026-12-11T10:00:00"', ('"start":"' + $start + '","end":"' + $end + '"'))
    RedisSet ("agent:action:" + $id) $copy
    $ids += $id
}
$pool = [runspacefactory]::CreateRunspacePool(1, 3)
$pool.Open()
$jobs = @()
foreach ($id in $ids) {
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript({
        param($baseUrl, $token, $actionId)
        $out = Join-Path $env:TEMP ("lab-r3-" + [guid]::NewGuid().ToString("N") + ".json")
        $status = & curl.exe -s -o $out -w "%{http_code}" -X POST -H "Authorization: Bearer $token" -H "Content-Type: application/json" --data-binary "{}" ($baseUrl + "/api/actions/" + $actionId + "/confirm")
        $parsed = [System.IO.File]::ReadAllText($out) | ConvertFrom-Json
        [pscustomobject]@{ status = [string]$status; code = [string]$parsed.code }
    }).AddArgument($base).AddArgument($token).AddArgument($id)
    $jobs += [pscustomobject]@{ pipe = $ps; handle = $ps.BeginInvoke() }
}
$codes = @()
foreach ($job in $jobs) {
    $row = $job.pipe.EndInvoke($job.handle)
    $codes += [string]$row.code
    Write-Output "RACE $($row.status) $($row.code)"
    $job.pipe.Dispose()
}
$pool.Close()
$ok = @($codes | Where-Object { $_ -eq "OK" }).Count
$quota = @($codes | Where-Object { $_ -eq "RESERVATION_QUOTA_EXCEEDED" }).Count
Write-Output "SUMMARY ok=$ok quota=$quota"
