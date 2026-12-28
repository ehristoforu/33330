package server

import (
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"sync"
	"time"

	"github.com/framecraft/framecraft/internal/config"
	"github.com/framecraft/framecraft/internal/tunnel"
)

type Store struct {
	mu     sync.RWMutex
	path   string
	cfg    *config.ServerConfig
	subnet *net.IPNet
	byPass map[string]*config.Access
	byID   map[string]*config.Access
	usedIP map[string]string
	dirty  bool
	stop   chan struct{}
	debug  func(string, ...any)
}

func NewStore(cfg *config.ServerConfig, dir string) (*Store, error) {
	_, subnet, err := net.ParseCIDR(cfg.Subnet)
	if err != nil {
		return nil, err
	}
	s := &Store{
		path:   cfg.AccessPath(dir),
		cfg:    cfg,
		subnet: subnet,
		byPass: make(map[string]*config.Access),
		byID:   make(map[string]*config.Access),
		usedIP: make(map[string]string),
		stop:   make(chan struct{}),
		debug:  func(string, ...any) {},
	}
	if err := s.load(); err != nil {
		if !os.IsNotExist(err) {
			return nil, err
		}
		s.seed()
		if err := s.save(); err != nil {
			return nil, err
		}
	}
	go s.flushLoop()
	return s, nil
}

func (s *Store) load() error {
	b, err := os.ReadFile(s.path)
	if err != nil {
		return err
	}
	var payload struct {
		Access []config.Access `json:"access"`
	}
	if err := json.Unmarshal(b, &payload); err != nil {
		return err
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range payload.Access {
		a := &payload.Access[i]
		if a.Devices == nil {
			a.Devices = make(map[string]config.Device)
		}
		s.byPass[a.Password] = a
		s.byID[a.ID] = a
		for devID, d := range a.Devices {
			s.usedIP[d.IP] = a.ID + "/" + devID
		}
	}
	return nil
}

func (s *Store) seed() {
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.cfg.Access {
		a := &s.cfg.Access[i]
		if a.ID == "" {
			a.ID = fmt.Sprintf("a%d", i+1)
		}
		if a.Devices == nil {
			a.Devices = make(map[string]config.Device)
		}
		s.byPass[a.Password] = a
		s.byID[a.ID] = a
	}
}

func (s *Store) Save() error {
	s.mu.RLock()
	var list []config.Access
	for _, a := range s.byID {
		list = append(list, *a)
	}
	s.mu.RUnlock()
	payload := struct {
		Access []config.Access `json:"access"`
	}{Access: list}
	return config.Save(s.path, payload)
}

func (s *Store) save() error {
	s.mu.Lock()
	s.dirty = false
	s.mu.Unlock()
	return s.Save()
}

func (s *Store) flushLoop() {
	t := time.NewTicker(30 * time.Second)
	defer t.Stop()
	for {
		select {
		case <-s.stop:
			return
		case <-t.C:
			s.mu.Lock()
			d := s.dirty
			s.mu.Unlock()
			if d {
				_ = s.save()
			}
		}
	}
}

func (s *Store) Close() error {
	close(s.stop)
	return s.Save()
}

func (s *Store) Authenticate(password, deviceID string) (*config.Access, *config.Device, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	a := s.byPass[password]
	if a == nil {
		return nil, nil, errors.New("wrong password")
	}
	if a.Disabled {
		return nil, nil, errors.New("deactivated")
	}
	if a.ExpiresAt > 0 && time.Now().Unix() > a.ExpiresAt {
		return nil, nil, errors.New("expired")
	}
	if deviceID == "" {
		deviceID = "unknown"
	}
	if d, ok := a.Devices[deviceID]; ok {
		return a, &d, nil
	}
	if a.MaxDevices > 0 && len(a.Devices) >= a.MaxDevices {
		return nil, nil, errors.New("device limit")
	}
	return a, &config.Device{ID: deviceID}, nil
}

func (s *Store) AssignDevice(a *config.Access, deviceID, hintIP string) (*config.Device, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if deviceID == "" {
		deviceID = "unknown"
	}
	if d, ok := a.Devices[deviceID]; ok {
		return &d, nil
	}
	ip := hintIP
	if ip == "" {
		var err error
		ip, err = s.nextIPLocked()
		if err != nil {
			return nil, err
		}
	}
	d := config.Device{ID: deviceID, IP: ip, LastSeen: time.Now().Unix()}
	a.Devices[deviceID] = d
	s.usedIP[ip] = a.ID + "/" + deviceID
	s.dirty = true
	return &d, nil
}

func (s *Store) nextIPLocked() (string, error) {
	base := s.subnet.IP.To4()
	if base == nil {
		return "", errors.New("subnet is not IPv4")
	}
	ones, bits := s.subnet.Mask.Size()
	if bits != 32 || ones > 30 {
		return "", errors.New("subnet too small")
	}
	start := ipToUint(base) + 2
	count := uint32(1) << (32 - ones)
	for i := uint32(0); i < count-3; i++ {
		ip := uintToIP(start + i)
		if _, ok := s.usedIP[ip.String()]; !ok {
			return ip.String(), nil
		}
	}
	return "", errors.New("no free ip")
}

func (s *Store) Touch(accessID, deviceID string, up, down int64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.byID[accessID]
	if a == nil {
		return
	}
	a.UpBytes += up
	a.DownBytes += down
	if d, ok := a.Devices[deviceID]; ok {
		d.LastSeen = time.Now().Unix()
		a.Devices[deviceID] = d
	}
	s.dirty = true
}

func (s *Store) Add(a *config.Access) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if a.Password == "" || s.byPass[a.Password] != nil || s.byID[a.ID] != nil {
		return errors.New("access already exists")
	}
	if a.Devices == nil {
		a.Devices = make(map[string]config.Device)
	}
	s.byPass[a.Password] = a
	s.byID[a.ID] = a
	s.dirty = true
	return s.saveLocked()
}

