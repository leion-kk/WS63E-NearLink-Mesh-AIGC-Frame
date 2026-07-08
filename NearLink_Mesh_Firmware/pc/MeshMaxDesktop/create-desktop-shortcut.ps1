# Create Mesh MAX desktop shortcut on Windows
# Usage:
#   .\create-desktop-shortcut.ps1
#   .\create-desktop-shortcut.ps1 -ExePath "D:\MeshMaxDesktop\release\win-unpacked\Mesh MAX.exe"
#   .\create-desktop-shortcut.ps1 -StartMenu
param(
    [string]$ExePath = "",
    [switch]$StartMenu
)

$ErrorActionPreference = "Stop"

function Find-MeshMaxExe {
    param([string]$Hint)
    $candidates = @()
    if ($Hint) { $candidates += $Hint }
    $scriptDir = Split-Path -Parent $MyInvocation.PSCommandPath
    $candidates += @(
        "D:\MeshMaxDesktop\release\win-unpacked\Mesh MAX Gateway.exe",
        "D:\MeshMaxDesktop\release\win-unpacked\Mesh MAX.exe",
        (Join-Path $scriptDir "release\win-unpacked\Mesh MAX Gateway.exe"),
        (Join-Path $scriptDir "release\win-unpacked\Mesh MAX.exe"),
        (Join-Path $scriptDir "dist\win-unpacked\Mesh MAX.exe"),
        (Join-Path (Get-Location) "release\win-unpacked\Mesh MAX.exe")
    )
    foreach ($p in $candidates) {
        if ($p -and (Test-Path -LiteralPath $p)) { return (Resolve-Path -LiteralPath $p).Path }
    }
    return $null
}

function New-AppShortcut {
    param(
        [string]$LinkPath,
        [string]$Target,
        [string]$WorkDir,
        [string]$Icon
    )
    $dir = Split-Path -Parent $LinkPath
    if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
    $Shell = New-Object -ComObject WScript.Shell
    $Shortcut = $Shell.CreateShortcut($LinkPath)
    $Shortcut.TargetPath = $Target
    $Shortcut.WorkingDirectory = $WorkDir
    $Shortcut.IconLocation = $Icon
    $Shortcut.Description = "Mesh MAX BLE gateway client"
    $Shortcut.Save()
}

$Exe = Find-MeshMaxExe -Hint $ExePath
if (-not $Exe) {
    Write-Host ""
    Write-Host "Mesh MAX.exe not found." -ForegroundColor Red
    Write-Host "Build first: .\build-on-windows-fast.ps1" -ForegroundColor Yellow
    Write-Host 'Or: .\create-desktop-shortcut.ps1 -ExePath "D:\MeshMaxDesktop\release\win-unpacked\Mesh MAX.exe"'
    Write-Host ""
    exit 1
}

$WorkDir = Split-Path -Parent $Exe
$Icon = $Exe
$iconIco = Join-Path $WorkDir "resources\app\build\icon.ico"
if (Test-Path -LiteralPath $iconIco) { $Icon = $iconIco }

$Desktop = [Environment]::GetFolderPath("Desktop")
$DesktopLink = Join-Path $Desktop "Mesh MAX.lnk"
New-AppShortcut -LinkPath $DesktopLink -Target $Exe -WorkDir $WorkDir -Icon $Icon

Write-Host ""
Write-Host "Desktop shortcut created:" -ForegroundColor Green
Write-Host "  $DesktopLink"
Write-Host "  target: $Exe"

if ($StartMenu) {
    $StartMenuDir = Join-Path ([Environment]::GetFolderPath("Programs")) "Mesh MAX"
    $StartLink = Join-Path $StartMenuDir "Mesh MAX.lnk"
    New-AppShortcut -LinkPath $StartLink -Target $Exe -WorkDir $WorkDir -Icon $Icon
    Write-Host "Start menu shortcut created:" -ForegroundColor Green
    Write-Host "  $StartLink"
}

Write-Host ""
