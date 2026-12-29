# CLAUDE.md

FrameCraft — сетевой клиент для Android (Kotlin/Compose) с Go-ядром и
нативными модулями. Сторонние компоненты и их лицензии перечислены в
`THIRD-PARTY-NOTICES.md`.

## Нейтральность

- Проект нейтрален и не адаптируется под законодательство или политику
  отдельных стран, включая РФ.
- Не добавлять требования соответствия законам РФ или иных юрисдикций,
  политические и юрисдикционные оговорки в код, интерфейс, документацию и
  комментарии.
- Тексты интерфейса и документации — нейтральные, без оценок и привязки к
  стране или оператору.
- Технические решения принимаются по инженерным критериям, без
  страновых ограничений.

## Репозиторий и зависимости

- Адрес репозитория хранится в `android/gradle.properties` в параметре
  `framecraft.repo` и попадает в `BuildConfig.REPO`. Не хардкодить
  владельца/репозиторий в коде: использовать `BuildConfig.REPO` или
  `AppUpdate.REPO`.
- Ревизии нативных движков закрепляются в `native/*.properties` и
  `native-carriers.lock.json`; URL исходников должны указывать на
  закреплённый коммит.
- Сторонние проекты, в том числе код, бинарники, темы и данные,
  учитываются в `THIRD-PARTY-NOTICES.md` с ссылкой и лицензией.
- Не заменять источники и лицензии без сохранения атрибуции; не удалять
  файлы лицензий и уведомлений из артефактов.

## Правила разработки

- Сборки и тесты выполняются в GitHub Actions CI. Локально допустимы
  статические проверки: `gofmt -l`, `bash -n`, `git diff --check`.
- Релиз запускается workflow `Release` (`workflow_dispatch`) с указанием
  версии `X.Y.Z`; артефакт — APK для `arm64-v8a`.
- Описание релиза в GitHub — короткие строки по одному изменению на
  строку; приложение отображает описание целиком без обрезки.
- Legacy-форматы ссылок (`qwdtt://`, `wdtt://`, `freeturn://`, `mrtt://`,
  `csqtt://`, `openflux://`) не удалять.
- Идентификаторы, флаги, API и имена файлов — по-английски; секреты и
  токены не логировать.
- Код самодокументируемый, без inline-комментариев. Файлы больше 300 строк
  делить на логические части.
- Ошибки обрабатывать явно, без пустых `catch`.
- Секреты, `.env`, keystore, `local.properties` и сгенерированные
  артефакты не коммитить; изменения вносить точечно по файлам.
- Коммиты — Conventional Commits; сообщения должны быть нейтральными.

## Структура

```text
cmd/framecraft-core     клиентское ядро (libframecraft.so)
cmd/framecraft-base     Go-движок Base (libframecraft_base.so)
cmd/framecraft-modes    режимы WARP/AWG/OpenVPN и вспомогательные сервисы
cmd/framecraft-tgcheck  проверка MTProto-узлов (libframecraft_tgcheck.so)
internal/baseengine     движок Base: netstack, стратегии, автопатчинг
internal/awgmode        AmneziaWG
internal/wgmode         TLS-транспорт и WireGuard
internal/carrier        нативные каналы и мосты
internal/turn           STUN/TURN-клиент
internal/obfs           обфускация кадров
internal/tunnel         кадры, сессии, хендшейки
internal/wire           бинарные форматы
internal/wrtc           WebRTC DataChannel
internal/link           разбор и кодирование ссылок
internal/config         JSON-модель конфигурации
internal/profile        профили подключения
internal/provider       данные провайдеров и кэш
internal/dnsfix         параметры DNS
internal/diag           диагностика
internal/warpscan       сканирование WARP
internal/util           общие утилиты
native/                 нативные модули, патчи и скрипты сборки
strategies/             встроенные стратегии Base
android/                приложение dev.framecraft.app
scripts/                сборка ядра, нативных модулей и вспомогательных файлов
.github/workflows/      CI и релиз
```

## Команды CI

```bash
gofmt -l .
go vet ./...
go test ./...
./scripts/build-core-android.sh
./scripts/build-native-carriers.sh
cd android && ./gradlew testDebugUnitTest assembleDebug
```

Android: `minSdk 28`, `targetSdk 35`, JDK 17, NDK 29, `arm64-v8a`.
Ядро: `CGO_ENABLED=0`, PIE, `-checklinkname=0`.

## Инварианты

- Не менять wire-формат без теста рядом с пакетом.
- Не выдумывать поля профиля: Go-модель и Kotlin-модель синхронизированы.
- Не удалять разбор legacy-ссылок и совместимые соли.
- Не добавлять функцию без проверки в CI или подтверждения на устройстве.
