# 冷启动。在本文件所在目录打开 PowerShell，执行：
#   powershell -ExecutionPolicy Bypass -File .\冷启动.ps1
# 提交文件夹根目录，或 lab-assistant 目录，两处都可以。

$ErrorActionPreference = "Stop"

$here = $PSScriptRoot
$beside = Join-Path $here "lab-assistant\deploy\start-windows.ps1"
$inside = Join-Path $here "deploy\start-windows.ps1"
if (Test-Path $beside) {
    $lab = Join-Path $here "lab-assistant"
} elseif (Test-Path $inside) {
    $lab = $here
} else {
    throw "找不到 deploy\start-windows.ps1。请把本脚本放在提交文件夹根目录，或 lab-assistant 目录。"
}

Write-Output "冷启动。只演示预约可以一路回车。要制度问答，请填百炼的地址和密钥。"
$base = Read-Host "兼容模式地址，以 /compatible-mode/v1 结尾（回车跳过）"
$secure = Read-Host "百炼密钥（输入时不显示，回车跳过）" -AsSecureString
$chat = Read-Host "对话模型（回车则用 qwen-plus）"
$embed = Read-Host "嵌入模型（回车则用 text-embedding-v3）"
if ([string]::IsNullOrWhiteSpace($chat)) { $chat = "qwen-plus" }
if ([string]::IsNullOrWhiteSpace($embed)) { $embed = "text-embedding-v3" }

$key = ""
if ($secure.Length -gt 0) {
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { $key = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
if (-not [string]::IsNullOrWhiteSpace($base)) { $env:OPENAI_COMPAT_BASE_URL = $base.Trim() }
if (-not [string]::IsNullOrWhiteSpace($key)) { $env:OPENAI_COMPAT_API_KEY = $key.Trim() }
if ($env:OPENAI_COMPAT_API_KEY) {
    $env:OPENAI_COMPAT_CHAT_MODEL = $chat.Trim()
    $env:OPENAI_COMPAT_EMBED_MODEL = $embed.Trim()
    Write-Output "已接收密钥，屏幕上不显示。"
} else {
    Write-Output "未填密钥。预约按钮可用，模型问答不可用。"
}

& (Join-Path $lab "deploy\start-windows.ps1")
