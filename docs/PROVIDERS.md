# Провайдеры TURN

Интерфейс:

```go
type Provider interface {
    Name() string
    Credentials(ctx context.Context, invite Invite) (turn.Credentials, error)
}
```

`Invite` — нормализованное приглашение: для VK/OK — ссылка/хеш, для MAX —
токен+groupID, для Jitsi — `host/room`.

## VK (аккаунт)

Основной путь, так как анонимные звонки закрыты 02.12.2026.

1. Пользователь входит в VK через WebView (OAuth implicit flow).
2. Токен сохраняется в Keystore.
3. `messages.getCallToken` → `auth.anonymLogin` на `calls.okcdn.ru` →
   `vchat.joinConversationByLink` → `turn_server`.
4. Для создания нового звонка: `calls.start` (scope `messages`), получить
   `join_link`, затем шаг 3.

Требуется `client_id` и `client_secret`; в конфиге можно переопределить.
Встроенные значения — как в qWDTT, чтобы не ломать существующие аккаунты.

## VK anonymous (legacy)

Оставлен для совместимости:
`auth.getAnonymToken` → `messages.getCallPreview` →
`messages.getAnonymCallToken` → OK login → join. При `VKAnonymousDisabled`
провайдер возвращает `ErrProviderDisabled`, клиент предлагает войти в аккаунт.

## OK guest

1. `GET https://ok.ru/joincall/<token>` — получить гостевые cookies.
2. `POST https://ok.ru/dk?cmd=VideoChatCall&st.cmd=anonymJoinCall...`.
3. Вытащить `data-conversation-by-link`, распарсить JSON, взять `iceServers[]`
   с `username`/`credential`.

Это самый стабильный путь без аккаунта на декабрь 2026.

## MAX

Нужен токен аккаунта MAX (`localStorage['__oneme_auth'].token`) и groupID.

1. `auth.anonymLogin` на `calls.okcdn.ru` с `MAX_API_KEY`.
2. `vchat.startConversation`; ошибка не фатальна.
3. `vchat.getConversationParams` по локально сгенерированному conversationID.
4. `turn_server` из ответа.

WebView-вход в MAX вытаскивает токен и groupID из URL/`localStorage`.

## Jitsi (experimental)

Jitsi отдаёт ICE через XEP-0215. Реализация:

1. `GET https://<host>/<room>` — проверка комнаты.
2. XMPP over BOSH `https://<host>/http-bind`: anonymous SASL, bind.
3. disco#info на `conference.<host>`, поиск `stun`/`turn` компонента.
4. XEP-0215 `services` IQ → `turn:` URL + username/credential.

Если BOSH недоступен, провайдер возвращает ошибку с подсказкой указать
`turnHost`/`turnUser`/`turnPass` вручную. Jitsi-серверы часто не дают TURN
анонимным пользователям; в этом случае канал `telemost`/`direct` предпочтительнее.

## Телемост (carrier, не TURN-провайдер)

Телемост — это WebRTC SFU, а не TURN. Реализован как carrier `telemost`:
join → signaling WS → SDP/ICE → DataChannel. См. `docs/CARRIERS.md`.
