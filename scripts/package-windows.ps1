param([switch]$SkipTests)
$ErrorActionPreference = "Stop"
$projectRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
$taskTarget = Join-Path $projectRoot "target"
Push-Location $projectRoot
try {
    if ($SkipTests) { & .\mvnw.cmd -Pwindows-package -DskipTests package }
    else { & .\mvnw.cmd -Pwindows-package clean verify }
    if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }
    $taskRuntime = Join-Path $taskTarget "package-runtime"
    $taskBundle = Join-Path $taskTarget "dist\PeerCode"
    foreach ($path in @($taskRuntime, $taskBundle)) {
        $resolved = [System.IO.Path]::GetFullPath($path)
        if (-not $resolved.StartsWith($taskTarget + [System.IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) { throw "Output path escapes target" }
        if (Test-Path -LiteralPath $resolved) { Remove-Item -LiteralPath $resolved -Recurse -Force }
    }
    & jlink --add-modules java.se,jdk.crypto.ec,jdk.unsupported,jdk.zipfs --output $taskRuntime
    if ($LASTEXITCODE -ne 0) { throw "Runtime build failed" }
    $taskInput = Join-Path $taskTarget "package-input"
    Copy-Item -LiteralPath (Join-Path $taskTarget "peercode-0.1.0-SNAPSHOT.jar") -Destination $taskInput
    & jpackage --type app-image --name PeerCode --app-version 1.5.1 --vendor PeerCode --input $taskInput --main-jar peercode-0.1.0-SNAPSHOT.jar --main-class vn.peercode.DesktopLauncher --runtime-image $taskRuntime --dest (Join-Path $taskTarget "dist")
    if ($LASTEXITCODE -ne 0) { throw "Windows application build failed" }
    Copy-Item -LiteralPath (Join-Path $projectRoot "README.md") -Destination $taskBundle
    Copy-Item -LiteralPath (Join-Path $projectRoot "docs") -Destination $taskBundle -Recurse
    New-Item -ItemType Directory -Path (Join-Path $taskBundle "tools") -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot "setup-lan.ps1") -Destination (Join-Path $taskBundle "tools")
    Write-Output "Run: $taskBundle\PeerCode.exe"
} finally { Pop-Location }
