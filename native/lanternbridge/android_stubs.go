//go:build android

package lanternbridge

import (
	box "github.com/sagernet/sing-box/experimental/libbox"
)

func (p *androidPlatform) UseProcFS() bool { return false }
func (p *androidPlatform) FindConnectionOwner(int32, string, int32, string, int32) (*box.ConnectionOwner, error) {
	return nil, errUnsupported
}
func (p *androidPlatform) UnderNetworkExtension() bool   { return false }
func (p *androidPlatform) IncludeAllNetworks() bool      { return false }
func (p *androidPlatform) ReadWIFIState() *box.WIFIState { return nil }
func (p *androidPlatform) ClearDNSCache()                {}
func (p *androidPlatform) SendNotification(*box.Notification) error {
	return errUnsupported
}
func (p *androidPlatform) CancelNotification(string, int32) error { return nil }
func (p *androidPlatform) StartNeighborMonitor(box.NeighborUpdateListener) error {
	return errUnsupported
}
func (p *androidPlatform) CloseNeighborMonitor(box.NeighborUpdateListener) error {
	return nil
}
func (p *androidPlatform) RegisterMyInterface(string) {}
func (p *androidPlatform) UsePlatformShell() bool     { return false }
func (p *androidPlatform) CheckPlatformShell() error  { return errUnsupported }
func (p *androidPlatform) OpenShellSession(*box.PlatformUser, string, box.StringIterator, string, int32, int32) (box.ShellSession, error) {
	return nil, errUnsupported
}
func (p *androidPlatform) LookupUser(string) (*box.PlatformUser, error) {
	return nil, errUnsupported
}
func (p *androidPlatform) LookupSFTPServer() (string, error)     { return "", errUnsupported }
func (p *androidPlatform) ReadSystemSSHHostKey() (string, error) { return "", errUnsupported }
func (p *androidPlatform) TailscaleHostname() string             { return "" }
func (p *androidPlatform) UsePlatformBridge() bool               { return false }
func (p *androidPlatform) CreateBridge(*box.BridgeOptions) (box.BridgeSession, error) {
	return nil, errUnsupported
}
