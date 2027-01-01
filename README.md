<div align="center">

<img src="assets/logo.png" width="128" alt="FrameCraft">

# [FrameCraft](/)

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

## Идея создания

FrameCraft задумывался как ответ на простой вопрос: почему нельзя иметь всё в одном приложении? На рынке нет похожих all-in-one-утилит с собственной реализацией ядра. Я тестировал другие клиенты, и у каждого не хватало чего-то одного — то гибкости, то единого подхода к подключениям, то собственной реализации. Так появилась идея собрать всё в одном месте и сделать по-своему.

## Возможности

Работа с профилями и резервными копиями. Выбор режима подключения.
Маршрутизация, DNS и локальные сетевые инструменты. Фоновая работа и быстрые
действия.

## Сборка и проверка

Сборка и проверка выполняются в CI. Параметры окружения и зависимости задаются
файлами проекта.

## Репозиторий

Адрес репозитория задаётся в параметрах сборки.

## Лицензии

- [LICENSE](LICENSE) — условия распространения собственного кода;
- [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) — сведения о сторонних
  компонентах.
