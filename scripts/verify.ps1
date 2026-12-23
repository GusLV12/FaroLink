param([switch]$DeviceTests)
$ErrorActionPreference = 'Stop'
$env:PSModulePath = (Join-Path $PSHOME 'Modules') + [IO.Path]::PathSeparator + $env:PSModulePath
$projectRoot = Split-Path -Parent $PSScriptRoot
Push-Location $projectRoot
try {
    if (-not $env:FAROLINK_JDK17) { $env:FAROLINK_JDK17 = Join-Path $env:USERPROFILE '.gradle\jdks\eclipse_adoptium-17-amd64-windows.2' }
    if (-not (Test-Path (Join-Path $env:FAROLINK_JDK17 'bin\jpackage.exe'))) { throw 'Configura FAROLINK_JDK17 con un JDK 17 completo.' }
    $env:JAVA_HOME = $env:FAROLINK_JDK17
    $tasks = @(':protocol:test', ':desktop:test', ':app:testDebugUnitTest', ':app:assembleDebug', ':desktop:packageMsi')
    if ($DeviceTests) { $tasks += ':app:connectedDebugAndroidTest' }
    $verificationLog = Join-Path $projectRoot 'build\verification-gradle.log'
    # Native tools may write harmless warnings to stderr; preserve their exit code.
    $ErrorActionPreference = 'Continue'
    & .\gradlew.bat @tasks --no-daemon --console=plain 2>&1 | Tee-Object -FilePath $verificationLog
    $gradleExitCode = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($gradleExitCode -ne 0) { throw 'Verificación fallida. No distribuir artefactos.' }
    if ($DeviceTests) {
        $content = Get-Content -LiteralPath $verificationLog -Raw
        if ($content -match 'AndroidTestRunner failed|Failed to install APK|No connected devices|No tests found') {
            throw 'Las pruebas instrumentadas no terminaron correctamente. Comprueba la conexión ADB y vuelve a ejecutarlas.'
        }
        $reports = @(Get-ChildItem 'app\build\outputs\androidTest-results\connected\debug' -Filter 'TEST-*.xml' -File)
        if ($reports.Count -eq 0) { throw 'No se generaron resultados de pruebas instrumentadas.' }
        foreach ($report in $reports) {
            [xml]$result = Get-Content -LiteralPath $report.FullName -Raw
            $suite = $result.testsuites
            if (-not $suite -or [int]$suite.tests -le [int]$suite.skipped -or [int]$suite.failures -ne 0 -or [int]$suite.errors -ne 0) {
                throw 'Las pruebas instrumentadas no tienen resultados aprobados suficientes.'
            }
        }
    }
    Get-FileHash -Algorithm SHA256 -LiteralPath 'app\build\outputs\apk\debug\app-debug.apk', 'desktop\build\compose\binaries\main\msi\FaroLink-0.2.15.msi'
    Write-Output 'Compilación y pruebas automáticas aprobadas. Las pruebas físicas deben verificarse aparte.'
} finally { Pop-Location }