func (s *Store) Update(id string, fn func(*config.Access)) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.byID[id]
	if a == nil {
		return errors.New("not found")
	}
	oldPass := a.Password
	fn(a)
	if a.Password != oldPass {
		if s.byPass[a.Password] != nil {
			a.Password = oldPass
			return errors.New("password already exists")
		}
		delete(s.byPass, oldPass)
		s.byPass[a.Password] = a
	}
	s.dirty = true
	return s.saveLocked()
}

func (s *Store) ResetDevices(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.byID[id]
	if a == nil {
		return errors.New("not found")
	}
	for devID, d := range a.Devices {
		delete(s.usedIP, d.IP)
		_ = devID
	}
	a.Devices = map[string]config.Device{}
	s.dirty = true
	return s.saveLocked()
}

func (s *Store) RemoveDevice(id, deviceID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.byID[id]
	if a == nil {
		return errors.New("not found")
	}
	d, ok := a.Devices[deviceID]
	if !ok {
		return errors.New("device not found")
	}
	delete(s.usedIP, d.IP)
	delete(a.Devices, deviceID)
	s.dirty = true
	return s.saveLocked()
}

func (s *Store) Remove(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	a := s.byID[id]
	if a == nil {
		return errors.New("not found")
	}
	delete(s.byPass, a.Password)
	delete(s.byID, id)
	for devID, d := range a.Devices {
		delete(s.usedIP, d.IP)
		_ = devID
	}
	s.dirty = true
	return s.saveLocked()
}

func (s *Store) saveLocked() error {
	var list []config.Access
	for _, a := range s.byID {
		list = append(list, *a)
	}
	s.dirty = false
	payload := struct {
		Access []config.Access `json:"access"`
	}{Access: list}
	return config.Save(s.path, payload)
}

func (s *Store) Passwords() []string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]string, 0, len(s.byPass))
	for p, a := range s.byPass {
		if !a.Disabled {
			out = append(out, p)
		}
	}
	return out
}

func (s *Store) Access() []*config.Access {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]*config.Access, 0, len(s.byID))
	for _, a := range s.byID {
		out = append(out, a)
	}
	return out
}

func ipToUint(ip net.IP) uint32 {
	v := ip.To4()
	if v == nil {
		return 0
	}
	return uint32(v[0])<<24 | uint32(v[1])<<16 | uint32(v[2])<<8 | uint32(v[3])
}

func uintToIP(v uint32) net.IP {
	return net.IPv4(byte(v>>24), byte(v>>16), byte(v>>8), byte(v)).To4()
}

var _ tunnel.Store = (*Store)(nil)
