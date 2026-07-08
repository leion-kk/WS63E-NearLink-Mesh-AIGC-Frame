# Mesh MAX - build on native Windows path (NOT \\wsl.localhost\)
$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Src = "\\wsl.localhost\Ubuntu\home\a123\ws63\fbb_ws63\src\application\AIoTComm\max\pc\MeshMaxDesktop"
$Dst = "D:\MeshMaxDesktop"

$env:ELECTRON_MIRROR = "https://npmmirror.com/mirrors/electron/"
$env:ELECTRON_BUILDER_BINARIES_MIRROR = "https://npmmirror.com/mirrors/electron-builder-binaries/"
$env:npm_config_registry = "https://registry.npmmirror.com"

Write-Host ""
Write-Host "=== Mesh MAX Windows Build ===" -ForegroundColor Cyan
Write-Host ""

Write-Host "[1/4] Sync source -> $Dst"
if (-not (Test-Path -LiteralPath $Dst)) { New-Item -ItemType Directory -Path $Dst | Out-Null }
try { taskkill /IM "Mesh MAX.exe" /F 2>$null | Out-Null } catch { }
Start-Sleep -Seconds 1
$exclude = @("node_modules", "dist", "dist-electron", "release", ".git")
$rcArgs = @($Src, $Dst, "/E", "/NFL", "/NDL", "/NJH", "/NJS", "/NC", "/NS", "/NP")
foreach ($d in $exclude) { $rcArgs += @("/XD", $d) }
& robocopy @rcArgs | Out-Null
if ($LASTEXITCODE -ge 8) { Write-Host "robocopy failed - close Mesh MAX and retry" -ForegroundColor Red; exit 1 }
Set-Location $Dst

Write-Host ""
Write-Host "[2/4] npm install --ignore-scripts (~2 min)"
$sw = [System.Diagnostics.Stopwatch]::StartNew()
npm install --ignore-scripts --progress=true
if ($LASTEXITCODE -ne 0) { Write-Host "npm install FAILED" -ForegroundColor Red; exit $LASTEXITCODE }

Write-Host ""
Write-Host "[3/4] Download Electron binary (~150 MB)"
node node_modules/electron/install.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host ""
Write-Host "[4/4] npm run dist:win (~2 min)"
npm run dist:win
if ($LASTEXITCODE -ne 0) { Write-Host "dist:win FAILED" -ForegroundColor Red; exit $LASTEXITCODE }
Write-Host ""
Write-Host "      dist:win done in $([math]::Round($sw.Elapsed.TotalMinutes, 1)) min" -ForegroundColor Green

Write-Host ""
Write-Host "=== DONE ===" -ForegroundColor Green
$Exe = Join-Path $Dst "release\win-unpacked\Mesh MAX.exe"
if (Test-Path $Exe) {
  Write-Host "  Run: $Exe"
  Write-Host ""
  Write-Host "[+] Create desktop shortcut"
  & (Join-Path $Dst "create-desktop-shortcut.ps1") -ExePath $Exe
} else {
  Write-Host "  Check: $Dst\release\win-unpacked\"
}
Write-Host ""
