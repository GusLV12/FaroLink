param([switch]$DeviceTests)
$ErrorActionPreference = 'Stop'
$env:PSModulePath = (Join-Path $PSHOME 'Modules') + [IO.Path]::PathSeparator + $env:PSModulePath
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    if (-not $env:FAROLINK_JDK17) { $env:FAROLINK_JDK17 = Join-Path $env:USERPROFILE '.gradle\jdks\eclipse_adoptium-17-amd64-windows.2' }
    if (-not (Test-Path (Join-Path $env:FAROLINK_JDK17 'bin\jpackage.exe'))) { throw 'Configura FAROLINK_JDK17 con un JDK 17 completo.' }
    $env:JAVA_HOME = $env:FAROLINK_JDK17
    $tasks = @(':protocol:test', ':desktop:test', ':app:assembleDebug', ':desktop:packageMsi')
    if ($DeviceTests) { $tasks += ':app:connectedDebugAndroidTest' }
    & .\gradlew.bat @tasks --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Verificación fallida. No distribuir artefactos.' }
    Get-FileHash -Algorithm SHA256 -LiteralPath 'app\build\outputs\apk\debug\app-debug.apk', 'desktop\build\compose\binaries\main\msi\FaroLink-0.2.0.msi'
    Write-Output 'Compilación y pruebas automáticas aprobadas. Las pruebas físicas deben verificarse aparte.'
} finally { Pop-Location }
