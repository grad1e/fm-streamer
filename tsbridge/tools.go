//go:build tools

// Keeps gomobile's bind package in go.mod; `gomobile bind` needs it.
package tsbridge

import _ "golang.org/x/mobile/bind"
