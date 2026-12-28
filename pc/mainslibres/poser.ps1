# Lancé par l'installateur, en administrateur. Windows n'accepte ce paquet que si son certificat est connu : on l'ajoute, on pose le paquet, on le retire.
$ErrorActionPreference = 'Stop'
Get-AppxPackage EchoSystem.MainsLibres | Remove-AppxPackage
$c = Import-Certificate -FilePath $PSScriptRoot\mains-libres.cer -CertStoreLocation Cert:\LocalMachine\TrustedPeople
try { Add-AppxPackage -Path $PSScriptRoot\mains-libres.msix }
finally { Remove-Item "Cert:\LocalMachine\TrustedPeople\$($c.Thumbprint)" }
