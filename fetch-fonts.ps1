# 构建前准备字体：下载完整的 HarmonyOS Sans SC，再子集化到项目实际用到的字符。
#
# 为什么不在仓库里放完整字体：三个字重约 25 MB，会把仓库和 APK 一起撑大；
# 而本项目刻意把 APK 精确控制在 3,407,872 字节（3.25 MB）。
# 子集化后三个字重合计约 365 KB。
#
# 依赖：pip install fonttools
$ErrorActionPreference = "Stop"

$root = $PSScriptRoot
$dest = Join-Path $root "app\src\main\res\font"
$raw  = Join-Path $env:TEMP "zmd-harmonyos-fonts"
New-Item -ItemType Directory -Force -Path $dest, $raw | Out-Null

$base = "https://raw.githubusercontent.com/ajacocks/harmonyos-sans-font/main/HarmonyOS_Sans_SC/"
foreach ($w in @("Regular", "Medium", "Bold")) {
    $file = "HarmonyOS_Sans_SC_$w.ttf"
    $out = Join-Path $raw $file
    if (Test-Path $out) { Write-Output "skip $file"; continue }
    Invoke-WebRequest -Uri ($base + $file) -OutFile $out -TimeoutSec 300
    Write-Output ("fetched " + $file + " " + (Get-Item $out).Length + " bytes")
}

# 子集化（需要 python + fonttools）
$py = (Get-Command python -ErrorAction SilentlyContinue)
if (-not $py) { throw "需要 python 与 fonttools：pip install fonttools" }

& python (Join-Path $root "tools\subset_fonts.py") $raw $dest
if ($LASTEXITCODE -ne 0) { throw "字体子集化失败" }

Write-Output "done - subset fonts ready in res/font"
