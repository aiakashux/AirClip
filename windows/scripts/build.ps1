param(
    [ValidateSet('Debug', 'Release')][string]$Configuration = 'Release',
    [switch]$Run
)

$ErrorActionPreference = 'Stop'
if ([Environment]::OSVersion.Platform -ne [PlatformID]::Win32NT) {
    throw 'Build the WinUI app on Windows. Core tests can run on macOS or Linux.'
}
if (-not (Get-Command dotnet -ErrorAction SilentlyContinue)) {
    throw 'Install the .NET 10 SDK (10.0.404 or a compatible patch), then reopen PowerShell.'
}
$windowsRoot = Split-Path -Parent $PSScriptRoot
Push-Location $windowsRoot
try {
    dotnet test tests/Airclip.Tests/Airclip.Tests.csproj --configuration $Configuration
    if ($LASTEXITCODE -ne 0) { throw 'Core/protocol tests failed.' }

    $output = Join-Path $windowsRoot 'artifacts/win-x64'
    dotnet publish src/Airclip.App/Airclip.App.csproj --configuration $Configuration `
        --runtime win-x64 --self-contained true -p:Platform=x64 -p:UseXamlCompilerExecutable=false --output $output
    if ($LASTEXITCODE -ne 0) { throw 'Windows app build failed.' }

    Write-Host "Airclip build: $output"
    Write-Host 'Keep the entire folder together; this is not a single-file executable.'
    if ($Run) { Start-Process (Join-Path $output 'Airclip.App.exe') }
}
finally { Pop-Location }
