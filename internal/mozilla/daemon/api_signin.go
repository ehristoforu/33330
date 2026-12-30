package daemon

import (
	"errors"
	"net/http"
	"strings"
	"time"
)

func (r *signInRegistry) latest() *signInView {
	r.mu.Lock()
	r.pruneLocked()
	var (
		found bool
		id    string
		at    time.Time
	)
	for key, s := range r.sessions {
		updated := s.snapshot().Updated
		if !found || updated.After(at) {
			found = true
			id = key
			at = updated
		}
	}
	r.mu.Unlock()
	if !found {
		return nil
	}
	s, ok := r.get(id)
	if !ok {
		return nil
	}
	view := s.snapshot()
	return &view
}

func (r *signInRegistry) cancel(id string) (signInView, error) {
	s, ok := r.get(id)
	if !ok {
		if latest := r.latest(); latest != nil && id == "" {
			s, ok = r.get(latest.ID)
		}
	}
	if !ok || s == nil {
		return signInView{}, errors.New("unknown sign-in")
	}
	view := s.snapshot()
	if !signInTerminal(view.Step) {
		s.cancel()
		deadline := time.Now().Add(time.Second)
		for time.Now().Before(deadline) {
			view = s.snapshot()
			if signInTerminal(view.Step) {
				break
			}
			time.Sleep(20 * time.Millisecond)
		}
	}
	return view, nil
}

func signInTerminal(step string) bool {
	return step == stepDone || step == stepFailed || step == stepCancelled
}

func (a *APIServer) signInStart(w http.ResponseWriter, r *http.Request) {
	var req SignInStartRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	view, err := a.d.signins.start(req.Email, req.Password)
	if err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, view)
}

func (a *APIServer) signInBrowser(w http.ResponseWriter, r *http.Request) {
	var req SignInBrowserRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	view, err := a.d.signins.startBrowser(req.Email, req.SessionToken)
	if err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, view)
}

func (a *APIServer) signInStatus(w http.ResponseWriter, r *http.Request) {
	id := strings.TrimSpace(r.URL.Query().Get("id"))
	if id == "" {
		latest := a.d.signins.latest()
		if latest == nil {
			writeError(w, http.StatusNotFound, errors.New("no sign-in"))
			return
		}
		writeJSON(w, http.StatusOK, latest)
		return
	}
	s, ok := a.d.signins.get(id)
	if !ok {
		writeError(w, http.StatusNotFound, errors.New("unknown sign-in"))
		return
	}
	writeJSON(w, http.StatusOK, s.snapshot())
}

func (a *APIServer) signInAnswer(w http.ResponseWriter, r *http.Request) {
	var req SignInAnswerRequest
	if err := decodeJSON(r, &req); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	s, ok := a.d.signins.get(strings.TrimSpace(req.ID))
	if !ok {
		writeError(w, http.StatusNotFound, errors.New("unknown sign-in"))
		return
	}
	if err := s.answer(req.Answer); err != nil {
		writeError(w, http.StatusBadRequest, err)
		return
	}
	writeJSON(w, http.StatusOK, s.snapshot())
}

func (a *APIServer) signInCancel(w http.ResponseWriter, r *http.Request) {
	var req SignInIDRequest
	if r.Body != nil {
		_ = decodeJSON(r, &req)
	}
	view, err := a.d.signins.cancel(strings.TrimSpace(req.ID))
	if err != nil {
		writeError(w, http.StatusNotFound, err)
		return
	}
	writeJSON(w, http.StatusOK, view)
}
