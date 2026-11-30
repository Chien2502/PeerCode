param(
    [Parameter(Mandatory=$true)][ValidateSet("create","join","auto-create","auto-join")][string]$Mode,
    [Parameter(Mandatory=$true)][string]$Project,
    [string]$Name = "Peer",
    [string]$BindAddress = "127.0.0.1",
    [int]$ControlPort = 45455,
    [int]$DataPort = 0,
    [int]$DiscoveryPort = 45454,
    [string]$CoordinatorHost = "127.0.0.1",
    [string]$Fingerprint = "",
    [string]$GitHubUrl = ""
)
$ErrorActionPreference = "Stop"
$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
$taskJar = Join-Path $projectRoot "target\package-input\peercode-0.1.0-SNAPSHOT.jar"
if (-not (Test-Path -LiteralPath $taskJar)) {
    Push-Location $projectRoot
    try {
        & .\mvnw.cmd -Pwindows-package -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw "Build failed" }
        Copy-Item -LiteralPath (Join-Path $projectRoot "target\peercode-0.1.0-SNAPSHOT.jar") -Destination $taskJar
    } finally { Pop-Location }
}
$arguments = @("-cp",$taskJar,"vn.peercode.PeerCodeCli",$Mode,"--project",$Project,"--name",$Name,"--bind",$BindAddress,"--control",$ControlPort,"--data",$DataPort,"--discovery",$DiscoveryPort)
if ($Mode -eq "join") { $arguments += @("--host",$CoordinatorHost,"--pin",$Fingerprint) }
if ($Mode -eq "auto-create" -and [string]::IsNullOrWhiteSpace($GitHubUrl)) { throw "Supply -GitHubUrl for auto-create" }
if (-not [string]::IsNullOrWhiteSpace($GitHubUrl)) { $arguments += @("--url",$GitHubUrl) }
& java @arguments
exit $LASTEXITCODE
