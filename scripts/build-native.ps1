param([string]$Jdk17 = $env:FAROLINK_JDK17)
$ErrorActionPreference = 'Stop'
# Gradle may inherit PowerShell 7's module path while launching Windows PowerShell.
$env:PSModulePath = (Join-Path $PSHOME 'Modules') + [IO.Path]::PathSeparator + $env:PSModulePath
$projectRoot = Split-Path -Parent $PSScriptRoot
if (-not $Jdk17) { $Jdk17 = Join-Path $env:USERPROFILE '.gradle\jdks\eclipse_adoptium-17-amd64-windows.2' }
if (-not (Test-Path (Join-Path $Jdk17 'bin\jpackage.exe'))) { throw 'Configura FAROLINK_JDK17 con un JDK 17 completo.' }
$env:JAVA_HOME = $Jdk17
$dependencyRoot = Join-Path $projectRoot 'build\dependencies'
$archive = Join-Path $dependencyRoot 'libusb-1.0.29.7z'
$libusbRoot = Join-Path $dependencyRoot 'libusb-1.0.29'
$expected = '964a38152ca9a104cd00ec8d2f0617b89cd814f9b635e29763c68563d951521d'
New-Item -ItemType Directory -Path $dependencyRoot -Force | Out-Null
if (-not (Test-Path $archive)) { Invoke-WebRequest 'https://github.com/libusb/libusb/releases/download/v1.0.29/libusb-1.0.29.7z' -OutFile $archive }
if ((Get-FileHash $archive -Algorithm SHA256).Hash.ToLowerInvariant() -ne $expected) { throw 'Hash de libusb incorrecto' }
if (-not (Test-Path (Join-Path $libusbRoot 'include\libusb.h'))) {
    New-Item -ItemType Directory -Path $libusbRoot -Force | Out-Null
    tar -xf $archive -C $libusbRoot
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo extraer libusb' }
}
$nativeBuild = Join-Path $projectRoot 'build\native'
cmake -S (Join-Path $projectRoot 'native\usb-host') -B $nativeBuild -G 'Visual Studio 17 2022' -A x64 "-DLIBUSB_ROOT=$libusbRoot"
if ($LASTEXITCODE -ne 0) { throw 'Falló CMake' }
cmake --build $nativeBuild --config Release
if ($LASTEXITCODE -ne 0) { throw 'Falló la compilación nativa' }
& (Join-Path $PSScriptRoot 'build-virtual-camera.ps1')
ctest --test-dir $nativeBuild -C Release --output-on-failure
if ($LASTEXITCODE -ne 0) { throw 'Falló la prueba nativa de Media Foundation' }
$resources = Join-Path $projectRoot 'desktop\build\nativeResources\windows\native'
New-Item -ItemType Directory -Path $resources -Force | Out-Null
Copy-Item -LiteralPath (Join-Path $nativeBuild 'Release\farolink_usb_host.dll'), (Join-Path $nativeBuild 'Release\libusb-1.0.dll') -Destination $resources
Copy-Item -LiteralPath (Join-Path $libusbRoot 'README.txt') -Destination $resources
Copy-Item -LiteralPath (Join-Path $projectRoot 'build\virtual-camera-output\VirtualCameraMediaSource.dll') -Destination $resources
Copy-Item -LiteralPath (Join-Path $projectRoot 'native\virtual-camera\LICENSE-Microsoft.txt') -Destination $resources
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
if (-not (Test-Path $vswhere)) { throw 'No se encontró vswhere para empaquetar el runtime de C++.' }
$visualStudio = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
$runtime = Get-ChildItem (Join-Path $visualStudio 'VC\Redist\MSVC\*\x64\Microsoft.VC143.CRT') -Directory | Sort-Object FullName | Select-Object -Last 1
if (-not $runtime) { throw 'No se encontró el runtime redistribuible de Visual C++.' }
foreach ($name in @('vcruntime140.dll', 'vcruntime140_1.dll', 'msvcp140.dll')) {
    Copy-Item -LiteralPath (Join-Path $runtime.FullName $name) -Destination $resources
    Copy-Item -LiteralPath (Join-Path $runtime.FullName $name) -Destination (Join-Path $nativeBuild 'Release')
}
