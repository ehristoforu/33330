# Каналы (carriers)

`carrier.Channel` — минимальный интерфейс, который несёт `wire.Frame`:

```go
type Channel interface {
    Send(ctx context.Context, p []byte) error
    Recv(ctx context.Context) ([]byte, error)
    Close() error
}
```

`carrier.Dial` выбирает канал по профилю.

## direct

- `direct://host:port` — UDP или TCP.
- TCP: 2-байтовый BE length + frame.
- UDP: один frame на датаграмму.
- Используется, когда TURN недоступен, а VPS не заблокирован.

## turn

- Берёт `turn.Credentials` у провайдера.
- `turn.Client` → `Allocate` → `CreatePermission(peer)` → `ChannelBind`.
- Поверх — `obfs.Wrap`.
- Несколько воркеров (по умолчанию 9 на приглашение) распределяют нагрузку.

## s3

- Любой S3-совместимый сервис (Yandex Object Storage, VK Cloud, Selectel, AWS).
- Клиент и сервер обмениваются объектами через префикс сессии.
- SigV4 подпись, HTTPS.
- Высокая задержка, зато работает там, где разрешён только HTTPS к облаку.

## room-yadocs

Yandex Docs: Socket.IO/WebSocket, JWT гостя, base64 в поле `cursor`.
Адаптировано из OpenFlux (GPL-3.0), компактная версия.

## room-boards

Yandex Boards: Engine.IO v4, guest token, base64 в `_attributes_.value`.

## room-mailru

Mail.ru Docs: Socket.IO, base64 в cursor-сообщении.

## room-cups

Cups.online: Centrifugo, упаковка 2-байтовых чанков в 6-байтовые числа
`row`/`column`.

## room-avito

Avito sharedb: base64 в op-сообщении.

## telemost

Яндекс Телемост: join → signaling → WebRTC DataChannel (`x`).
В v1 адаптер **не реализован**: `carrier.Dial` возвращает понятную ошибку.
Причина: нужен SFU-мост на сервере и недокументированный signaling; это
следующий крупный этап. UI и импорт ссылок Телемоста уже есть.

## room-*: общий принцип

Все room-каналы приводят байты к текстовым сообщениям провайдера:

```
chunk = base64(frame)
```

Передача — пачками, чтобы не превышать лимиты сообщения. Приём — обратный
base64. Если провайдер меняет формат, правится только адаптер.

## Статусы

| Carrier | Статус |
|---|---|
| direct | stable |
| turn | stable |
| s3 | beta |
| room-boards | beta |
| room-yadocs | beta |
| room-mailru | experimental |
| room-cups | experimental |
| room-avito | experimental |
| telemost | experimental |
