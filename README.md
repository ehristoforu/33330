<div align="center">

<img src="assets/logo.png" width="128" alt="FrameCraft">

# [FrameCraft](/) <img src="https://img.shields.io/badge/Beta-b45309?style=for-the-badge" alt="Beta">

**Сетевой клиент для Android с нативными модулями**

<p>
<a href="https://www.android.com"><img src="https://img.shields.io/badge/Android-9%2B-1e293b?style=for-the-badge&labelColor=0f172a&logo=android&logoColor=3DDC84" alt="Android 9+"></a>
<a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-Compose-1e293b?style=for-the-badge&labelColor=0f172a&logo=kotlin&logoColor=7F52FF" alt="Kotlin Compose"></a>
<a href="https://go.dev"><img src="https://img.shields.io/badge/Go-Core-1e293b?style=for-the-badge&labelColor=0f172a&logo=go&logoColor=00ADD8" alt="Go Core"></a>
<a href="https://github.com/ehristoforu/33330/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/ehristoforu/33330/ci.yml?branch=main&style=for-the-badge&label=CI&labelColor=0f172a&color=1e293b&logo=githubactions&logoColor=2088FF" alt="CI"></a>
<a href="https://github.com/ehristoforu/33330/releases/latest"><img src="https://img.shields.io/github/v/release/ehristoforu/33330?style=for-the-badge&label=Release&labelColor=0f172a&color=1e293b&logo=github&logoColor=white" alt="Release"></a>
</p>

</div>

FrameCraft — приложение для Android на Kotlin и Compose с ядром на Go и нативными модулями. Объединяет работу с профилями, сетевыми режимами и диагностикой.

> [!WARNING]
> Официальная страница проекта — только этот репозиторий на GitHub. Автор не ведёт социальные сети, каналы и блоги. Другие сайты, зеркала и сборки не являются официальными и могут быть подделкой. Проект распространяется бесплатно и не продаётся.

> [!IMPORTANT]
> FrameCraft распространяется под некоммерческой лицензией PolyForm Noncommercial 1.0.0. Любая продажа собственного кода проекта, его производных или готовых сборок является нарушением лицензии.

## Идея создания

FrameCraft задумывался как ответ на простой вопрос: почему нельзя иметь всё в одном приложении? На рынке нет похожих all-in-one-утилит с собственной реализацией ядра. Я тестировал другие клиенты, и у каждого не хватало чего-то одного — то гибкости, то единого подхода к подключениям, то собственной реализации. Так появилась идея собрать всё в одном месте и сделать по-своему.

## Возможности

- **Профили.** Импорт, экспорт, редактирование, разбор ссылок и резервные копии.
- **Подключения.** Встроенные режимы на собственном Go-ядре и нативных модулях.
- **Сеть.** Маршрутизация, исключения, DNS-резолверы, подписки, сканирование и выбор стран выхода.
- **Диагностика.** Сетевые тесты, журналы, графики и инспектор потоков.
- **Фон.** Фоновый сетевой сервис с автоперезапуском, уведомлениями и быстрыми действиями.
- **Обновления.** Проверка и установка новых версий из приложения.

## Скачать

<a href="../../releases/latest"><img src="https://img.shields.io/badge/Download-APK%20%C2%B7%20arm64--v8a-1e293b?style=for-the-badge&labelColor=0f172a&logo=android&logoColor=3DDC84" alt="Download APK (arm64-v8a)"></a>

Свежий APK — в разделе [Releases](../../releases/latest). Сборка выполняется
только для архитектуры arm64-v8a и требует Android 9 или новее. В релизе
лежат APK, файл контрольных сумм SHA-256, файл версии и SBOM (CycloneDX);
для APK и SBOM доступны аттестации сборки GitHub.

## Сборка и проверка

Требования: Go 1.27.5, JDK 17, Android SDK с NDK 29, `minSdk 28`, `targetSdk 35`, `arm64-v8a`.

Локальная сборка выполняется теми же скриптами, что и в CI:

```bash
./scripts/build-core-android.sh
./scripts/build-native-carriers.sh
cd android && ./gradlew testDebugUnitTest assembleDebug
```

Ядро собирается с `CGO_ENABLED=0` в режиме PIE с `-ldflags="-s -w -checklinkname=0"`. Нативные модули закреплены в `native/*.properties` и `native-carriers.lock.json`.

Полный набор проверок запускается в GitHub Actions, workflow `CI`:

```bash
gofmt -l .
go vet ./...
go test -race ./...
```

Локально достаточно статических проверок:

```bash
gofmt -l .
bash -n scripts/*.sh
git diff --check
```

## FAQ

<details>
<summary>Будет ли версия для iOS?</summary>

Нет и не планируется. Apple ограничивает построение сетевых соединений в iOS.

</details>

<details>
<summary>Будет ли версия для Windows и Linux/macOS?</summary>

Да, но в планах. Ядро и сетевые скрипты разрабатываются под все платформы, интерфейс для десктопа пока планируется.

</details>

<details>
<summary>Будет ли адаптация под Android TV?</summary>

Скорее да, чем нет, но не скоро. Часть компонентов не работает; пока конфликты не решены, версия не выйдет.

</details>

<details>
<summary>Нужны ли root-права на Android?</summary>

Нет, root-права не нужны.

</details>

<details>
<summary>Я нашёл баг или есть идея по улучшению — куда писать?</summary>

Если у вас уже есть исправление или доработка, создавайте [pull request](../../pulls). Для багов открывайте [issue](../../issues), для предложений — [discussion](../../discussions).

</details>

<details>
<summary>Можно ли пожертвовать проекту?</summary>

Нет, пожертвования не принимаются и не планируются.

</details>

## Лицензии

- [LICENSE](LICENSE) — условия распространения собственного кода;
- [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) — сведения о сторонних
  компонентах.

> [!NOTE]
> Собственный код FrameCraft распространяется по лицензии PolyForm Noncommercial 1.0.0. Это условие относится только к оригинальному коду проекта и не распространяется на сторонние компоненты.
>
> Сторонние компоненты в составе приложения — код, бинарные файлы, движки, темы и данные — распространяются под собственными лицензиями их авторов. Их перечень и условия приведены в [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) и во вложенных файлах лицензий. Проект не перелицензирует эти компоненты, не изменяет их условия и не претендует на права их авторов.
>
> Используя FrameCraft или его исходный код, вы обязаны соблюдать условия PolyForm Noncommercial 1.0.0 для собственного кода и условия лицензий всех сторонних компонентов. Для каждого стороннего компонента действуют его собственные условия.

## Условия использования

> [!CAUTION]
> Скачивая и используя FrameCraft, вы автоматически соглашаетесь с условиями ниже.

FrameCraft не является средством обхода ограничений и не предназначен для доступа к запрещённым ресурсам или контенту. Проект не связан с иностранными компаниями, политическими, религиозными или экстремистскими организациями и СМИ, не рекламирует сервисы анонимизации и обхода блокировок.

Материалы проекта носят информационный и образовательный характер и не пропагандируют противоправные действия. Ответственность за соблюдение применимых требований законодательства лежит на пользователе.
