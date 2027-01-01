# CLAUDE.md

FrameCraft (Beta) — сетевой клиент для Android (Kotlin/Compose) с Go-ядром и
нативными модулями. Собственный код распространяется по PolyForm Noncommercial
1.0.0 (`LICENSE`). Сторонние компоненты и их лицензии перечислены в
`THIRD-PARTY-NOTICES.md`.

## Нейтральность

- Проект нейтрален и не адаптируется под законодательство или политику
  отдельных стран.
- Не добавлять политические и юрисдикционные оговорки в код, интерфейс,
  документацию и комментарии.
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
- Собственный код — PolyForm Noncommercial 1.0.0; не менять лицензию и не
  перелицензировать сторонние компоненты. Обновлять корневой
  `THIRD-PARTY-NOTICES.md` и его копию в
  `android/app/src/main/assets/licenses/`; `framecraft-LICENSE.txt` — копия
  `LICENSE`.
- Инструменты CI, в том числе ClamAV, в APK не входят и в
  `THIRD-PARTY-NOTICES.md` не добавляются.

## Правила разработки

- Сборки и тесты выполняются в GitHub Actions CI. Агент локально не запускает
  сборки и тесты (`go build`, `go test`, `go vet`, Gradle, приложение).
  Допустимы только статические проверки: `gofmt -l`, `bash -n`,
  `git diff --check`.
- `git push` и запуск `Release` — только по явному указанию пользователя.
- Релиз запускается workflow `Release` (`workflow_dispatch`) с указанием
  версии `X.Y.Z`; артефакт — APK для `arm64-v8a`.
- Перед публикацией `Release` проверяет APK через ClamAV в контейнере
  `clamav/clamav:1.5.5@sha256:46eb6eaa5c37f92e472b9347090a5bb09f6d2ed57a0fce36af0843ddea98eddd`:
  `freshclam --quiet`, затем `clamscan --infected --max-filesize=500M
  --max-scansize=2000M --max-recursion=20` без `--detect-pua`. При детекции
  релиз не публикуется; при ошибке сканера выходит оранжевый бейдж
  `Scan unavailable`. Проверка `Data scanned` защищает от молчаливого
  пропуска APK. Если `freshclam` не смог обновить базы, скан идёт на базах
  образа, а в описание добавляется пометка.
- В описание релиза добавляются бейдж ClamAV в стиле шапки
  (`labelColor=0f172a`), результат, файл и SHA-256. Описание релиза в
  GitHub — короткие строки по одному изменению на строку; приложение
  отображает описание как текст (`formatReleaseNotes`), markdown-картинки в
  описании не рендерятся.
- Каталоги `examples/` и `examples_dpi/` вне репозитория не изменять.
- Legacy-форматы ссылок и совместимые соли не удалять.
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
cmd/                    исполняемые модули Go-ядра и вспомогательных сервисов
internal/               Go-пакеты ядра: сетевые режимы, транспорт, маршрутизация,
                        профили, DNS и диагностика
native/                 нативные модули, патчи и скрипты сборки
strategies/             встроенные стратегии
android/                приложение dev.framecraft.app
scripts/                сборка ядра, нативных модулей и вспомогательных файлов
.github/workflows/      CI и релиз
```

## Лицензии

- Собственный код FrameCraft — PolyForm Noncommercial 1.0.0 (`LICENSE`);
  копия для APK — `android/app/src/main/assets/licenses/framecraft-LICENSE.txt`.
- Сторонние компоненты распространяются под своими лицензиями; их перечень,
  ссылки и условия — в `THIRD-PARTY-NOTICES.md` и вложенных файлах лицензий.
  Не перелицензировать их и не удалять атрибуцию.
- Файлы лицензий и уведомлений в `android/app/src/main/assets/licenses/`
  должны соответствовать корневым `LICENSE` и `THIRD-PARTY-NOTICES.md`.
- `README.md` и диалог лицензий в приложении должны соответствовать
  `LICENSE` и `THIRD-PARTY-NOTICES.md`.

## Команды CI

```bash
gofmt -l .
go vet ./...
go test -race ./...
go test -run=^$ -fuzz=FuzzParseDNSQuestion -fuzztime=3s ./internal/baseengine
go test -run=^$ -fuzz=FuzzAnalyzeProtocols -fuzztime=3s ./internal/baseengine
./scripts/build-core-android.sh
./scripts/build-native-carriers.sh
./scripts/check-16kb-elf.sh
cd android && ./gradlew testDebugUnitTest assembleDebug
```

Полный набор шагов задаётся в `.github/workflows/ci.yml`.
Android: `minSdk 28`, `targetSdk 35`, JDK 17, NDK 29, `arm64-v8a`.
Ядро: `CGO_ENABLED=0`, PIE, `-checklinkname=0`.
Отдельные шаги CI используют секреты репозитория; не логировать их.

## Инварианты

- Не менять wire-формат без теста рядом с пакетом.
- Не выдумывать поля профиля: Go-модель и Kotlin-модель синхронизированы.
- Не удалять разбор legacy-ссылок и совместимые соли.
- Не добавлять функцию без проверки в CI или подтверждения на устройстве.
