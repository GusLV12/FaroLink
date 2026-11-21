param([Parameter(Mandatory=$true)][string]$Msi)
$ErrorActionPreference = 'Stop'
$path = (Resolve-Path -LiteralPath $Msi).Path
$installer = New-Object -ComObject WindowsInstaller.Installer
$database = $installer.OpenDatabase($path, 1)
function Invoke-MsiSql([string]$Sql) {
    $view = $database.OpenView($Sql)
    try { $view.Execute() } finally { $view.Close() }
}
$view = $database.OpenView('SELECT `Component` FROM `Component` WHERE `Component` = ''FaroLinkVirtualCameraRegistration''')
try { $view.Execute(); $existing = $view.Fetch() } finally { $view.Close() }
if ($existing) { return }
# The 64-bit per-machine component is owned by Windows Installer, including removal.
Invoke-MsiSql "INSERT INTO ``Component`` (``Component``, ``ComponentId``, ``Directory_``, ``Attributes``, ``KeyPath``) VALUES ('FaroLinkVirtualCameraRegistration', '{BF6DE9A2-8A01-4C0C-B57C-49246026A59E}', 'INSTALLDIR', 260, 'FaroLinkCameraServer')"
Invoke-MsiSql "INSERT INTO ``Registry`` (``Registry``, ``Root``, ``Key``, ``Name``, ``Value``, ``Component_``) VALUES ('FaroLinkCameraServer', 2, 'SOFTWARE\Classes\CLSID\{AD92D0A1-8ED8-4EBA-9D79-442A656843F1}\InprocServer32', '', '[INSTALLDIR]app\resources\native\VirtualCameraMediaSource.dll', 'FaroLinkVirtualCameraRegistration')"
Invoke-MsiSql "INSERT INTO ``Registry`` (``Registry``, ``Root``, ``Key``, ``Name``, ``Value``, ``Component_``) VALUES ('FaroLinkCameraThreading', 2, 'SOFTWARE\Classes\CLSID\{AD92D0A1-8ED8-4EBA-9D79-442A656843F1}\InprocServer32', 'ThreadingModel', 'Both', 'FaroLinkVirtualCameraRegistration')"
Invoke-MsiSql "INSERT INTO ``FeatureComponents`` (``Feature_``, ``Component_``) VALUES ('DefaultFeature', 'FaroLinkVirtualCameraRegistration')"
$database.Commit()
