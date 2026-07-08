# Rebuild Mesh MAX in current folder (D:\MeshMaxDesktop) without deleting the tree
# Usage: cd D:\MeshMaxDesktop ; .\build-in-place.ps1
$ErrorActionPreference = "Stop"

$env:ELECTRON_MIRROR = "https://npmmirror.com/mirrors/electron/"
$env:ELECTRON_BUILDER_BINARIES_MIRROR = "https://npmmirror.com/mirrors/electron-builder-binaries/"
$env:npm_config_registry = "https://registry.npmmirror.com"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Root

Write-Host ""
Write-Host "=== Mesh MAX In-Place Build ===" -ForegroundColor Cyan
Write-Host "  $Root"
Write-Host ""

Write-Host "[1/4] Stop Mesh MAX..."
foreach ($name in @("Mesh MAX Gateway", "Mesh MAX", "Mesh MAX.exe")) {
    Get-Process -Name $name -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
}
try { taskkill /IM "Mesh MAX Gateway.exe" /F 2>$null | Out-Null } catch { }
try { taskkill /IM "Mesh MAX.exe" /F 2>$null | Out-Null } catch { }
Start-Sleep -Seconds 2

Write-Host "[2/4] npm install --ignore-scripts"
npm install --ignore-scripts --progress=true
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[3/4] Electron binary"
node node_modules/electron/install.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[4/4] npm run dist:win"
npm run dist:win
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

$Exe = Join-Path $Root "release\win-unpacked\Mesh MAX Gateway.exe"
if (-not (Test-Path -LiteralPath $Exe)) {
    $Exe = Join-Path $Root "release\win-unpacked\Mesh MAX.exe"
}
Write-Host ""
Write-Host "=== DONE ===" -ForegroundColor Green
if (Test-Path -LiteralPath $Exe) {
    Write-Host "  $Exe"
    & (Join-Path $Root "create-desktop-shortcut.ps1") -ExePath $Exe
}
Write-Host ""
