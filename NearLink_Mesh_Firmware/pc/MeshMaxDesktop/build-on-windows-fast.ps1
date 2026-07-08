# Mesh MAX - fast Windows build (incremental sync, no full folder delete)
$ErrorActionPreference = "Stop"

$SrcCandidates = @(
    "\\wsl.localhost\Ubuntu\home\a123\ws63\fbb_ws63\src\application\AIoTComm\max_f\max\pc\MeshMaxDesktop",
    "\\wsl$\Ubuntu\home\a123\ws63\fbb_ws63\src\application\AIoTComm\max_f\max\pc\MeshMaxDesktop",
    "\\wsl.localhost\Ubuntu\home\a123\ws63\fbb_ws63\src\application\AIoTComm\max\pc\MeshMaxDesktop",
    "\\wsl$\Ubuntu\home\a123\ws63\fbb_ws63\src\application\AIoTComm\max\pc\MeshMaxDesktop"
)
$Dst = "D:\MeshMaxDesktop"

$env:ELECTRON_MIRROR = "https://npmmirror.com/mirrors/electron/"
$env:ELECTRON_BUILDER_BINARIES_MIRROR = "https://npmmirror.com/mirrors/electron-builder-binaries/"
$env:npm_config_registry = "https://registry.npmmirror.com"

function Stop-MeshMaxProcesses {
    Write-Host "[0/5] Stop Mesh MAX if running..."
    foreach ($name in @("Mesh MAX Gateway", "Mesh MAX", "Mesh MAX.exe")) {
        Get-Process -Name $name -ErrorAction SilentlyContinue | Stop-Process -Force -ErrorAction SilentlyContinue
    }
    try { taskkill /IM "Mesh MAX Gateway.exe" /F 2>$null | Out-Null } catch { }
    try { taskkill /IM "Mesh MAX.exe" /F 2>$null | Out-Null } catch { }
    Start-Sleep -Seconds 2
}

function Resolve-SourcePath {
    foreach ($c in $SrcCandidates) {
        if (Test-Path -LiteralPath $c) { return $c }
    }
    return $null
}

function Sync-SourceToDst {
    param([string]$Src, [string]$Dst)
    if (-not (Test-Path -LiteralPath $Dst)) {
        New-Item -ItemType Directory -Path $Dst | Out-Null
    }
    Write-Host "[1/5] Sync source -> $Dst"
    Write-Host "      from: $Src"
    $exclude = @("node_modules", "dist", "dist-electron", "release", ".git")
    $args = @($Src, $Dst, "/E", "/NFL", "/NDL", "/NJH", "/NJS", "/NC", "/NS", "/NP")
    foreach ($d in $exclude) { $args += @("/XD", $d) }
    & robocopy @args | Out-Null
    if ($LASTEXITCODE -ge 8) {
        throw "robocopy failed (code $LASTEXITCODE). Close Mesh MAX and retry."
    }
}

Write-Host ""
Write-Host "=== Mesh MAX Fast Build ===" -ForegroundColor Cyan
Write-Host ""

Stop-MeshMaxProcesses

$Src = Resolve-SourcePath
if ($Src) {
    Sync-SourceToDst -Src $Src -Dst $Dst
} else {
    Write-Host "[1/5] WSL source not found, build in-place at $Dst" -ForegroundColor Yellow
    if (-not (Test-Path -LiteralPath (Join-Path $Dst "package.json"))) {
        throw "No source at $Dst and WSL path unavailable."
    }
}

Set-Location $Dst

Write-Host ""
Write-Host "[2/5] npm install --ignore-scripts (~2 min)"
npm install --ignore-scripts --progress=true
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host ""
Write-Host "[3/5] Download Electron (npmmirror, ~150 MB)"
node node_modules/electron/install.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host ""
Write-Host "[4/5] npm run dist:win (~2 min)"
npm run dist:win
if ($LASTEXITCODE -ne 0) {
    Write-Host ""
    Write-Host "BUILD FAILED. If 'Permission denied' on release:" -ForegroundColor Red
    Write-Host "  1) Close Mesh MAX completely (Task Manager)" -ForegroundColor Yellow
    Write-Host "  2) Or run: .\build-in-place.ps1" -ForegroundColor Yellow
    exit $LASTEXITCODE
}

$Exe = Join-Path $Dst "release\win-unpacked\Mesh MAX Gateway.exe"
if (-not (Test-Path -LiteralPath $Exe)) {
    $Exe = Join-Path $Dst "release\win-unpacked\Mesh MAX.exe"
}
Write-Host ""
Write-Host "=== DONE ===" -ForegroundColor Green
if (Test-Path -LiteralPath $Exe) {
    Write-Host "  Run: $Exe"
    Write-Host ""
    Write-Host "[5/5] Create desktop shortcut"
    & (Join-Path $Dst "create-desktop-shortcut.ps1") -ExePath $Exe
} else {
    Write-Host "  Check: $Dst\release\win-unpacked\"
}
Write-Host ""
Write-Host "BLE: install VS Build Tools, then: npm rebuild @abandonware/noble"
Write-Host ""
