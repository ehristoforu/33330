package baseengine

import "os"

func (e *Engine) StartSOCKS() (func(), error) {
	server, err := startSOCKS(e)
	if err != nil {
		return nil, err
	}
	return server.close, nil
}

func (e *Engine) StartTUN(file *os.File) error {
	runtime, err := startTUN(e, file)
	if err != nil {
		return err
	}
	e.tun = runtime
	return nil
}
