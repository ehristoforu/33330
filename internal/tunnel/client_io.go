package tunnel

import (
	"context"
	"time"

	"github.com/framecraft/framecraft/internal/wire"
)

func (c *Client) Run(ctx context.Context, io PacketIO) error {
	errCh := make(chan error, 2)
	go func() {
		errCh <- c.downlink(ctx, io)
	}()
	go func() {
		errCh <- c.uplink(ctx, io)
	}()
	go c.keepalive(ctx)
	select {
	case <-ctx.Done():
		return nil
	case err := <-errCh:
		return err
	}
}

func (c *Client) uplink(ctx context.Context, io PacketIO) error {
	buf := make([]byte, 2048)
	for {
		n, err := io.ReadPacket(buf)
		if err != nil {
			return err
		}
		if n == 0 {
			continue
		}
		if c.raw {
			if err := c.sendRaw(ctx, buf[:n]); err != nil {
				return err
			}
			continue
		}
		seq := c.seq.Add(1)
		frags, err := wire.Split(seq, wire.TypeData, buf[:n], wire.MaxPayload)
		if err != nil {
			continue
		}
		for _, f := range frags {
			b, err := f.Marshal()
			if err != nil {
				return err
			}
			if err := c.sendRaw(ctx, b); err != nil {
				return err
			}
		}
	}
}

func (c *Client) sendRaw(ctx context.Context, b []byte) error {
	c.writeMu.Lock()
	defer c.writeMu.Unlock()
	return c.Channel.Send(ctx, b)
}

func (c *Client) downlink(ctx context.Context, io PacketIO) error {
	for {
		pkt, err := c.Channel.Recv(ctx)
		if err != nil {
			return err
		}
		if c.raw {
			if len(pkt) >= 2 && pkt[0] == wire.Magic0 && pkt[1] == wire.Magic1 {
				if f, err := wire.Parse(pkt); err == nil {
					c.deliverProbe(f)
				}
				continue
			}
			if len(pkt) == 0 || pkt[0] == 0xFF {
				continue
			}
			if len(pkt) >= 20 && pkt[0]>>4 == 4 {
				if _, err := io.WritePacket(pkt); err != nil {
					return err
				}
			}
			continue
		}
		f, err := wire.Parse(pkt)
		if err != nil {
			continue
		}
		switch f.Type {
		case wire.TypeData:
			p, ok := c.asm.Add(f)
			if !ok {
				continue
			}
			if _, err := io.WritePacket(p); err != nil {
				return err
			}
		case wire.TypePing:
			if b, err := (wire.Frame{Type: wire.TypePong, Seq: f.Seq, FragTotal: 1}).Marshal(); err == nil {
				_ = c.sendRaw(ctx, b)
			}
		case wire.TypeProbe, wire.TypeControl:
			c.deliverProbe(f)
		}
	}
}

func (c *Client) keepalive(ctx context.Context) {
	for {
		d := c.keepAlive
		if d <= 0 {
			d = time.Duration(8+randIntn(8)) * time.Second
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(d):
		}
		if c.raw {
			n := 25 + randIntn(20)
			pkt := make([]byte, n)
			for i := range pkt {
				pkt[i] = 0xFF
			}
			if err := c.sendRaw(ctx, pkt); err != nil {
				c.logf("keepalive: %v", err)
			}
			continue
		}
		seq := c.seq.Add(1)
		var payload []byte
		if n := 25 + randIntn(20); n > 0 {
			payload = make([]byte, n)
			randRead(payload)
		}
		if b, err := (wire.Frame{Type: wire.TypePing, Seq: seq, FragTotal: 1, Payload: payload}).Marshal(); err == nil {
			if err := c.sendRaw(ctx, b); err != nil {
				c.logf("keepalive: %v", err)
			}
		}
	}
}

func (c *Client) sendControl(ctx context.Context, s string, seq uint32) error {
	f := wire.Frame{Type: wire.TypeControl, Seq: seq, FragTotal: 1, Payload: []byte(s)}
	b, err := f.Marshal()
	if err != nil {
		return err
	}
	c.writeMu.Lock()
	defer c.writeMu.Unlock()
	return c.Channel.Send(ctx, b)
}
