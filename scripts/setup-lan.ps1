param([Parameter(Mandatory=$true)][string]$ProgramPath)
$ErrorActionPreference = "Stop"
$taskProgram = [System.IO.Path]::GetFullPath($ProgramPath)
if (-not (Test-Path -LiteralPath $taskProgram -PathType Leaf)) { throw "Application executable missing" }
$taskAdmin = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $taskAdmin.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { throw "Run this helper as administrator" }
$taskSha = [System.Security.Cryptography.SHA256]::Create()
try { $taskKey = ([BitConverter]::ToString($taskSha.ComputeHash([Text.Encoding]::UTF8.GetBytes($taskProgram.ToLowerInvariant())))).Replace("-","").Substring(0,16) } finally { $taskSha.Dispose() }
foreach ($taskProtocol in @("TCP","UDP")) {
    $taskRuleName = "PeerCode-LAN-$taskKey-$taskProtocol"
    Get-NetFirewallRule -Name $taskRuleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    $taskOptions = @{ Name=$taskRuleName; DisplayName="PeerCode LAN $taskProtocol"; Direction="Inbound"; Action="Allow"; Program=$taskProgram; Profile="Private"; RemoteAddress="LocalSubnet"; Protocol=$taskProtocol }
    # UDP includes the fixed multicast listener and each instance's ephemeral reply socket.
    New-NetFirewallRule @taskOptions | Out-Null
}
$taskLog = Join-Path $env:LOCALAPPDATA "PeerCode\lan-setup.txt"
New-Item -ItemType Directory -Path (Split-Path -Parent $taskLog) -Force | Out-Null
"LAN rules created for $taskProgram on Private network. Explicit Block rules or router isolation may still prevent access." | Set-Content -LiteralPath $taskLog
