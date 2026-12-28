# Lancé par l'installateur, en administrateur. Windows n'accepte ce paquet que si son certificat est connu : on l'ajoute, on pose le paquet, on le retire.
# Un paquet se pose compte par compte : il faut celui dont le bureau est ouvert, qui n'est pas toujours celui de l'administrateur.
# pose.txt garde ce qui s'est passé. Sa dernière ligne est « pose » ou le code de l'erreur, qu'Echo-system affiche.
param([string]$Dossier)
$ErrorActionPreference = 'Stop'
$debut = Get-Date
$notes = @("$debut, Windows $([Environment]::OSVersion.Version)")
$msix = Join-Path $PSScriptRoot 'mains-libres.msix'
$certificat = $null

function Pose { [bool](Get-AppxPackage EchoSystem.MainsLibres -User $script:sid | Where-Object Status -eq 'Ok') }
function Essayer($nom, $faire) {
  try { & $faire } catch { $script:notes += "$nom : $_" }
}

Essayer 'ancien paquet' { Get-AppxPackage EchoSystem.MainsLibres -AllUsers | Remove-AppxPackage -AllUsers }
Essayer 'certificat' { $script:certificat = Import-Certificate -FilePath (Join-Path $PSScriptRoot 'mains-libres.cer') -CertStoreLocation Cert:\LocalMachine\TrustedPeople }
Essayer 'compte' {
  $session = (Get-Process -Id $PID).SessionId
  $bureau = Get-CimInstance Win32_Process -Filter "Name='explorer.exe'" | Sort-Object { $_.SessionId -ne $session } | Select-Object -First 1
  $script:sid = (Invoke-CimMethod -InputObject $bureau -MethodName GetOwnerSid).Sid
}
if (-not $sid) { $sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value }
if ($sid -ne [Security.Principal.WindowsIdentity]::GetCurrent().User.Value) { $notes += 'installé avec un autre compte que celui du bureau' }

Essayer 'pose par le compte du bureau' {
  $tache = 'Echo-system, pose'
  $commande = "-NoProfile -WindowStyle Hidden -Command `"Add-AppxPackage -Path '$msix'`""
  Register-ScheduledTask $tache -Force -Action (New-ScheduledTaskAction -Execute powershell.exe -Argument $commande) `
    -Principal (New-ScheduledTaskPrincipal -UserId $sid -LogonType Interactive) -Settings (New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries) | Out-Null
  try {
    Start-ScheduledTask $tache
    for ($i = 0; $i -lt 120 -and -not (Pose); $i++) {
      Start-Sleep -Milliseconds 500
      if ($i -gt 4 -and (Get-ScheduledTask $tache).State -ne 'Running') { break }
    }
  } finally { Unregister-ScheduledTask $tache -Confirm:$false }
}
if (-not (Pose)) { Essayer 'pose directe' { Add-AppxPackage -Path $msix } }

$fin = 'pose'
if (-not (Pose)) {
  Essayer 'journal de Windows' {
    $script:notes += Get-WinEvent -FilterHashtable @{ LogName = 'Microsoft-Windows-AppXDeploymentServer/Operational'; Level = 2, 3; StartTime = $debut } | Select-Object -First 12 | ForEach-Object { "$($_.Id) $($_.Message)" }
  }
  $fin = if ("$notes" -match '0x8[0-9A-Fa-f]{7}') { $Matches[0] } else { 'raison-inconnue' }
}
Essayer 'certificat retiré' { if ($certificat) { Remove-Item "Cert:\LocalMachine\TrustedPeople\$($certificat.Thumbprint)" } }
[IO.File]::WriteAllLines((Join-Path $Dossier 'pose.txt'), [string[]]($notes + $fin))
