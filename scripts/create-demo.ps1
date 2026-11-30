param([Parameter(Mandatory=$true)][string]$Directory)
$ErrorActionPreference = "Stop"
$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
Push-Location $projectRoot
try {
    & .\mvnw.cmd -Pwindows-package -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw "Build failed" }
    $taskJar = Join-Path $projectRoot "target\package-input\peercode-0.1.0-SNAPSHOT.jar"
    Copy-Item -LiteralPath (Join-Path $projectRoot "target\peercode-0.1.0-SNAPSHOT.jar") -Destination $taskJar
    & java -cp $taskJar vn.peercode.demo.DemoWorkspaces $Directory
    if ($LASTEXITCODE -ne 0) { throw "Demo creation failed (destination must not already exist)" }
} finally { Pop-Location }

