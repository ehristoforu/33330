package provider

// TURN-креды через VK Teams: регистрируем гостя, создаём свой звонок в OK Calls
// и берём turn_server из ответа. Не нужны ни аккаунт VK, ни ссылка на звонок.
// Перенос из qWDTT (creds_teams.go), запросы и поля — те же.

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"math/rand"
	"net/http"
	neturl "net/url"
	"strconv"
	"strings"
	"sync"
	"time"

	"github.com/google/uuid"

	"github.com/unitt/unitt/internal/turn"
)

const (
	teamsBaseURL = "https://u.myteam.vmailru.net/api/v149"
	teamsOKURL   = "https://calls.okcdn.ru/fb.do"
	teamsAppKey  = "CIAPPDKGDIHBABABA"
	// После "zm" — буква l, не цифра 1.
	teamsWimKey = "ic1zmlWFTdkiTnkL"

	teamsUserAgent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

	teamsExpiryMargin = 10 * time.Minute
	teamsMinInterval  = time.Second
	teamsAttempts     = 3
	// Сохранённые креды берём, пока до конца их срока больше этого: иначе они
	// истекут вскоре после подключения и потоки сразу пойдут за новыми.
	teamsReuseMinLeft = 30 * time.Minute
	teamsLifetime     = 10 * time.Minute
)

// Teams провайдер "vk-teams". Ссылка и токены не нужны.
type Teams struct{}

func (Teams) Name() string { return "vk-teams" }

var (
	teamsMu       sync.Mutex
	teamsCached   turn.Credentials
	teamsCachedAt time.Time
	teamsExpires  time.Time
	teamsLastMint time.Time
)

func (Teams) Credentials(ctx context.Context, _ Invite) (turn.Credentials, error) {
	teamsMu.Lock()
	defer teamsMu.Unlock()

	now := time.Now()
	if teamsCached.Username != "" && now.Add(teamsReuseMinLeft).Before(teamsExpires) {
		return teamsCached, nil
	}
	if creds, expires, ok := teamsFromStore(now); ok {
		teamsCached = creds
		teamsExpires = expires
		teamsCachedAt = now
		return creds, nil
	}

	if wait := teamsMinInterval - now.Sub(teamsLastMint); wait > 0 {
		select {
		case <-ctx.Done():
			return turn.Credentials{}, ctx.Err()
		case <-time.After(wait):
		}
	}

	var lastErr error
	for attempt := 1; attempt <= teamsAttempts; attempt++ {
		creds, err := mintTeams(ctx)
		teamsLastMint = time.Now()
		if err == nil {
			teamsCached = creds.Credentials
			teamsCachedAt = time.Now()
			teamsExpires = creds.expireAt
			saveTeamsToStore(creds.Credentials, creds.expireAt)
			return creds.Credentials, nil
		}
		lastErr = err
		if ctx.Err() != nil {
			break
		}
		if strings.Contains(strings.ToLower(err.Error()), "rate limit") {
			break
		}
		select {
		case <-ctx.Done():
			return turn.Credentials{}, ctx.Err()
		case <-time.After(time.Duration(attempt) * time.Second):
		}
	}
	return turn.Credentials{}, lastErr
}

// turn.Credentials не хранит срок, ведём его рядом.
type cachedCreds struct {
	turn.Credentials
	expireAt time.Time
}

// teamsPost отправляет один POST и возвращает JSON и заголовок Date.
type teamsPost func(ctx context.Context, url, contentType, body string, headers map[string]string) (map[string]any, string, error)

var teamsNewPost = func() teamsPost { return realTeamsPost }

func realTeamsPost(ctx context.Context, url, contentType, body string, headers map[string]string) (map[string]any, string, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, url, strings.NewReader(body))
	if err != nil {
		return nil, "", err
	}
	req.Header.Set("User-Agent", teamsUserAgent)
	req.Header.Set("Accept", "*/*")
	req.Header.Set("Content-Type", contentType)
	req.Header.Set("Origin", "https://myteam.mail.ru")
	req.Header.Set("Referer", "https://myteam.mail.ru/")
	for k, v := range headers {
		req.Header.Set(k, v)
	}
	resp, err := do(req)
	if err != nil {
		return nil, "", err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return nil, "", err
	}
	var out map[string]any
	if err := json.Unmarshal(raw, &out); err != nil {
		return nil, "", fmt.Errorf("HTTP %d, ответ не JSON", resp.StatusCode)
	}
	return out, resp.Header.Get("Date"), nil
}

