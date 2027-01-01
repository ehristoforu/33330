package turn

import (
	"context"
	"errors"
	"net"
	"time"
)

func (c *Client) CreatePermission(ctx context.Context, peer *net.UDPAddr) error {
	return c.Bind(ctx, peer)
}

func (c *Client) Bind(ctx context.Context, peer *net.UDPAddr) error {
	if c.relay == nil {
		return errors.New("turn: not allocated")
	}
	if ctx == nil {
		ctx = context.Background()
	}
	done := make(chan error, 1)
	go func() { done <- c.tc.CreatePermission(peer) }()
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		return ctx.Err()
	case <-time.After(15 * time.Second):
		return errors.New("turn: permission timeout")
	}
}

func (c *Client) WriteTo(p []byte, peer *net.UDPAddr) error {
	if len(p) > 65531 {
		return errors.New("turn: payload too large")
	}
	if c.relay == nil {
		return errors.New("turn: not allocated")
	}
	_, err := c.relay.WriteTo(p, peer)
	return err
}

func (c *Client) ReadPacket(ctx context.Context) ([]byte, error) {
	if ctx == nil {
		ctx = context.Background()
	}
	if c.relay == nil {
		return nil, errors.New("turn: not allocated")
	}
	type res struct {
		n   int
		err error
		buf []byte
	}
	if dl, ok := ctx.Deadline(); ok {
		_ = c.relay.SetReadDeadline(dl)
	} else {
		_ = c.relay.SetReadDeadline(time.Time{})
	}
	ch := make(chan res, 1)
	go func() {
		buf := make([]byte, 65536)
		n, _, err := c.relay.ReadFrom(buf)
		ch <- res{n: n, err: err, buf: buf[:n]}
	}()
	select {
	case r := <-ch:
		if r.err != nil {
			return nil, r.err
		}
		return r.buf, nil
	case <-ctx.Done():
		return nil, ctx.Err()
	}
}

func (c *Client) Refresh(ctx context.Context) error {
	if ctx == nil {
		ctx = context.Background()
	}
	done := make(chan error, 1)
	go func() { _, err := c.tc.SendBindingRequest(); done <- err }()
	select {
	case err := <-done:
		return err
	case <-ctx.Done():
		return ctx.Err()
	}
}

func (c *Client) Close() error {
	if c.relay != nil {
		_ = c.relay.Close()
	}
	if c.tc != nil {
		c.tc.Close()
	}
	return nil
}
