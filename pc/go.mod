module echo-system

go 1.27.5

replace golang.org/x/sys => github.com/golang/sys v0.38.0

replace echo-maps => ../maps/pc // la partie libre

require (
	echo-maps v0.0.0
	github.com/coder/websocket v1.8.14
	github.com/skip2/go-qrcode v0.0.0-20200617195104-da1b6568686e
	golang.org/x/sys v0.0.0-20210218145245-beda7e5e158e
)

require (
	github.com/jchv/go-webview2 v0.0.0-20260205173254-56598839c808 // indirect
	github.com/jchv/go-winloader v0.0.0-20250406163304-c1995be93bd1 // indirect
)
