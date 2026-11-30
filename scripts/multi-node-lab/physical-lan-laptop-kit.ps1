<#
.SYNOPSIS
  PeerCode 1.5.0 Physical Multi-Laptop LAN Test Helper (2-4 Windows laptops on shared Wi-Fi/Ethernet LAN)
.EXAMPLE
  # On Laptop A (Head):
  powershell -ExecutionPolicy Bypass -File scripts/multi-node-lab/physical-lan-laptop-kit.ps1 -Role head -ProjectDir C:\work\demo-a -Name LaptopA -Url https://github.com/org/demo.git
  # On Laptop B, C, D (Guests):
  powershell -ExecutionPolicy Bypass -File scripts/multi-node-lab/physical-lan-laptop-kit.ps1 -Role guest -ProjectDir C:\work\demo-b -Name LaptopB -Url https://github.com/org/demo.git
#>
param(
    [Parameter(Mandatory=$true)][ValidateSet("head","guest")]$Role,
    [Parameter(Mandatory=$true)][string]$ProjectDir,
    [string]$Name = $env:COMPUTERNAME,
    [Parameter(Mandatory=$true)][string]$Url
)
$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$java = Join-Path $repoRoot "target\dist\PeerCode\runtime\bin\java.exe"
$cp = (Join-Path $repoRoot "target\dist\PeerCode\app\peercode-0.1.0-SNAPSHOT.jar") + ";" + (Join-Path $repoRoot "target\dist\PeerCode\app\lib\*")
if (-not (Test-Path $java)) { throw "Missing bundled app-image at target\dist\PeerCode. Run scripts/package-windows.ps1 first." }

Write-Host "=== PeerCode 1.5.0 Physical LAN Probe ===" -ForegroundColor Cyan
Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -notlike "127.*" -and $_.IPAddress -notlike "169.254.*" } | Format-Table InterfaceAlias, IPAddress, PrefixLength -AutoSize
Write-Host "Firewall tip: Ensure Private network profile + UDP 45454 + TCP ephemeral allowed for target\dist\PeerCode\runtime\bin\java.exe & PeerCode.exe" -ForegroundColor Yellow

$mode = if ($Role -eq "head") { "branch-create" } else { "branch-join" }
Write-Host "Starting $mode for $Name in $ProjectDir ... (Interactive stdin commands: status | tick | handoff <pin> | preview | report | activity | quit)" -ForegroundColor Green
& $java -cp $cp vn.peercode.PeerCodeCli $mode --project $ProjectDir --name $Name --url $Url
