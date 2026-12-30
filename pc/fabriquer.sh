#!/bin/sh
# Fabrique les programmes Windows et l'installateur dans out/.
set -eu
cd "$(dirname "$0")"
V=$(cat ../VERSION)
mkdir -p ../out
for app in echo-system messages contacts telephone fichiers galerie navigateur; do
  go run github.com/tc-hib/go-winres@v0.3.3 make --in "winres/$app.json" --arch amd64 --product-version "$V" --file-version "$V"
  GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -H windowsgui -X main.app=$app" -o "../out/$app.exe" .
  rm -f rsrc_windows_*.syso
done
makensis -V2 -INPUTCHARSET UTF8 -DVERSION="$V" installer.nsi
