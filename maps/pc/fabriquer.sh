#!/bin/sh
# Fabrique Echo-maps pour Windows et son installateur dans out/.
set -eu
cd "$(dirname "$0")"
V=$(cat ../../VERSION)
mkdir -p ../../out
go run github.com/tc-hib/go-winres@v0.3.3 make --in winres/maps.json --arch amd64 --product-version "$V" --file-version "$V"
GOOS=windows GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags "-s -w -H windowsgui -X main.version=$V" -o ../../out/echo-maps.exe .
rm -f rsrc_windows_*.syso
makensis -V2 -INPUTCHARSET UTF8 -DVERSION="$V" installer.nsi
