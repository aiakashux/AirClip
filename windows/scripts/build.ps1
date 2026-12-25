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
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio/Installer/vswhere.exe'
if (-not (Test-Path $vswhere)) {
    throw 'Install Visual Studio Build Tools with MSBuild and Windows development tools.'
}
$msbuild = & $vswhere -latest -products '*' -requires Microsoft.Component.MSBuild -find 'MSBuild\**\Bin\MSBuild.exe' | Select-Object -First 1
if (-not $msbuild) { throw 'Visual Studio MSBuild was not found.' }
$windowsRoot = Split-Path -Parent $PSScriptRoot
Push-Location $windowsRoot
try {
    dotnet test tests/Airclip.Tests/Airclip.Tests.csproj --configuration $Configuration
    if ($LASTEXITCODE -ne 0) { throw 'Core/protocol tests failed.' }

    $output = Join-Path $windowsRoot 'artifacts/win-x64'
    # WinUI's XAML task requires the Visual Studio MSBuild host; dotnet's task host fails.
    & $msbuild src/Airclip.App/Airclip.App.csproj /restore /t:Publish /m `
        /p:Configuration=$Configuration /p:Platform=x64 /p:RuntimeIdentifier=win-x64 `
        /p:SelfContained=true /p:UseXamlCompilerExecutable=false /p:PublishDir="$output/"
    if ($LASTEXITCODE -ne 0) { throw 'Windows app build failed.' }

    # Publish omits the app-specific PRI and XBF files for this unpackaged WinUI app.
    # Keep them beside the executable so LoadComponent can resolve the compiled XAML.
    $appBuild = Join-Path $windowsRoot "src/Airclip.App/bin/x64/$Configuration/net10.0-windows10.0.22621.0/win-x64"
    foreach ($resource in @('Airclip.App.pri', 'App.xbf', 'MainWindow.xbf')) {
        $source = Join-Path $appBuild $resource
        if (-not (Test-Path $source)) { throw "Required WinUI resource is missing: $source" }
        Copy-Item $source $output -Force
    }

    Write-Host "Airclip build: $output"
    Write-Host 'Keep the entire folder together; this is not a single-file executable.'
    if ($Run) { Start-Process (Join-Path $output 'Airclip.App.exe') }
}
finally { Pop-Location }
