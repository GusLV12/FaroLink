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
# The models, each pinned to one revision of OpenCV, and the licences to install. One separates the person from the
# background (Apache 2.0), another finds faces (MIT) and the last one tells them apart (Apache 2.0).
$modelSource = 'https://huggingface.co/opencv/human_segmentation_pphumanseg/resolve/e876e63603f6c65c1a22576bfd5fc7c07ecf9eb9'
$detectionSource = 'https://huggingface.co/opencv/face_detection_yunet/resolve/3cc26e7f1014a5ee5d74a42acee58bafc9d0a310'
$recognitionSource = 'https://huggingface.co/opencv/face_recognition_sface/resolve/3d7082438a6e4551e840c9b2bb60b71e8da4b524'
$engineSource = 'https://raw.githubusercontent.com/microsoft/onnxruntime/v1.32.0'
$modelFiles = @(
    @{ Url = "$modelSource/human_segmentation_pphumanseg_2023mar.onnx"; Name = 'person-segmentation.onnx'; Hash = '552d8a984054e59b5d773d24b9b12022b22046ceb2bbc4c9aaeaceb36a9ddf24' },
    @{ Url = "$modelSource/LICENSE"; Name = 'LICENSE-person-segmentation.txt'; Hash = 'd9cf3b547fa4232fb9285f2db52e909f10f00781aaf64a6d0bb90c55149f1363' },
    @{ Url = "$detectionSource/face_detection_yunet_2023mar.onnx"; Name = 'face-detection.onnx'; Hash = '8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4' },
    @{ Url = "$detectionSource/LICENSE"; Name = 'LICENSE-face-detection.txt'; Hash = 'c83b8120c50ccbd4c4f96edf53141bdd566ebb8f8e9227e415326aa1b1aba958' },
    @{ Url = "$recognitionSource/face_recognition_sface_2021dec.onnx"; Name = 'face-recognition.onnx'; Hash = '0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79' },
    @{ Url = "$recognitionSource/LICENSE"; Name = 'LICENSE-face-recognition.txt'; Hash = 'cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30' },
    @{ Url = "$engineSource/LICENSE"; Name = 'LICENSE-onnxruntime.txt'; Hash = '2f07c72751aed99790b8a4869cf2311df85a860b22ded05fa22803587a48922c' },
    @{ Url = "$engineSource/ThirdPartyNotices.txt"; Name = 'NOTICES-onnxruntime.txt'; Hash = 'd8696258afcf9df7827a5e01d6b6d55ee9b461b4e82020f5f48242deb9cc2270' }
)
foreach ($file in $modelFiles) {
    $target = Join-Path $dependencyRoot $file.Name
    if (-not (Test-Path $target)) {
        # An interrupted download must not be taken for the finished file.
        Invoke-WebRequest $file.Url -OutFile "$target.part" -UseBasicParsing
        Move-Item -LiteralPath "$target.part" -Destination $target -Force
    }
    if ((Get-FileHash $target -Algorithm SHA256).Hash.ToLowerInvariant() -ne $file.Hash) { throw "Hash incorrecto: $($file.Name). Bórralo de build\dependencies y repite." }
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
foreach ($file in $modelFiles) {
    Copy-Item -LiteralPath (Join-Path $dependencyRoot $file.Name) -Destination $resources
    Copy-Item -LiteralPath (Join-Path $dependencyRoot $file.Name) -Destination (Join-Path $nativeBuild 'Release')
}
# Gradle takes these two out of the engine that it downloads.
foreach ($name in @('onnxruntime.dll', 'onnxruntime4j_jni.dll')) {
    $library = Join-Path $projectRoot "desktop\build\onnxruntime\$name"
    if (-not (Test-Path $library)) { throw 'Ejecuta antes gradlew.bat :desktop:onnxLibraries' }
    Copy-Item -LiteralPath $library -Destination $resources
    Copy-Item -LiteralPath $library -Destination (Join-Path $nativeBuild 'Release')
}
$vswhere = Join-Path ${env:ProgramFiles(x86)} 'Microsoft Visual Studio\Installer\vswhere.exe'
if (-not (Test-Path $vswhere)) { throw 'No se encontró vswhere para empaquetar el runtime de C++.' }
$visualStudio = & $vswhere -latest -products '*' -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
$runtime = Get-ChildItem (Join-Path $visualStudio 'VC\Redist\MSVC\*\x64\Microsoft.VC143.CRT') -Directory | Sort-Object FullName | Select-Object -Last 1
if (-not $runtime) { throw 'No se encontró el runtime redistribuible de Visual C++.' }
foreach ($name in @('vcruntime140.dll', 'vcruntime140_1.dll', 'msvcp140.dll')) {
    Copy-Item -LiteralPath (Join-Path $runtime.FullName $name) -Destination $resources
    Copy-Item -LiteralPath (Join-Path $runtime.FullName $name) -Destination (Join-Path $nativeBuild 'Release')
}
