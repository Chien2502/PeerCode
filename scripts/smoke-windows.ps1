param([int]$BenchmarkIterations = 30, [string]$EvidenceName = "package-smoke")
$ErrorActionPreference = "Stop"
if ($EvidenceName -notmatch '^[A-Za-z0-9-]+$') { throw "Invalid evidence name" }
$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
$bundle = Join-Path $projectRoot "target\dist\PeerCode"
$taskJava = Join-Path $bundle "runtime\bin\java.exe"
$taskJar = Join-Path $bundle "app\peercode-0.1.0-SNAPSHOT.jar"
$taskEvidence = Join-Path $projectRoot ("target\" + $EvidenceName)
if (Test-Path -LiteralPath $taskEvidence) { throw "Smoke destination already exists; archive previous results before retrying" }
New-Item -ItemType Directory -Path $taskEvidence | Out-Null
& $taskJava -cp $taskJar vn.peercode.demo.DemoWorkspaces (Join-Path $taskEvidence "workspaces")
if ($LASTEXITCODE -ne 0) { throw "Bundled Git fixture failed" }
$taskOutput = @("tick", "status", "quit") | & $taskJava -cp $taskJar vn.peercode.PeerCodeCli auto-create --project (Join-Path $taskEvidence "workspaces\A") --name PackageSmoke --url https://github.com/peercode-demo/lan-demo.git
if ($LASTEXITCODE -ne 0 -or ($taskOutput -join "`n") -notmatch 'NETWORK ACTIVE' -or ($taskOutput -join "`n") -match 'ERROR ') { throw "Bundled session failed: $taskOutput" }
$taskOutput | Set-Content -LiteralPath (Join-Path $taskEvidence "runtime-smoke.txt") -Encoding utf8
$taskApp = Start-Process -FilePath (Join-Path $bundle "PeerCode.exe") -WindowStyle Hidden -PassThru
try {
    Start-Sleep -Seconds 3
    $taskApp.Refresh()
    if ($taskApp.HasExited) { throw "Native launcher exited unexpectedly" }
    "Native launcher remained running after 3 seconds; PID $($taskApp.Id)" | Set-Content -LiteralPath (Join-Path $taskEvidence "launcher-smoke.txt")
} finally {
    $taskApp.Refresh()
    if (-not $taskApp.HasExited) { Stop-Process -Id $taskApp.Id }
}
& $taskJava -cp $taskJar vn.peercode.demo.TransferBenchmark (Join-Path $taskEvidence "benchmark") $BenchmarkIterations
if ($LASTEXITCODE -ne 0) { throw "Bundled TLS benchmark failed" }
Write-Output "Evidence: $taskEvidence"
