# Fabrique out\mains-libres.exe, .msix et .cer, sur Windows.
# Le certificat est créé pour l'occasion et sa clé n'est jamais gardée : l'installateur ne lui fait confiance que le temps de poser ce paquet.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$env:RUSTFLAGS = '-C target-feature=+crt-static' # sinon il réclame vcruntime140.dll, que tous les PC n'ont pas
cargo test --release
if ($LASTEXITCODE) { throw 'cargo test' }
cargo build --release
if ($LASTEXITCODE) { throw 'cargo' }
$sortie = Join-Path $PSScriptRoot '..\..\out'
$p = Join-Path $env:TEMP 'mains-libres'
Remove-Item -Recurse -Force $p -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $p, $sortie | Out-Null
Copy-Item target\release\echo-mains-libres.exe $p
Copy-Item target\release\echo-mains-libres.exe $sortie\mains-libres.exe
Copy-Item ..\ui\telephone.png $p\logo.png
$version = (Get-Content ..\..\VERSION).Trim() + '.0'
(Get-Content AppxManifest.xml -Raw).Replace('Version="0.0.0.0"', "Version=`"$version`"") | Set-Content -Encoding utf8 $p\AppxManifest.xml
$sdk = Get-ChildItem 'C:\Program Files (x86)\Windows Kits\10\bin\10.*\x64\makeappx.exe' | Sort-Object FullName | Select-Object -Last 1 -ExpandProperty DirectoryName
& $sdk\makeappx.exe pack /o /d $p /p $sortie\mains-libres.msix
if ($LASTEXITCODE) { throw 'makeappx' }
$c = New-SelfSignedCertificate -Type Custom -Subject 'CN=Echo-system' -KeyUsage DigitalSignature -CertStoreLocation Cert:\CurrentUser\My -NotAfter (Get-Date).AddYears(10) `
  -TextExtension '2.5.29.37={text}1.3.6.1.5.5.7.3.3', '2.5.29.19={text}'
& $sdk\signtool.exe sign /fd SHA256 /sha1 $c.Thumbprint $sortie\mains-libres.msix
if ($LASTEXITCODE) { throw 'signtool' }
Export-Certificate -Cert $c -FilePath $sortie\mains-libres.cer | Out-Null
Remove-Item "Cert:\CurrentUser\My\$($c.Thumbprint)" -DeleteKey
