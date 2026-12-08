# Copyright (c) 2026 llz121517
# Copyright (c) 2026 FlexiAtom
#
# SPDX-License-Identifier: MIT
#
# Permission is hereby granted, free of charge, to any person obtaining a copy
# of this software and associated documentation files (the "Software"), to deal
# in the Software without restriction, including without limitation the rights
# to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
# copies of the Software, and to permit persons to whom the Software is
# furnished to do so, subject to the following conditions:
#
# The above copyright notice and this permission notice shall be included in all
# copies or substantial portions of the Software.
#
# THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
# IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
# FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
# AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
# LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
# OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
# SOFTWARE.

#requires -Version 5.1
<#
.SYNOPSIS
  构建并签名 v7a / v8a / both 三个 release APK → dist/MeaPet-v<版本>-<ABI>.APK，
  随后自动调用 tools\release_meta.py 生成 Release 文案草稿 dist\RELEASE-NOTES-v<版本>.md
  （含三档大小与 SHA-256；打 tag 后不带 --draft 复跑即正式正文）

.DESCRIPTION
  依次用 -PappAbi 过滤 ABI 跑 assembleRelease，把签名产物复制改名进 dist/。
  签名证书来自根目录 keystore.properties（或 4 个环境变量覆盖）：
    KEYSTORE_STORE_FILE / KEYSTORE_STORE_PASSWORD / KEYSTORE_KEY_ALIAS / KEYSTORE_KEY_PASSWORD

  ⚠ 本脚本未在本维护线验证过：维护机没有 PowerShell，发布线实际使用的是 tools/build-release.sh。
    本文件保留给自备 PowerShell 5.1+ 的 Windows 使用者参考，可用性由使用者自行确认；
    两条路径的口径（产物名、签名来源、文案生成）保持同步，改动须两边一起改。

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File tools\build-release.ps1
  powershell -ExecutionPolicy Bypass -File tools\build-release.ps1 -Abis v8a        # 只打 v8a
  powershell -ExecutionPolicy Bypass -File tools\build-release.ps1 -Notes off      # 跳过文案生成
