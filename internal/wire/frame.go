// Package wire defines the Unitt frame format and fragmentation.
//
// Header layout (big endian):
//
//	0..1  magic "UN"
//	2     version (1)
//	3     type (1 data, 2 control, 3 ping, 4 pong)
//	4..7  seq
//	8     fragment index
//	9     fragment total
//	10..11 payload length
//	12..  payload
package wire

import (
	"encoding/binary"
	"errors"
	"fmt"
	"io"
	"sync"
	"time"
)

const (
	Magic0  = 0x55
	Magic1  = 0x4E
	Version = 1

	HeaderLen = 12

	TypeData    = 1
	TypeControl = 2
	TypePing    = 3
	TypePong    = 4
	// TypeProbe carries bulk payload for speed probes. It is sent only in
	// response to an explicit PROBE request; старые клиенты его не получают.
	TypeProbe = 5

	MaxPayload   = 1200
	MaxPacket    = 2048
	MaxDatagram  = 1272
	MaxStreamMsg = 1 << 16
)

var (
	ErrShort    = errors.New("wire: short frame")
	ErrMagic    = errors.New("wire: bad magic")
	ErrVersion  = errors.New("wire: bad version")
	ErrType     = errors.New("wire: bad type")
	ErrLength   = errors.New("wire: bad length")
	ErrTooLarge = errors.New("wire: frame too large")
	ErrFragment = errors.New("wire: bad fragment")
)

type Frame struct {
	Type      uint8
	Seq       uint32
	FragIndex uint8
	FragTotal uint8
	Payload   []byte
}

func (f Frame) Marshal() ([]byte, error) {
	if len(f.Payload) > MaxPacket {
		return nil, ErrTooLarge
	}
	if f.FragTotal == 0 {
		f.FragTotal = 1
	}
	if f.FragIndex >= f.FragTotal {
		return nil, ErrFragment
	}
	b := make([]byte, HeaderLen+len(f.Payload))
	b[0], b[1] = Magic0, Magic1
	b[2] = Version
	b[3] = f.Type
	binary.BigEndian.PutUint32(b[4:8], f.Seq)
	b[8] = f.FragIndex
	b[9] = f.FragTotal
	binary.BigEndian.PutUint16(b[10:12], uint16(len(f.Payload)))
	copy(b[HeaderLen:], f.Payload)
	return b, nil
}

func Parse(b []byte) (Frame, error) {
	var f Frame
	if len(b) < HeaderLen {
		return f, ErrShort
	}
	if b[0] != Magic0 || b[1] != Magic1 {
		return f, ErrMagic
	}
	if b[2] != Version {
		return f, ErrVersion
	}
	if b[3] < TypeData || b[3] > TypeProbe {
		return f, ErrType
	}
	f.Type = b[3]
	f.Seq = binary.BigEndian.Uint32(b[4:8])
	f.FragIndex = b[8]
	f.FragTotal = b[9]
	n := int(binary.BigEndian.Uint16(b[10:12]))
	if n != len(b)-HeaderLen {
		return f, ErrLength
	}
	if f.FragTotal == 0 || f.FragIndex >= f.FragTotal {
		return f, ErrFragment
	}
	f.Payload = append([]byte(nil), b[HeaderLen:]...)
	return f, nil
}

// WriteStream writes a length-prefixed frame for stream transports.
func WriteStream(w io.Writer, f Frame) error {
	b, err := f.Marshal()
	if err != nil {
		return err
	}
	var l [2]byte
	binary.BigEndian.PutUint16(l[:], uint16(len(b)))
	if _, err := w.Write(l[:]); err != nil {
		return err
	}
	_, err = w.Write(b)
	return err
}

func ReadStream(r io.Reader) (Frame, error) {
	var l [2]byte
	if _, err := io.ReadFull(r, l[:]); err != nil {
		return Frame{}, err
	}
	n := int(binary.BigEndian.Uint16(l[:]))
	if n < HeaderLen || n > MaxStreamMsg {
		return Frame{}, ErrLength
	}
	b := make([]byte, n)
	if _, err := io.ReadFull(r, b); err != nil {
		return Frame{}, err
	}
	return Parse(b)
}

// Split fragments a payload. A single-frame packet is still a fragment with
// FragIndex=0, FragTotal=1.
func Split(seq uint32, typ uint8, payload []byte, max int) ([]Frame, error) {
	if max <= 0 || max > MaxPacket {
		max = MaxPayload
	}
	if len(payload) > MaxPacket {
		return nil, ErrTooLarge
	}
	if len(payload) <= max {
		return []Frame{{Type: typ, Seq: seq, FragTotal: 1, Payload: payload}}, nil
	}
	total := (len(payload) + max - 1) / max
	if total > 255 {
		return nil, ErrTooLarge
	}
	out := make([]Frame, 0, total)
	for i := 0; i < total; i++ {
		end := (i + 1) * max
		if end > len(payload) {
			end = len(payload)
		}
		out = append(out, Frame{
			Type:      typ,
			Seq:       seq,
			FragIndex: uint8(i),
			FragTotal: uint8(total),
			Payload:   payload[i*max : end],
		})
	}
	return out, nil
}

// Assembler reassembles fragmented frames. It is safe for concurrent use and
// drops stale entries after timeout.
type Assembler struct {
	mu      sync.Mutex
	parts   map[uint32]*partial
	timeout time.Duration
	stride  int
}

type partial struct {
	total   uint8
	created time.Time
	seen    []bool
	buf     []byte
	got     int
	size    int
}

func NewAssembler() *Assembler {
	return &Assembler{parts: make(map[uint32]*partial), timeout: 300 * time.Millisecond, stride: MaxPayload}
}

// NewAssemblerSize is used when the encoder fragments with a non-default
// payload size. Both peers must agree on the stride.
func NewAssemblerSize(stride int) *Assembler {
	if stride <= 0 || stride > MaxPacket {
		stride = MaxPayload
	}
	return &Assembler{parts: make(map[uint32]*partial), timeout: 300 * time.Millisecond, stride: stride}
}

func (a *Assembler) Add(f Frame) ([]byte, bool) {
	if f.FragTotal == 1 {
		return f.Payload, true
	}
	now := time.Now()
	a.mu.Lock()
	defer a.mu.Unlock()
	for k, p := range a.parts {
		if now.Sub(p.created) > a.timeout {
			delete(a.parts, k)
		}
	}
	p := a.parts[f.Seq]
	if p == nil {
		p = &partial{
			total:   f.FragTotal,
			created: now,
			seen:    make([]bool, f.FragTotal),
		}
		a.parts[f.Seq] = p
	}
	if p.total != f.FragTotal || int(f.FragIndex) >= len(p.seen) || p.seen[f.FragIndex] {
		return nil, false
	}
	p.seen[f.FragIndex] = true
	p.got++
	// Fragment sizes are fixed except the last; grow as needed.
	off := int(f.FragIndex) * a.stride
	need := off + len(f.Payload)
	if need > len(p.buf) {
		p.buf = append(p.buf, make([]byte, need-len(p.buf))...)
	}
	copy(p.buf[off:], f.Payload)
	if need > p.size {
		p.size = need
	}
	if p.got != int(p.total) {
		return nil, false
	}
	delete(a.parts, f.Seq)
	out := make([]byte, p.size)
	copy(out, p.buf[:p.size])
	return out, true
}

func (f Frame) String() string {
	return fmt.Sprintf("frame{type=%d seq=%d frag=%d/%d len=%d}", f.Type, f.Seq, f.FragIndex+1, f.FragTotal, len(f.Payload))
}
