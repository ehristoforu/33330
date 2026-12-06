package obfs

import (
	"bytes"
	"encoding/binary"
	"testing"
)

// Расширения и пара потоков перенесены из qWDTT 1.5.x: старый сервер видит
// обычный 12-байтный заголовок, новый отвечает 24-байтным и разрешает
// разделить трафик на «голос» и «видео».

func pair(t *testing.T) (client, server *Session) {
	t.Helper()
	key := DeriveKey("pw", SaltWDTT)
	var err error
	client, err = New(Config{Key: key, Mode: ModeUnified, Unified: true})
	if err != nil {
		t.Fatal(err)
	}
	server, err = New(Config{Key: key, Mode: ModeChacha, Compat: true, Announce: true})
	if err != nil {
		t.Fatal(err)
	}
	server.AnnounceDual()
	return client, server
}

func TestOfferMarksFirstPackets(t *testing.T) {
	c, _ := pair(t)
	c.OfferExtension()
	var marks int
	for i := 0; i < ExtOfferPackets+5; i++ {
		pkt, err := c.Wrap(make([]byte, 40))
		if err != nil {
			t.Fatal(err)
		}
		if len(pkt) < HeaderLenLegacy {
			t.Fatal("короткий кадр")
		}
		if pkt[1]&0x80 != 0 {
			marks++
		}
		if pkt[0]&0x10 != 0 {
			t.Fatal("до ответа сервера заголовок должен быть 12 байт")
		}
	}
	if marks != ExtOfferPackets {
		t.Fatalf("marker у %d пакетов, ожидалось %d", marks, ExtOfferPackets)
	}
}

func TestExtensionHeaderLayout(t *testing.T) {
	c, s := pair(t)
	c.OfferExtension()
	c.EnableExtension()
	pkt, err := c.Wrap(make([]byte, 200))
	if err != nil {
		t.Fatal(err)
	}
	if pkt[0]&0x10 == 0 || HeaderLenFull != 24 {
		t.Fatalf("нет расширения: % x", pkt[:24])
	}
	if binary.BigEndian.Uint16(pkt[12:14]) != 0xBEDE {
		t.Fatal("нет магического BEDE")
	}
	if binary.BigEndian.Uint16(pkt[14:16]) != 2 {
		t.Fatal("не два расширения")
	}
	if pkt[16] != 0x32 || pkt[20] != 0x51 {
		t.Fatalf("не abs-send-time/twcc: % x", pkt[16:24])
	}
	out, err := s.Unwrap(pkt)
	if err != nil {
		t.Fatalf("сервер не принял кадр с расширением: %v", err)
	}
	if len(out) != 200 {
		t.Fatalf("payload %d", len(out))
	}
	if !s.PeerExtension() {
		t.Fatal("сервер не заметил расширение")
	}
}

func TestPaddingOnlyOnSmallPackets(t *testing.T) {
	c, _ := pair(t)
	if _, err := c.Wrap(make([]byte, PadPayloadLimit+10)); err != nil {
		t.Fatal(err)
	}
	// Крупный пакет: паддинга нет, бит P снят.
	big, _ := c.Wrap(make([]byte, PadPayloadLimit+10))
	if big[0]&0x20 != 0 {
		t.Fatal("у крупного пакета выставлен бит паддинга")
	}
	// Мелкий: паддинг может быть, но бит P стоит только вместе с хвостом.
	small, _ := c.Wrap(make([]byte, 20))
	if small[0]&0x20 != 0 && small[len(small)-1] == 0 {
		t.Fatal("бит P без длины хвоста")
	}
}

func TestUnpaddedFrameReads(t *testing.T) {
	key := DeriveKey("pw", SaltWDTT)
	a, _ := New(Config{Key: key, Mode: ModeChacha})
	b, _ := New(Config{Key: key, Mode: ModeChacha})
	msg := bytes.Repeat([]byte{7}, 1400)
	for i := 0; i < 40; i++ {
		pkt, err := a.Wrap(msg)
		if err != nil {
			t.Fatal(err)
		}
		out, err := b.Unwrap(pkt)
		if err != nil {
			t.Fatalf("пакет %d: %v", i, err)
		}
		if !bytes.Equal(out, msg) {
			t.Fatalf("пакет %d: данные не совпали", i)
		}
	}
}

