$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080"
$utf8 = New-Object System.Text.UTF8Encoding $false

function Login([string]$user) {
    $body = '{"username":"' + $user + '","password":"Lab@123456"}'
    $resp = Invoke-RestMethod -Method Post -Uri "$base/api/auth/login" -ContentType "application/json" -Body ([Text.Encoding]::UTF8.GetBytes($body))
    return [string]$resp.token
}
function CallApi([string]$token, [string]$method, [string]$path, [string]$json) {
    $out = Join-Path $env:TEMP ("lab-col-" + [guid]::NewGuid().ToString("N") + ".json")
    $curl = @("-s", "-o", $out, "-w", "%{http_code}", "-X", $method, "-H", "Authorization: Bearer $token", "-H", "Accept: application/json")
    if ($json) {
        $file = Join-Path $env:TEMP ("lab-colb-" + [guid]::NewGuid().ToString("N") + ".json")
        [System.IO.File]::WriteAllText($file, $json, $utf8)
        $curl += @("-H", "Content-Type: application/json", "--data-binary", "@$file")
    }
    $curl += ($base + $path)
    $status = & curl.exe @curl
    $raw = [System.IO.File]::ReadAllText($out, $utf8)
    $parsed = $null
    if ($raw) { $parsed = $raw | ConvertFrom-Json }
    return @{ status = [int]$status; body = $parsed; raw = $raw }
}

$student = Login "student01"
$mine = CallApi $student "GET" "/api/reservations/mine" $null
$reservationNo = ""
foreach ($row in @($mine.body)) {
    if ([string]$row.status -eq "CONFIRMED") { $reservationNo = [string]$row.reservationNo; break }
}
if (-not $reservationNo) { throw "student01 没有已确认预约，协作测试停住" }
$plan = '{"reservationNo":"' + $reservationNo + '","department":"材料学院","equipment":"示波器","principle":"观察方波沿","steps":"先断电再接线，记录波形"}'
$draft = CallApi $student "POST" "/api/actions/experiment-plans" $plan
$confirmed = CallApi $student "POST" ("/api/actions/" + $draft.body.actionId + "/confirm") "{}"
$view = CallApi $student "GET" ("/api/collaborations?reservationNo=" + [uri]::EscapeDataString($reservationNo)) $null
$other = Login "student02"
$hidden = CallApi $other "GET" ("/api/collaborations?reservationNo=" + [uri]::EscapeDataString($reservationNo)) $null
$engineer = Login "engineer01"
$queue = CallApi $engineer "GET" "/api/engineer/plans" $null
$queueHit = $false
foreach ($row in @($queue.body)) {
    if ([string]$row.reservationNo -eq $reservationNo) { $queueHit = $true }
}
$resultDraft = CallApi $student "POST" "/api/actions/results" ('{"reservationNo":"' + $reservationNo + '","title":"波形记录","summary":"方波沿已保存，双方可看"}')
$result = CallApi $student "POST" ("/api/actions/" + $resultDraft.body.actionId + "/confirm") "{}"
$shared = CallApi $engineer "GET" ("/api/collaborations?reservationNo=" + [uri]::EscapeDataString($reservationNo)) $null
$stored = @($shared.body.results) | Select-Object -Last 1
$pass = ($confirmed.body.code -eq "OK") -and ($view.body.department -eq "材料学院") -and ($hidden.status -eq 403) -and $queueHit -and ($result.body.code -eq "OK") -and ($stored.storageKind -eq "LOCAL")
Write-Output ("reservation=" + $reservationNo)
Write-Output ("plan=" + $confirmed.body.code + " lead=" + $view.body.leadStatus)
Write-Output ("hidden=" + $hidden.status)
Write-Output ("engineerSees=" + $queueHit)
Write-Output ("result=" + $result.body.code + " storage=" + $stored.storageKind)
if (-not $pass) { exit 1 }
Write-Output "COLLABORATION PASS"
