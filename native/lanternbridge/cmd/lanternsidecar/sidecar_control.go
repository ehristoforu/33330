package main

import (
	"bufio"
	"crypto/subtle"
	"encoding/json"
	"net"
	"strings"
	"time"

	"github.com/mbm110/msn-guard/lanternbridge"
)

func serveControl(listener net.Listener, token string) error {
	for {
		conn, err := listener.Accept()
		if err != nil {
			return err
		}
		go handleControl(conn, token)
	}
}

func handleControl(conn net.Conn, token string) {
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(310 * time.Second))

	line, err := bufio.NewReader(conn).ReadBytes('\n')
	if err != nil {
		_ = writeControl(conn, controlResponse{OK: false, Error: "invalid request"})
		return
	}
	var request controlRequest
	if err := json.Unmarshal(line, &request); err != nil {
		_ = writeControl(conn, controlResponse{OK: false, Error: "invalid JSON"})
		return
	}
	if request.Token == "" || subtle.ConstantTimeCompare([]byte(request.Token), []byte(token)) != 1 {
		_ = writeControl(conn, controlResponse{OK: false, Error: "unauthorized"})
		return
	}

	switch {
	case request.Method == "GET" && request.Path == "/health":
		// Control readiness is deliberately independent from Lantern's network
		// prewarm/config fetch. MLM's proven wrapper starts the core, publishes
		// its local listeners, then tests the data path separately. Returning
		// false here while Radiance is fetching config made Android abort at the
		// 10-second control deadline and never reach /connect.
		_ = writeControl(conn, controlResponse{OK: true, Status: "ready"})

	case request.Method == "POST" && request.Path == "/connect":
		timeoutSeconds := int64(180)
		var body struct {
			TimeoutSeconds int64 `json:"timeout_seconds"`
		}
		if len(request.Body) > 0 {
			_ = json.Unmarshal(request.Body, &body)
		}
		if body.TimeoutSeconds > 0 {
			timeoutSeconds = body.TimeoutSeconds
		}
		if err := lanternbridge.Connect(timeoutSeconds); err != nil {
			_ = writeControl(conn, controlResponse{
				OK: false, Status: lanternbridge.Status(), Error: err.Error(),
			})
			return
		}
		_ = writeControl(conn, controlResponse{OK: true, Status: lanternbridge.Status()})

	case request.Method == "POST" && request.Path == "/cancel":
		lanternbridge.CancelConnect()
		_ = writeControl(conn, controlResponse{OK: true, Status: lanternbridge.Status()})

	case request.Method == "POST" && request.Path == "/disconnect":
		if err := lanternbridge.Disconnect(); err != nil {
			_ = writeControl(conn, controlResponse{
				OK: false, Status: lanternbridge.Status(), Error: err.Error(),
			})
			return
		}
		_ = writeControl(conn, controlResponse{OK: true, Status: lanternbridge.Status()})

	case request.Method == "GET" && request.Path == "/status":
		status := lanternbridge.Status()
		_ = writeControl(conn, controlResponse{
			OK: status == "connected", Status: status, Error: lanternbridge.LastError(),
		})

	case request.Method == "GET" && request.Path == "/traffic":
		var totals struct {
			Tx int64 `json:"tx"`
			Rx int64 `json:"rx"`
		}
		_ = json.Unmarshal([]byte(lanternbridge.TrafficJSON()), &totals)
		_ = writeControl(conn, controlResponse{OK: true, Tx: totals.Tx, Rx: totals.Rx})

	case request.Method == "GET" && request.Path == "/servers":
		_ = writeControl(conn, controlResponse{
			OK:     true,
			Status: lanternbridge.Status(),
			Data:   json.RawMessage(lanternbridge.ServersJSON()),
		})

	case request.Method == "POST" && request.Path == "/select":
		var body struct {
			Tag string `json:"tag"`
		}
		if len(request.Body) > 0 {
			_ = json.Unmarshal(request.Body, &body)
		}
		if err := lanternbridge.SelectServer(body.Tag); err != nil {
			_ = writeControl(conn, controlResponse{
				OK: false, Status: lanternbridge.Status(), Error: err.Error(),
			})
			return
		}
		_ = writeControl(conn, controlResponse{
			OK:     true,
			Status: lanternbridge.Status(),
			Data:   json.RawMessage(lanternbridge.ServersJSON()),
		})

	case request.Method == "POST" && request.Path == "/pool":
		// MSN 3.4.12: evict the other pool's servers from the manager so the
		// picker reflects the switch at once; the new pool's RADIANCE_POOL
		// env applies on the next sidecar boot (the caller restarts it).
		var body struct {
			Pool string `json:"pool"`
		}
		if len(request.Body) > 0 {
			_ = json.Unmarshal(request.Body, &body)
		}
		if err := lanternbridge.SwitchPool(body.Pool); err != nil {
			_ = writeControl(conn, controlResponse{
				OK: false, Status: lanternbridge.Status(), Error: err.Error(),
			})
			return
		}
		_ = writeControl(conn, controlResponse{
			OK:     true,
			Status: lanternbridge.Status(),
			Data:   json.RawMessage(lanternbridge.ServersJSON()),
		})

	case request.Method == "POST" && request.Path == "/ping":
		// Blocking probe of every server (up to ~60s); the connection deadline
		// above already covers it.
		if err := lanternbridge.PingServers(); err != nil {
			_ = writeControl(conn, controlResponse{
				OK: false, Status: lanternbridge.Status(), Error: err.Error(),
			})
			return
		}
		_ = writeControl(conn, controlResponse{
			OK:     true,
			Status: lanternbridge.Status(),
			Data:   json.RawMessage(lanternbridge.ServersJSON()),
		})

	default:
		_ = writeControl(conn, controlResponse{OK: false, Error: "unknown control request"})
	}
}

func writeControl(conn net.Conn, response controlResponse) error {
	encoder := json.NewEncoder(conn)
	return encoder.Encode(response)
}

func isLoopbackAddress(address string) bool {
	host, _, err := net.SplitHostPort(address)
	if err != nil {
		return false
	}
	ip := net.ParseIP(strings.Trim(host, "[]"))
	return ip != nil && ip.IsLoopback()
}