#>
[CmdletBinding()]
param(
    # 要构建的 ABI，逗号分隔，可用的值：v7a / v8a / both
    [string]$Abis = "v7a,v8a,both",

    # Release 文案生成：auto = 产完 APK 自动调用 release_meta.py；off = 跳过
    [string]$Notes = 'auto'
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$dist = Join-Path $root 'dist'

function Read-Props([string]$path) {
    $map = @{}
    if (-not (Test-Path $path)) { return $map }
    foreach ($line in [System.IO.File]::ReadAllLines($path)) {
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        $trimmed = $line.TrimStart()
        if ($trimmed.StartsWith('#')) { continue }
        $i = $line.IndexOf('=')
        if ($i -lt 0) { continue }
        $map[$line.Substring(0, $i).Trim()] = $line.Substring($i + 1).Trim()
    }
    return $map
}

# ── 证书来源：keystore.properties（环境变量可覆盖）──────────────────────
$ksFile = Join-Path $root 'keystore.properties'
if (-not (Test-Path $ksFile)) {
    Write-Error "缺少 $ksFile（请从 keystore.properties.example 复制并填好签名证书）"
    exit 1
}
$props = Read-Props $ksFile

function Resolve-KsPath([string]$p) {
    if ([System.IO.Path]::IsPathRooted($p)) { return $p }
    return Join-Path $root $p
}

if ([string]::IsNullOrEmpty($env:KEYSTORE_STORE_FILE) -and $props.ContainsKey('storeFile')) {
    $env:KEYSTORE_STORE_FILE = Resolve-KsPath $props['storeFile']
}
if ([string]::IsNullOrEmpty($env:KEYSTORE_STORE_PASSWORD) -and $props.ContainsKey('storePassword')) {
    $env:KEYSTORE_STORE_PASSWORD = $props['storePassword']
}
if ([string]::IsNullOrEmpty($env:KEYSTORE_KEY_ALIAS) -and $props.ContainsKey('keyAlias')) {
    $env:KEYSTORE_KEY_ALIAS = $props['keyAlias']
}
if ([string]::IsNullOrEmpty($env:KEYSTORE_KEY_PASSWORD) -and $props.ContainsKey('keyPassword')) {
    $env:KEYSTORE_KEY_PASSWORD = $props['keyPassword']
}

$missing = @()
if ([string]::IsNullOrEmpty($env:KEYSTORE_STORE_FILE)) { $missing += 'storeFile' }
if ([string]::IsNullOrEmpty($env:KEYSTORE_STORE_PASSWORD)) { $missing += 'storePassword' }
if ([string]::IsNullOrEmpty($env:KEYSTORE_KEY_ALIAS)) { $missing += 'keyAlias' }
if ([string]::IsNullOrEmpty($env:KEYSTORE_KEY_PASSWORD)) { $missing += 'keyPassword' }
if ($missing.Count -gt 0) {
    Write-Error "keystore.properties 缺少: $($missing -join ', ')（或设对应环境变量）"
    exit 1
}
if (-not (Test-Path $env:KEYSTORE_STORE_FILE)) {
    Write-Error "找不到 keystore 文件: $env:KEYSTORE_STORE_FILE"
    exit 1
}

# ── 从 app/build.gradle.kts 取版本号 ─────────────────────────────────────
$buildFile = Join-Path $root 'app\build.gradle.kts'
$m = [regex]::Match((Get-Content $buildFile -Raw), 'versionName\s*=\s*"([^"]+)"')
if (-not $m.Success) {
    Write-Error "未能从 app\build.gradle.kts 解析 versionName"
    exit 1
}
$ver = $m.Groups[1].Value

# ── 构建 ────────────────────────────────────────────────────────────────
New-Item -ItemType Directory -Force -Path $dist | Out-Null
$gradlew = Join-Path $root 'gradlew.bat'
Push-Location $root
try {
    foreach ($abi in ($Abis -split ',' | Where-Object { $_ })) {
        Write-Host "── assembleRelease ($abi) ──"
        & $gradlew ':app:assembleRelease' "-PappAbi=$abi" '--console=plain'
        if ($LASTEXITCODE -ne 0) { throw "assembleRelease($abi) 失败，退出码 $LASTEXITCODE" }

        $outDir = Join-Path $root 'app\build\outputs\apk\release'
        $signed   = Join-Path $outDir 'app-release.apk'
        $unsigned = Join-Path $outDir 'app-release-unsigned.apk'
        $src = $null
        if (Test-Path $signed)   { $src = $signed }
        elseif (Test-Path $unsigned) { $src = $unsigned }
        if (-not $src) { throw "未找到产物（$abi）：$outDir" }
        if ($src -eq $unsigned) {
            throw "release($abi) 未签名——请检查 keystore.properties 是否被 gradle 读到（生成的是 app-release-unsigned.apk）"
        }

        $dst = Join-Path $dist "MeaPet-v$ver-$abi.APK"
        Copy-Item -Path $src -Destination $dst -Force
        $sizeMb = [math]::Round((Get-Item $dst).Length / 1MB, 1)
        Write-Host "✔ $dst ($sizeMb MB)"
    }
} finally {
    Pop-Location
}

Write-Host "`n产物已放入 $dist :"
Get-ChildItem $dist -Filter 'MeaPet-*.APK' | ForEach-Object { Write-Host "  $($_.Name)" }

# ── Release 文案（含三档大小 + SHA-256；与手动上传 Gitee 的正文同一格式）──
if ($Notes -ne 'off') {
    $metaScript = Join-Path $root 'tools\release_meta.py'
    if (-not (Get-Command python -ErrorAction SilentlyContinue)) {
        Write-Host "（找不到 python，跳过文案生成；可手动跑 tools\release_meta.py --draft）"
    } elseif ((Test-Path $metaScript) -and (Test-Path (Join-Path $root '.git'))) {
        Write-Host "`n── Release 文案草稿 ──"
        $notesFile = Join-Path $dist "RELEASE-NOTES-v$ver.md"
        & python $metaScript --draft --notes-file $notesFile
        if ($LASTEXITCODE -ne 0) { Write-Error "release_meta.py 生成文案失败（退出码 $LASTEXITCODE）"; exit 1 }
        Write-Host "✔ $notesFile（打 tag 后复跑不带 --draft 即正式正文）"
    } else {
        Write-Host "（无 tools\release_meta.py 或不在 git 仓库内，跳过文案生成）"
    }
}
