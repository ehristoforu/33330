# Сторонний код

## hev-socks5-tunnel

`android/app/src/main/cpp/hev-socks5-tunnel-src` — копия
[hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) (MIT).
Тот же движок и та же конфигурация, что в Orbot: TUN → SOCKS5 → Tor,
DNS через mapdns. Скопирован без переписывания; в `hev_jni.c` изменены
только имена JNI-функций под класс `dev.unitt.app.tor.HevTunnel`.

Лицензия MIT:

```
MIT License

Copyright (c) 2018-2023 hev <http://www.heyv.win>

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

В деревне также лежат `third-part/lwip` (BSD), `third-part/yaml` (MIT) и
`third-part/hev-task-system` (MIT) — их заголовки в исходниках.

## Orbot

VPN-класс Tor и параметры TUN (198.18.0.1/32, DNS 198.18.0.2, MTU 8500,
маршрут `::/0`) взяты из [Orbot](https://github.com/guardianproject/orbot-android)
(GPL-3.0). Наш проект тоже GPL-3.0, поэтому совместимо; авторство указано
здесь.

## guardianproject/tor-android и IPtProxy

`info.guardianproject:tor-android` (GPL-3.0 / Tor BSD) и
`com.netzarchitekten:IPtProxy` (MIT) используются как зависимости без
изменений.
