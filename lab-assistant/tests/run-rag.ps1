$ErrorActionPreference = "Stop"
$base = "http://127.0.0.1:8080"
$utf8 = [Text.UTF8Encoding]::new($false)
$questions = [System.IO.File]::ReadAllText((Join-Path $PSScriptRoot "rag-questions.json"), $utf8) | ConvertFrom-Json
$login = Invoke-RestMethod -Method Post -Uri "$base/api/auth/login" -ContentType "application/json; charset=utf-8" -Body ([System.Text.Encoding]::UTF8.GetBytes('{"username":"admin01","password":"Lab@123456"}'))
$token = $login.token
$headers = @{ Authorization = "Bearer $token" }
$docRaw = Invoke-RestMethod -Headers $headers -Uri "$base/api/admin/knowledge/documents"
$docs = @($docRaw)

function ContainsAll($text, $need) {
    foreach ($phrase in @($need)) {
        if ($text.IndexOf([string]$phrase) -lt 0) { return $false }
    }
    return $true
}

$byK = @()
foreach ($k in 4, 6) {
    $rows = @()
    $times = New-Object System.Collections.Generic.List[double]
    $v09 = 0
    foreach ($item in $questions) {
        $qq = [uri]::EscapeDataString([string]$item.q)
        $hitFile = Join-Path $env:TEMP "lab-rag-hit.json"
        $sw = [Diagnostics.Stopwatch]::StartNew()
        & curl.exe -s -o $hitFile -H "Authorization: Bearer $token" "$base/api/admin/knowledge/search?q=$qq&k=$k" | Out-Null
        $sw.Stop()
        $times.Add($sw.Elapsed.TotalMilliseconds)
        $hits = @(([System.IO.File]::ReadAllText($hitFile, $utf8) | ConvertFrom-Json))
        $text = (($hits | ForEach-Object { [string]$_.excerpt + " " + [string]$_.chunkCode + " " + [string]$_.version }) -join "`n")
        if ($text -match "v0\.9") { $v09++ }
        $top = 0
        $first = $hits | Select-Object -First 1
        if ($null -ne $first) { $top = [double]($first | Select-Object -ExpandProperty score) }
        $pass = $false
        if ($item.kind -eq "hit") {
            $pass = ContainsAll $text @($item.need)
        } elseif ($item.kind -eq "cover") {
            $pass = ContainsAll $text @($item.need)
        } elseif ($item.kind -eq "retired") {
            $pass = (ContainsAll $text @($item.need))
            foreach ($phrase in @($item.forbid)) {
                if ($text.IndexOf([string]$phrase) -ge 0) { $pass = $false }
            }
        } else {
            $pass = $true
        }
        $rows += [ordered]@{
            id = [string]$item.id
            kind = [string]$item.kind
            pass = [bool]$pass
            topScore = [math]::Round($top, 3)
            ms = [math]::Round($sw.Elapsed.TotalMilliseconds, 1)
            chunks = @($hits | ForEach-Object { [string]$_.chunkCode })
        }
    }
    $hitRows = @($rows | Where-Object { $_.kind -eq "hit" })
    $coverRows = @($rows | Where-Object { $_.kind -eq "cover" })
    $retiredRows = @($rows | Where-Object { $_.kind -eq "retired" })
    $sorted = @($times | Sort-Object)
    $mid = $sorted[[int][math]::Floor($sorted.Count / 2)]
    $p95 = $sorted[[int][math]::Floor(($sorted.Count - 1) * 0.95)]
    $byK += [ordered]@{
        k = $k
        hit = @($hitRows | Where-Object { $_.pass }).Count
        hitTotal = $hitRows.Count
        cover = @($coverRows | Where-Object { $_.pass }).Count
        coverTotal = $coverRows.Count
        retired = @($retiredRows | Where-Object { $_.pass }).Count
        retiredTotal = $retiredRows.Count
        disabledVersionInHits = $v09
        medianMs = [math]::Round($mid, 1)
        p95Ms = [math]::Round($p95, 1)
        rows = $rows
    }
}
$payload = [ordered]@{
    at = (Get-Date).ToString("s")
    embedModel = "text-embedding-v3"
    documents = @($docs | ForEach-Object { [ordered]@{ doc = $_.docCode; version = $_.version; publish = $_.publishStatus; index = $_.indexStatus; chunks = $_.chunkCount } })
    byK = $byK
}
$out = Join-Path $PSScriptRoot "results-rag.json"
[System.IO.File]::WriteAllText($out, ($payload | ConvertTo-Json -Depth 8), $utf8)
foreach ($block in $byK) {
    Write-Output ("k=$($block.k) hit=$($block.hit)/$($block.hitTotal) cover=$($block.cover)/$($block.coverTotal) retired=$($block.retired)/$($block.retiredTotal) v09=$($block.disabledVersionInHits) medianMs=$($block.medianMs) p95Ms=$($block.p95Ms)")
}
