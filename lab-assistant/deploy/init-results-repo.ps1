# 把实验记录目录接上一个私有 GitHub 仓库。令牌不写进文件，第一次推送用本机已经登录的 Git。
$ErrorActionPreference = 'Stop'
$Lab = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Repo = Join-Path $Lab 'backend\data\results'
$Local = Join-Path $PSScriptRoot 'results.local.ps1'

function Test-GitHubRemote([string] $Url) {
    return $Url -match '^https://github\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\.git)?$' -or
        $Url -match '^git@github\.com:[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(\.git)?$'
}

if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
    throw '本机没有 git。先安装 Git for Windows，再双击这个脚本。'
}

New-Item -ItemType Directory -Force -Path $Repo | Out-Null
if (-not (Test-Path -LiteralPath (Join-Path $Repo '.git'))) {
    & git -C $Repo init -b main
    if ($LASTEXITCODE -ne 0) { throw '实验记录目录没有初始化成仓库。' }
}

$readme = Join-Path $Repo 'README.md'
if (-not (Test-Path -LiteralPath $readme)) {
    $text = @"
# 实验记录

这是实验室助手的实验记录工作副本。每条预约一个文件夹。
方案、结果说明和后来补上的分析都放在这里。
不要把访问令牌写进这些文件，也不要把仓库设成公开。
"@
    [System.IO.File]::WriteAllText($readme, $text.Replace("`r`n", "`n"), (New-Object System.Text.UTF8Encoding $false))
}

Write-Output '先在 GitHub 上新建一个 Private 仓库，不要勾选自动生成 README。'
Write-Output '地址形如 https://github.com/你的用户名/lab-records.git'
$url = Read-Host '私有仓库地址'
$url = $url.Trim()
if (-not (Test-GitHubRemote $url)) {
    throw '只接受 GitHub 地址。不要把令牌写在地址里，例如不要写成 https://用户:令牌@github.com/...'
}

$existing = & git -C $Repo remote get-url origin 2>$null
if ($LASTEXITCODE -ne 0) {
    & git -C $Repo remote add origin $url
} else {
    & git -C $Repo remote set-url origin $url
}
if ($LASTEXITCODE -ne 0) { throw '私有仓库地址没有写上。' }

$script = @"
`$env:LAB_RESULTS_GIT_REMOTE = '$url'
`$env:LAB_RESULTS_GIT_BRANCH = 'main'
"@
[System.IO.File]::WriteAllText($Local, $script, (New-Object System.Text.UTF8Encoding $true))
Write-Output "已写入 $Local 。这里只有仓库地址，没有令牌。"

$answer = Read-Host '现在把本机记录推上去吗？输入 y 再推，直接回车就跳过'
if ($answer -eq 'y') {
    & git -C $Repo add -- .
    & git -C $Repo -c user.name=lab-assistant -c user.email=records@lab.local -c commit.gpgsign=false commit -m '实验记录' 
    if ($LASTEXITCODE -ne 0) {
        Write-Output '没有新内容需要提交，继续尝试推送。'
    }
    & git -C $Repo push -u origin main
    if ($LASTEXITCODE -ne 0) {
        throw '推送没有成功。先在这个窗口用 git 登录 GitHub，再运行一次。不要把令牌贴进仓库文件。'
    }
    Write-Output '已经推到私有仓库。'
}

Write-Output '冷启动会读 results.local.ps1。8080 上如果还有旧后端，先关掉再双击冷启动，新地址才会进后端。'
Write-Output '仓库保持 Private，只邀请本组工程师和这次来做实验的人。'
