package main

import (
	"encoding/base64"
	"testing"
)

func TestParseReservedFormats(t *testing.T) {
	cases := map[string][3]byte{
		"108, 125, 1": {108, 125, 1},
		"bH0B":        {108, 125, 1},
		"6c7d01":      {108, 125, 1},
		"":            {0, 0, 0},
	}
	for raw, want := range cases {
		if got := parseReserved(raw); got != want {
			t.Fatalf("%q: got %v want %v", raw, got, want)
		}
	}
}

func TestParseRegResponseWrappedAndFlat(t *testing.T) {
	wrapped := []byte(`{"success":true,"result":{"id":"dev-1","token":"tok","warp_enabled":true,"config":{"client_id":"bH0B","peers":[{"public_key":"peerkey"}],"interface":{"addresses":{"v4":"172.16.0.2/32","v6":"2606:4700::2/128"}}}}}`)
	reg, err := parseRegResponse(wrapped)
	if err != nil {
		t.Fatal(err)
	}
	if reg.ID != "dev-1" || reg.Token != "tok" || reg.ClientID != "bH0B" {
		t.Fatalf("unexpected reg: %+v", reg)
	}
	id := buildIdentity("priv", "pub", reg)
	if id.AddressV4 != "172.16.0.2" || id.AddressV6 != "2606:4700::2" {
		t.Fatalf("addresses: %+v", id)
	}
	if id.PeerPublicKey != "peerkey" || id.Reserved[0] != 108 || id.Reserved[2] != 1 {
		t.Fatalf("identity: %+v", id)
	}
	flat := []byte(`{"id":"dev-2","token":"tok2","config":{"peers":[],"interface":{"addresses":{"v4":"172.16.0.3/32"}}}}`)
	reg2, err := parseRegResponse(flat)
	if err != nil {
		t.Fatal(err)
	}
	if reg2.ID != "dev-2" {
		t.Fatalf("flat id: %+v", reg2)
	}
	if _, err := parseRegResponse([]byte(`{"success":false}`)); err == nil {
		t.Fatal("expected rejection")
	}
	priv, pub, err := newKeypair()
	if err != nil {
		t.Fatal(err)
	}
	privRaw, err := base64.StdEncoding.DecodeString(priv)
	if err != nil || len(privRaw) != 32 {
		t.Fatalf("private key: len=%d err=%v", len(privRaw), err)
	}
	pubRaw, err := base64.StdEncoding.DecodeString(pub)
	if err != nil || len(pubRaw) != 32 {
		t.Fatalf("public key: len=%d err=%v", len(pubRaw), err)
	}
}
