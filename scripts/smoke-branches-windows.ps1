param([string]$EvidenceName = "branch-package-smoke")
$ErrorActionPreference = "Stop"
if ($EvidenceName -notmatch '^[A-Za-z0-9-]+$') { throw "Invalid evidence name" }
$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
$bundle = Join-Path $projectRoot "target/dist/PeerCode"
$taskJava = Join-Path $bundle "runtime/bin/java.exe"
$taskJar = Join-Path $bundle "app/peercode-0.1.0-SNAPSHOT.jar"
$taskEvidence = Join-Path $projectRoot ("target/" + $EvidenceName)
if (Test-Path -LiteralPath $taskEvidence) { throw "Branch smoke destination already exists" }
New-Item -ItemType Directory -Path $taskEvidence | Out-Null
& $taskJava -cp $taskJar vn.peercode.demo.DemoWorkspaces (Join-Path $taskEvidence "workspaces")
if ($LASTEXITCODE -ne 0) { throw "Bundled branch fixture failed" }
$taskFolder = Join-Path $taskEvidence "workspaces/A"
$taskAppData = Join-Path $taskEvidence "appdata"
New-Item -ItemType Directory -Path $taskAppData | Out-Null
$taskStart = New-Object System.Diagnostics.ProcessStartInfo
$taskStart.FileName = $taskJava
$taskStart.Arguments = '-cp "' + $taskJar + '" vn.peercode.BranchIntegrationCli branch-create --project "' + $taskFolder + '" --name BundledBranch --url https://github.com/peercode-demo/lan-demo.git'
$taskStart.UseShellExecute = $false
$taskStart.CreateNoWindow = $true
$taskStart.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Hidden
$taskStart.RedirectStandardInput = $true
$taskStart.RedirectStandardOutput = $true
$taskStart.RedirectStandardError = $true
$taskStart.StandardOutputEncoding = [System.Text.UTF8Encoding]::new($false)
$taskStart.EnvironmentVariables["LOCALAPPDATA"] = $taskAppData
$taskProcess = New-Object System.Diagnostics.Process
$taskProcess.StartInfo = $taskStart
$taskLines = New-Object 'System.Collections.Generic.List[string]'
function Read-TaskLine {
    $readTask = $taskProcess.StandardOutput.ReadLineAsync()
    if (-not $readTask.Wait(30000)) { throw "Bundled runtime output timed out" }
    $line = $readTask.Result
    if ($null -eq $line) { throw "Bundled runtime exited: $($taskLines -join [Environment]::NewLine)" }
    $taskLines.Add($line)
    return $line
}
function Send-TaskCommand([string]$command) {
    $taskProcess.StandardInput.WriteLine($command)
    $taskProcess.StandardInput.Flush()
    $response = New-Object 'System.Collections.Generic.List[string]'
    do {
        $line = Read-TaskLine
        $response.Add($line)
        if ($line.StartsWith("ERROR ")) { throw $line }
    } until ($line.StartsWith("DONE "))
    return ($response -join [Environment]::NewLine)
}
try {
    if (-not $taskProcess.Start()) { throw "Cannot launch bundled Java" }
    $taskErrors = $taskProcess.StandardError.ReadToEndAsync()
    do { $ready = Read-TaskLine } until ($ready.StartsWith("READY "))
    Send-TaskCommand "tick" | Out-Null
    $taskDeadline = [DateTime]::UtcNow.AddSeconds(20)
    $taskClean = $false
    do {
        $taskStatus = Send-TaskCommand "status"
        if ($taskStatus -match 'RUN [^ ]+ CLEAN 1 1 false false') { $taskClean = $true; break }
        Start-Sleep -Milliseconds 200
    } while ([DateTime]::UtcNow -lt $taskDeadline)
    if (-not $taskClean) {
        Send-TaskCommand "activity" | Out-Null
        throw "Bundled branch integration not CLEAN: $($taskLines -join [Environment]::NewLine)"
    }
    Send-TaskCommand "report" | Out-Null
    $taskProcess.StandardInput.WriteLine("quit")
    $taskProcess.StandardInput.Flush()
    if (-not $taskProcess.WaitForExit(30000) -or $taskProcess.ExitCode -ne 0) { throw "Bundled runtime did not close cleanly" }
    $taskLines | Set-Content -LiteralPath (Join-Path $taskEvidence "branch-runtime-smoke.txt") -Encoding utf8
    $taskErrors.Result | Set-Content -LiteralPath (Join-Path $taskEvidence "stderr.txt") -Encoding utf8
    Write-Output "Branch evidence: $taskEvidence"
} finally {
    if (-not $taskProcess.HasExited) { $taskProcess.Kill(); $taskProcess.WaitForExit() }
    $taskProcess.Dispose()
}