func TestReplayRejectsDuplicatesAndStrangers(t *testing.T) {
	key := DeriveKey("pw", SaltWDTT)
	s, _ := New(Config{Key: key, Mode: ModeChacha})
	pkt, _ := s.Wrap([]byte("data"))
	if !s.replay.Accept(key, pkt) {
		t.Fatal("первый пакет отклонён")
	}
	if s.replay.Accept(key, pkt) {
		t.Fatal("повтор принят")
	}
	// Чужой второй SSRC — не пара к первому.
	other := append([]byte(nil), pkt...)
	binary.BigEndian.PutUint32(other[8:12], 0xdeadbeef)
	if s.replay.Accept(key, other) {
		t.Fatal("принят чужой поток")
	}
}

func TestDualSplitsAudioAndVideo(t *testing.T) {
	c, s := pair(t)
	c.OfferExtension()
	c.EnableExtension()
	if !c.EnableDual() {
		t.Fatal("пара потоков не включилась")
	}
	audio, err := c.Wrap(make([]byte, 40))
	if err != nil {
		t.Fatal(err)
	}
	video, err := c.Wrap(make([]byte, 1200))
	if err != nil {
		t.Fatal(err)
	}
	if audio[1]&0x7f != AudioPT {
		t.Fatalf("мелкий пакет не аудио: PT=%d", audio[1]&0x7f)
	}
	if video[1]&0x7f != VideoPT {
		t.Fatalf("крупный пакет не видео: PT=%d", video[1]&0x7f)
	}
	if binary.BigEndian.Uint32(audio[8:12]) == binary.BigEndian.Uint32(video[8:12]) {
		t.Fatal("потоки должны иметь разные SSRC")
	}
	for _, pkt := range [][]byte{audio, video} {
		out, err := s.Unwrap(pkt)
		if err != nil {
			t.Fatalf("сервер не принял поток: %v", err)
		}
		if len(out) == 0 {
			t.Fatal("пустой payload")
		}
	}
	if !s.PeerDual() {
		t.Fatal("сервер не увидел пару потоков")
	}
}

// Без объявления сервера unified-клиент остаётся на одном потоке.
func TestUnifiedNeedsAnnouncement(t *testing.T) {
	key := DeriveKey("pw", SaltWDTT)
	c, _ := New(Config{Key: key, Mode: ModeUnified, Unified: true})
	c.OfferExtension()
	if c.EnableDual() {
		t.Fatal("пара включилась без расширения/объявления")
	}
	for i := 0; i < 3; i++ {
		pkt, err := c.Wrap(make([]byte, 1200))
		if err != nil {
			t.Fatal(err)
		}
		if pkt[1]&0x7f == VideoPT {
			t.Fatal("видео-поток без объявления")
		}
	}
}

// Полный цикл переговоров: клиент предлагает расширения, сервер объявляет
// пару потоков, обе стороны переключаются сами.
func TestClientServerNegotiation(t *testing.T) {
	key := DeriveKey("pw", SaltWDTT)
	cw, _ := New(Config{Key: key, Mode: ModeUnified, Unified: true})
	cr, _ := New(Config{Key: key, Mode: ModeChacha, Unified: true})
	sw, _ := New(Config{Key: key, Mode: ModeChacha, Announce: true})
	sr, _ := New(Config{Key: key, Mode: ModeChacha, Compat: true})

	cw.OfferExtension()
	cr.Link(cw)
	sw.AnnounceDual()
	sr.Link(sw)

	send := func(from, to *Session, size int) []byte {
		pkt, err := from.Wrap(make([]byte, size))
		if err != nil {
			t.Fatal(err)
		}
		out, err := to.Unwrap(pkt)
		if err != nil {
			t.Fatalf("кадр не принят: %v", err)
		}
		if len(out) != size {
			t.Fatalf("payload %d", len(out))
		}
		return pkt
	}

	send(cw, sr, 60)
	if !sw.state.ExtensionEnabled() {
		t.Fatal("сервер не переключился на расширения после marker-бита клиента")
	}
	srv := send(sw, cr, 60)
	if !cw.state.ExtensionEnabled() || !cw.state.DualEnabled() {
		t.Fatal("клиент не переключился на расширения и пару потоков")
	}
	if srv[0]&0x10 == 0 || srv[1]&0x80 == 0 {
		t.Fatalf("сервер не объявил пару: % x", srv[:2])
	}
	video := send(cw, sr, 1200)
	if !sw.state.DualEnabled() {
		t.Fatal("сервер не включил пару потоков после видео-пакета")
	}
	if video[1]&0x7f != VideoPT {
		t.Fatalf("крупный пакет не ушёл видео-потоком: PT=%d", video[1]&0x7f)
	}
	audio := send(cw, sr, 60)
	if audio[1]&0x7f != AudioPT {
		t.Fatalf("мелкий пакет не ушёл аудио-потоком: PT=%d", audio[1]&0x7f)
	}
}
