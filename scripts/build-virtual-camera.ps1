param([string]$Resources)
$ErrorActionPreference = 'Stop'
$env:PSModulePath = (Join-Path $PSHOME 'Modules') + [IO.Path]::PathSeparator + $env:PSModulePath
$root = Split-Path -Parent $PSScriptRoot
$deps = Join-Path $root 'build\virtual-camera-dependencies'
$packages = Join-Path $deps 'packages'
New-Item -ItemType Directory -Path $packages -Force | Out-Null
$items = @(
    @{ Name='Microsoft.Windows.CppWinRT'; Version='3.0.260520.1'; Hash='D22E2E26133D63217AE26E91B1685FB024B03A508A78AF645F8347A3126C8435' },
    @{ Name='Microsoft.Windows.ImplementationLibrary'; Version='1.0.260126.7'; Hash='7D67BC71DD0EDC342DB44EA0334AC9B6A1776514F81694B0B5B3C7AC9D608E42' }
)
foreach ($item in $items) {
    $name = $item.Name; $version = $item.Version
    $archive = Join-Path $packages "$name.$version.zip"
    $destination = Join-Path $packages "$name.$version"
    if (-not (Test-Path -LiteralPath $archive)) {
        $id = $name.ToLowerInvariant()
        Invoke-WebRequest "https://api.nuget.org/v3-flatcontainer/$id/$version/$id.$version.nupkg" -OutFile $archive
    }
    if ((Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash -ne $item.Hash) { throw "Hash incorrecto: $name" }
    if (-not (Test-Path -LiteralPath $destination)) { Expand-Archive -LiteralPath $archive -DestinationPath $destination }
}
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
$vs = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
$msbuild = Join-Path $vs 'MSBuild\Current\Bin\MSBuild.exe'
if (-not (Test-Path -LiteralPath $msbuild)) { throw 'Se requiere MSBuild con C++ de Visual Studio 2022.' }
$output = Join-Path $root 'build\virtual-camera-output\'
$intermediate = Join-Path $root 'build\virtual-camera-intermediate\'
$project = Join-Path $root 'native\virtual-camera\VirtualCameraMediaSource\VirtualCameraMediaSource.vcxproj'
& $msbuild $project /m /p:Configuration=Release /p:Platform=x64 "/p:SolutionDir=$deps\" "/p:OutDir=$output" "/p:IntDir=$intermediate" /v:minimal
if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación de la fuente de cámara virtual.' }
if ($Resources) {
    New-Item -ItemType Directory -Path $Resources -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $output 'VirtualCameraMediaSource.dll') -Destination $Resources
    Copy-Item -LiteralPath (Join-Path $root 'native\virtual-camera\LICENSE-Microsoft.txt') -Destination $Resources
}