func mintTeams(ctx context.Context) (cachedCreds, error) {
	deviceID := uuid.NewString()
	post := teamsNewPost()
	var serverDate string

	call := func(step, url, contentType, body string, headers map[string]string) (map[string]any, error) {
		resp, date, err := post(ctx, url, contentType, body, headers)
		if err != nil {
			return nil, fmt.Errorf("VK Teams %s: %w", step, err)
		}
		serverDate = date
		return resp, nil
	}
	postJSON := func(step, path string, payload any, headers map[string]string) (map[string]any, error) {
		body, err := json.Marshal(payload)
		if err != nil {
			return nil, fmt.Errorf("VK Teams %s: %w", step, err)
		}
		return call(step, teamsBaseURL+path, "application/json", string(body), headers)
	}
	postForm := func(step, url string, form neturl.Values) (map[string]any, error) {
		return call(step, url, "application/x-www-form-urlencoded", form.Encode(), nil)
	}
	need := func(step string, resp map[string]any, key string) (string, error) {
		if v, ok := teamsFind(resp, key).(string); ok && v != "" {
			return v, nil
		}
		return "", fmt.Errorf("VK Teams %s: в ответе нет %s (%s)", step, key, teamsErrorSummary(resp))
	}

	// 1. Гость
	resp, err := postJSON("guest", "/rapi/auth/guest", map[string]any{
		"reqId":  fmt.Sprintf("78200-%d", time.Now().Unix()),
		"params": map[string]any{"name": generateName(), "scopes": []string{"calls/probe"}},
	}, nil)
	if err != nil {
		return cachedCreds{}, err
	}
	guestToken, err := need("guest", resp, "token")
	if err != nil {
		return cachedCreds{}, err
	}
	sn, err := need("guest", resp, "sn")
	if err != nil {
		return cachedCreds{}, err
	}

	// 2. Сессия
	resp, err = postForm("startSession", teamsBaseURL+"/wim/aim/startSession", neturl.Values{
		"ts":             {strconv.FormatInt(time.Now().Unix(), 10)},
		"a":              {guestToken},
		"userSn":         {sn},
		"k":              {teamsWimKey},
		"view":           {"online"},
		"clientName":     {"webVKTeams"},
		"language":       {"en-US"},
		"deviceId":       {deviceID},
		"sessionTimeout": {"2592000"},
		"assertCaps":     {"094613584C7F11D18222444553540000,0946135C4C7F11D18222444553540000"},
		"events":         {"myInfo,presence,webrtcMsg"},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	aimsid, err := need("startSession", resp, "aimsid")
	if err != nil {
		return cachedCreds{}, err
	}

	// 3. Токен платформы звонков
	resp, err = postJSON("getAuthToken", "/rapi/okcalls/getAuthToken", map[string]any{
		"reqId":  fmt.Sprintf("10711-%d", time.Now().Unix()),
		"aimsid": aimsid,
	}, map[string]string{"X-Teams-Aimsid": aimsid})
	if err != nil {
		return cachedCreds{}, err
	}
	authToken, err := need("getAuthToken", resp, "token")
	if err != nil {
		return cachedCreds{}, err
	}

	// 4. Анонимный вход в OK Calls
	sessionData, err := json.Marshal(map[string]any{
		"version":        3,
		"device_id":      deviceID,
		"client_version": "1.1",
		"client_type":    "SDK_JS",
		"auth_token":     authToken,
	})
	if err != nil {
		return cachedCreds{}, fmt.Errorf("VK Teams anonymLogin: %w", err)
	}
	resp, err = postForm("anonymLogin", teamsOKURL, neturl.Values{
		"method":          {"auth.anonymLogin"},
		"application_key": {teamsAppKey},
		"format":          {"JSON"},
		"session_data":    {string(sessionData)},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	sessionKey, err := need("anonymLogin", resp, "session_key")
	if err != nil {
		return cachedCreds{}, err
	}

	// 5. Свой звонок
	resp, err = postForm("startConversation", teamsOKURL, neturl.Values{
		"method":          {"vchat.startConversation"},
		"application_key": {teamsAppKey},
		"format":          {"JSON"},
		"session_key":     {sessionKey},
		"anonymToken":     {authToken},
		"conversationId":  {uuid.NewString()},
		"isVideo":         {"false"},
		"protocolVersion": {"6"},
		"createJoinLink":  {"true"},
	})
	if err != nil {
		return cachedCreds{}, err
	}
	srv, ok := teamsFind(resp, "turn_server").(map[string]any)
	if !ok {
		return cachedCreds{}, fmt.Errorf("VK Teams startConversation: в ответе нет turn_server (%s)", teamsErrorSummary(resp))
	}
	user, _ := srv["username"].(string)
	pass, _ := srv["credential"].(string)
	var urls []string
	if list, ok := srv["urls"].([]any); ok {
		for _, item := range list {
			if s, ok := item.(string); ok {
				urls = append(urls, s)
			}
		}
	}
	urls = turnURLsToCredentials(urls)
	if user == "" || pass == "" || len(urls) == 0 {
		return cachedCreds{}, fmt.Errorf("VK Teams startConversation: неполный turn_server")
	}
	return cachedCreds{
		Credentials: turn.Credentials{Username: user, Password: pass, URLs: urls},
		expireAt:    teamsExpiry(user, serverDate, time.Now()),
	}, nil
}

// turnURLsToCredentials приводит turn_server.urls к turn.Credentials.URLs.
func turnURLsToCredentials(urls []string) []string {
	var out []string
	for _, u := range urls {
		u = strings.TrimSpace(u)
		if u == "" {
			continue
		}
		if !strings.HasPrefix(u, "turn:") && !strings.HasPrefix(u, "turns:") {
			u = "turn:" + u
		}
		out = append(out, u)
	}
	return out
}

// teamsExpiry: username начинается с unix-времени окончания по часам сервера.
// Остаток считаем по заголовку Date, чтобы неверные часы телефона не ломали кэш.
func teamsExpiry(username, serverDate string, now time.Time) time.Time {
	fallback := now.Add(teamsLifetime - time.Minute)
	head, _, _ := strings.Cut(username, ":")
	unix, err := strconv.ParseInt(head, 10, 64)
	if err != nil {
		return fallback
	}
	serverNow := now
	if t, err := http.ParseTime(serverDate); err == nil {
		serverNow = t
	}
	left := time.Unix(unix, 0).Sub(serverNow) - teamsExpiryMargin
	if left <= 0 || left > 48*time.Hour {
		return fallback
	}
	return now.Add(left)
}

// teamsFind ищет первое непустое значение ключа на любой глубине.
func teamsFind(node any, key string) any {
	switch v := node.(type) {
	case map[string]any:
		if found, ok := v[key]; ok && found != nil && found != "" {
			return found
		}
		for _, child := range v {
			if found := teamsFind(child, key); found != nil {
				return found
			}
		}
	case []any:
		for _, child := range v {
			if found := teamsFind(child, key); found != nil {
				return found
			}
		}
	}
	return nil
}

// teamsErrorSummary берёт из ответа только коды и тексты ошибок: остальное
// может содержать токены.
func teamsErrorSummary(resp map[string]any) string {
	var parts []string
	for _, key := range []string{"error_code", "error_msg", "code", "statusCode", "statusText", "reason"} {
		switch v := teamsFind(resp, key).(type) {
		case string:
			parts = append(parts, key+"="+truncate(v, 120))
		case float64:
			parts = append(parts, key+"="+strconv.FormatInt(int64(v), 10))
		}
	}
	if len(parts) == 0 {
		return "без кода ошибки"
	}
	return strings.Join(parts, ", ")
}

func truncate(s string, n int) string {
	if len(s) <= n {
		return s
	}
	return s[:n] + "…"
}

var (
	teamsMaleFirst   = []string{"Александр", "Алексей", "Андрей", "Антон", "Арсений", "Артур", "Артём", "Богдан", "Валерий", "Василий", "Виктор", "Владислав", "Глеб", "Григорий", "Даниил", "Денис", "Дмитрий", "Евгений", "Егор", "Иван", "Игорь", "Илья", "Кирилл", "Леонид", "Максим", "Марк", "Матвей", "Михаил", "Никита", "Николай", "Олег", "Павел", "Пётр", "Роман", "Руслан", "Сергей", "Станислав", "Тимофей", "Фёдор"}
	teamsFemaleFirst = []string{"Алина", "Алёна", "Анастасия", "Ангелина", "Анна", "Вера", "Вероника", "Виктория", "Дарья", "Ева", "Екатерина", "Елена", "Елизавета", "Ирина", "Кира", "Кристина", "Ксения", "Любовь", "Маргарита", "Марина", "Мария", "Милана", "Надежда", "Наталья", "Ольга", "Полина", "Светлана", "София", "Татьяна", "Юлия", "Яна"}
	teamsLastNames   = []string{"Алексеев", "Андреев", "Антонов", "Баранов", "Белов", "Белый", "Бельский", "Беляев", "Борисов", "Васильев", "Великий", "Волков", "Воробьёв", "Григорьев", "Давыдов", "Егоров", "Жуков", "Зайцев", "Захаров", "Иванов", "Калинин", "Ковалёв", "Козлов", "Комаров", "Крамской", "Кузнецов", "Кузьмин", "Лебедев", "Макаров", "Медведев", "Михайлов", "Морозов", "Никитин", "Николаев", "Новиков", "Орлов", "Островский", "Павлов", "Петров", "Покровский", "Попов", "Раевский", "Романов", "Семёнов", "Сергеев", "Смирнов", "Соколов", "Соловьёв", "Степанов", "Тарасов", "Титов", "Толстой", "Трубецкой", "Филиппов", "Фролов", "Фёдоров", "Чайковский", "Черный", "Яковлев"}
)

func generateName() string {
	female := rand.Intn(2) == 0
	var first string
	if female {
		first = teamsFemaleFirst[rand.Intn(len(teamsFemaleFirst))]
	} else {
		first = teamsMaleFirst[rand.Intn(len(teamsMaleFirst))]
	}
	if rand.Float32() < 0.3 {
		return first
	}
	last := teamsLastNames[rand.Intn(len(teamsLastNames))]
	if female {
		last = femaleSurname(last)
	}
	return first + " " + last
}

func femaleSurname(s string) string {
	for _, suf := range []string{"ий", "ый", "ой"} {
		if strings.HasSuffix(s, suf) {
			return s[:len(s)-len(suf)] + "ая"
		}
	}
	for _, suf := range []string{"ов", "ев", "ин", "ын", "ёв"} {
		if strings.HasSuffix(s, suf) {
			return s + "а"
		}
	}
	return s
}
