package proxy

import (
	"crypto/subtle"
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"net"
)

// socksCredentials is the username and password clients must present.
type socksCredentials struct{ username, password string }

func SOCKSCredentials(username, password string) *socksCredentials {
	if username == "" {
		return nil
	}
	return &socksCredentials{username: username, password: password}
}

// errSOCKSAuth reports a client that did not authenticate.
var errSOCKSAuth = errors.New("SOCKS5 authentication failed")

func handshakeSOCKS5(conn net.Conn) (string, byte, error) {
	return handshakeSOCKS5Auth(conn, nil)
}

// handshakeSOCKS5Auth negotiates the method and reads a CONNECT request;
// anything else is an unsupported command.
func handshakeSOCKS5Auth(conn net.Conn, auth *socksCredentials) (string, byte, error) {
	command, target, reply, err := handshakeSOCKS5Request(conn, auth)
	if err == nil && command != socksCmdConnect {
		return "", socksReplyCmdUnsup, &unsupportedCommandError{cmd: command}
	}
	return target, reply, err
}

// handshakeSOCKS5Request negotiates the method (no authentication, or
// username/password when auth is set), then reads the request: CONNECT, with
// its target, or UDP ASSOCIATE, whose address is ignored (the client's first
// packet says where it sends from).
func handshakeSOCKS5Request(conn net.Conn, auth *socksCredentials) (byte, string, byte, error) {
	header := make([]byte, 2)
	if _, err := io.ReadFull(conn, header); err != nil {
		return 0, "", 0, err
	}
	if header[0] != socksVersion5 {
		return 0, "", 0, fmt.Errorf("unexpected SOCKS version %d", header[0])
	}

	methods := make([]byte, int(header[1]))
	if _, err := io.ReadFull(conn, methods); err != nil {
		return 0, "", 0, err
	}

	wanted := byte(socksAuthNoAuth)
	if auth != nil {
		wanted = socksAuthUserPass
	}
	method := byte(socksAuthNoAccept)
	for _, candidate := range methods {
		if candidate == wanted {
			method = wanted
			break
		}
	}
	if _, err := conn.Write([]byte{socksVersion5, method}); err != nil {
		return 0, "", 0, err
	}
	if method == socksAuthNoAccept {
		if auth != nil {
			return 0, "", 0, fmt.Errorf("%w: the client does not offer username/password", errSOCKSAuth)
		}
		return 0, "", 0, fmt.Errorf("no supported SOCKS auth methods")
	}
	if method == socksAuthUserPass {
		if err := checkSOCKSUserPass(conn, auth); err != nil {
			return 0, "", 0, err
		}
	}

	reqHeader := make([]byte, 4)
	if _, err := io.ReadFull(conn, reqHeader); err != nil {
		return 0, "", 0, err
	}
	if reqHeader[0] != socksVersion5 {
		return 0, "", socksReplyFailure, fmt.Errorf("unexpected request version %d", reqHeader[0])
	}
	if reqHeader[1] != socksCmdConnect && reqHeader[1] != socksCmdUDP {
		return 0, "", socksReplyCmdUnsup, &unsupportedCommandError{cmd: reqHeader[1]}
	}

	host, err := readSOCKSAddr(conn, reqHeader[3])
	if err != nil {
		if errors.Is(err, errUnsupportedAddrType) {
			return 0, "", socksReplyAtypUnsup, err
		}
		return 0, "", socksReplyFailure, err
	}

	portBytes := make([]byte, 2)
	if _, err := io.ReadFull(conn, portBytes); err != nil {
		return 0, "", socksReplyFailure, err
	}
	port := binary.BigEndian.Uint16(portBytes)
	return reqHeader[1], net.JoinHostPort(host, fmt.Sprintf("%d", port)), socksReplySuccess, nil
}

// checkSOCKSUserPass runs the RFC 1929 sub-negotiation.
func checkSOCKSUserPass(conn net.Conn, auth *socksCredentials) error {
	header := make([]byte, 2)
	if _, err := io.ReadFull(conn, header); err != nil {
		return err
	}
	if header[0] != socksUserPassVer {
		return fmt.Errorf("%w: unexpected sub-negotiation version %d", errSOCKSAuth, header[0])
	}
	username := make([]byte, int(header[1]))
	if _, err := io.ReadFull(conn, username); err != nil {
		return err
	}
	plen := make([]byte, 1)
	if _, err := io.ReadFull(conn, plen); err != nil {
		return err
	}
	password := make([]byte, int(plen[0]))
	if _, err := io.ReadFull(conn, password); err != nil {
		return err
	}
	userOK := subtle.ConstantTimeCompare(username, []byte(auth.username)) == 1
	passOK := subtle.ConstantTimeCompare(password, []byte(auth.password)) == 1
	if !userOK || !passOK {
		_, _ = conn.Write([]byte{socksUserPassVer, 0x01})
		return fmt.Errorf("%w: wrong username or password", errSOCKSAuth)
	}
	_, err := conn.Write([]byte{socksUserPassVer, 0x00})
	return err
}
