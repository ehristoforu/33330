# План полной доработки движка FrameCraft до паритета и превосходства над Vela Mirel

## Цель

Довести Base/Hybrid и обвязку до уровня Vela Mirel по сетевым стратегиям, Smart-DNS, WARP/AWG, TUN-маршрутизации и автоподбору, сохранив и усилив эксклюзивные стороны FrameCraft: собственные узлы (raw/DTLS/TURN/WG), 8 DNS-туннелей, Tor, TG-сервис, серверную часть и единый Android-клиент.

Принципы: никаких копий кода из `examples/VelaMirel`, только собственные реализации по описанию поведения; локально сборки и тесты не запускать, проверка через GitHub CI; каждый этап — отдельный атомарный коммит с тестами.

## Текущее отставание (кратко)

| Область | Vela Mirel | FrameCraft сейчас | Разрыв |
|---|---|---|---|
| Сетевые стратегии | 12 split-режимов, low-TTL/OOB/vmsplice, TinyMSS, anti-16KB, BPF drop-SACK, SYN/TLS blackhole tracker, Happy Eyeballs, dead CDN failover | split/disorder/oob/имитация/tlsrec/autottl/wssize/mss, общий кэш хостов | нет продвинутых комбо-режимов, трекинга чёрных дыр, гонки и anti-shaping |
| Протоколы | TLS ClientHello clone/PQ-TLS, HTTP host mutate, QUIC v2 decoy, STUN low-entropy | парсеры SNI/Host/DNS, имитация TLS | нет PQ-TLS, QUIC-декoев, классификатора ответов сервера |
| DNS | Smart-DNS: приоритеты, 0-мс синтез, AI/Game split, no-ECS EU пул, pinning media, dead upstream, гонка DoH/DoT | DoH/DoT/резолвер, исключения доменов, приоритет системного Private DNS | нет синтеза, категорий, pinning, гонки апстримов, ECS-контроля |
| WARP/AWG | 3-фазный каскад, STUN burst, кэш деградации по сети, rekey-таймеры, `.conf` I1..I5, чистый Rust | amneziawg-go, STUN-декои, split, профили | нет 3-фазного каскада, кэша фаз, rekey/буфера, импорта полного `.conf` |
| TUN | smoltcp, MSS clamp, IPv6 guard, L3 NAT для WARP, VoIP/STUN split, ICMP | gVisor, MSS через параметры, IPv6 route | нет SYN clamp на ingress, L3-сплита UDP, ICMP, failover CDN |
| Автопилот | Rust: классификатор сети, пробы, synth DSL, genome learner, triplet store ISP/ASN | Kotlin-эвристики + анализатор | нет детерминированного классификатора сети и хранилища триплетов |
| Инженерия | 16 КБ ELF gate, panic-safe FFI, zero-warning | Go + пребилды | нет 16 КБ проверки, fuzz/bench-гейтов |

## Этап 1. Ядро сетевых стратегий (P0)

Файлы: `internal/baseengine/{initial,transform,send,fake,socketops,hostcache,proxy}.go`, новые `internal/baseengine/proto/{tls,http,quic}.go`, `internal/baseengine/blackhole.go`.

1. **Протокольные парсеры** (собственные, с fuzz-тестами):
   - точные спаны SNI и SLD в TLS ClientHello, multi-record split, клон ClientHello с модификацией SNI/полей;
   - генератор имитации ClientHello и PQ-TLS проба (X25519MLKEM768), классификатор первого ответа сервера (HRR/alert/record) и фатальных TLS 1.3 alert;
   - HTTP Host-спан и мутация регистра/заголовков;
   - QUIC Initial/1-RTT детектор и генератор QUIC v2 decoy.
2. **Режимы десинхронизации**:
   - multi-split по SNI и mid-SLD, multi-record split, Flowseal-подобный multi-record без OOB;
   - low-TTL disorder (TTL 1..4) и связки OOB + split + disorder с восстановлением TTL;
   - TinyMSS (TCP_MAXSEG 88) + multi-record;
   - hostfakesplit, chameleon-имитация (full/offset1) с корректным clean-байтом;
   - валидация порядка каскада и поведенческое сравнение групп.
3. **Anti-shaping и защита от чёрных дыр**:
   - 16 КБ anti-shaping: `wssize`, drop-SACK (Linux classic BPF через `SO_ATTACH_FILTER` в Go/native при наличии прав, иначе деградация без падения), окно 16 КБ, ограничение инспекции handshake 16 КБ;
   - `SynDeadIpTracker`: дедупликация SYN-бросков 1.8 с, карантин 15 с, TLS-blackhole 45 с, proven-ok окно 180 с (2 страйка против 4);
   - dead video CDN: кластеры `googlevideo` (по SNI), быстрый failover и кэш мёртвых кластеров;
   - Happy Eyeballs-гонка групп с задержкой 280/560 мс, ограничение гонки для имитационных/OOB-групп.
4. **AutoTTL+**: измерение TTL по /24 и /48, учёт утечек имитационных пакетов, безопасный предел TTL для mobile/wifi, кэш.
5. **DSL стратегий**: расширить до полного синтаксиса (позиционные якоря, proto/port/host-маски, auto-trigger на RST/alert/timeout, round-robin, кастомные CPS-пакеты), каноничный round-trip формат и golden-тесты.

Критерий готовности: unit + fuzz тесты на каждый режим, бенчмарк разбора ClientHello, отсутствие регрессий существующих стратегий.

## Этап 2. Smart-DNS (P0)

Файлы: `internal/baseengine/{dns,dns_ops,dns_transport,doh,hostcache}.go`, новый `internal/baseengine/smartdns.go`, Android `tunnel/SystemPrivateDns.kt`, `connect/MasqueSmartDns.kt`.

1. **Движок приоритетов** для каждого запроса:
   системный Private DNS (жёсткий приоритет, уже реализовано) → пользовательский прямой маршрут → custom split → AI Smart-DNS → Game Smart-DNS → RU domestic direct → YouTube fast synth → EU no-ECS DoH → стандартный DoH/DoT.
2. **0-мс синтез**: ответ `A` из проверенного IP узла для wildcard YouTube, `NODATA` для AAAA/HTTPS/SVCB; удаление AAAA/HTTPS/SVCB при включённой опции; корректные TTL и TX ID.
3. **Апстримы**: гонка DoH/DoT со stagger 50 мс, дедлайн 1.8 с на апстрим, cooldown мёртвых 60 с, UDP/53 fallback 800 мс, кэш 512 записей TTL 300 с, bootstrap-кэш хостов, выбор no-ECS EU-пула для GGC-локализации (кроме конкретных `---sn-` узлов).
4. **Pinning и деградация**: привязка media-IP 300 с, пометка деградировавших 180 с и исключение из ответов, health-проверка AI-узел 300 с.
5. **Категории и списки**: AI (Gemini/OpenAI/Anthropic/Grok/Perplexity/Copilot), Game (Supercell/Clash/Brawl), YouTube ecosystem, RU domestic, WARP split — хранить в Go и синхронизировать с Android-списками.
6. **Virtual DNS** `192.0.2.3` / `2001:db8:1111::3` для защиты от Opportunistic Private DNS на Android 9–16; при явном системном Private DNS не перехватывать.
7. **FullTunnel kill-switch**: при падении DNS не пропускать plaintext-утечки, отдавать NXDOMAIN/NODATA согласно политике.

Критерий: тесты wire-кодека, синтеза, приоритетов, гонки апстримов (httptest), fuzz DNS-парсера; телеметрия hits/fastSynth/dead.

## Этап 3. WARP/AWG (P1)

Файлы: `internal/baseengine/warp.go`, `internal/baseengine/warp_split_l3.go`, `internal/awgmode/{stealth,udb,udpbind,dial}.go`, Android `connect/HybridWarpConfig.kt`.

1. **3-фазный каскад**: Phase0 800 мс обычный handshake → Phase1 свежий UDP-сокет (новый SrcPort) + 6–9 low-entropy STUN-декoев TTL 3–4 → Phase2 HTTP/2 CONNECT-IP через TCP с фрагментацией ClientHello.
2. **Кэш деградации по сети**: ключ сети/оператора (до 32), старт сразу с Phase1/Phase2 после прошлых сбоев, сброс после успеха.
3. **Сессия**: буфер 64 пакетов до handshake, keepalive, soft rekey 120 с, reject 180 с, stale 135 с, cooldown 4 с/15 с в зависимости от экрана, пул проверенных RU-эндпоинтов (alt-порты, 500/4500, разные /24) батчами.
4. **Obfuscation**: валидация `Jc<=16`, `Jmin<=Jmax<=1280`, пресеты I1 (compact QUIC, full, dynamic, dual), I1..I5/S1..S4/H1..H4/PSK из `.conf`, генератор кастомных CPS-пакетов.
5. **Транспорт**: опционально собственный Go AWG-туннель поверх `awgmode` вместо внешнего процесса, чтобы TUN-роутер был единым для Base/AWG/Hybrid/MASQUE.

Критерий: тесты выбора фаз, кэша, сборки декoев и `.conf`; проверка на реальном CI-эмуляторе парсеров.

## Этап 4. TUN/L3 и маршрутизация (P1)

Файлы: `internal/baseengine/tun.go`, `proxy.go`, `udp.go`, `warp_split_l3.go`, `internal/awgmode/run.go`.

1. **Ingress-обработка L3**: clamp MSS IPv4/IPv6 SYN ≤ 1140, IPv6 leak guard, ICMP port unreachable для закрытых UDP-портов, per-port UDP NAT.
2. **Static WARP L3 split**: Telegram DC, VoIP/STUN, Discord voice discovery, YouTube — по L3-таблицам и UDP-сигнатурам, единые списки с Android.
3. **Domain split в ядре для всех режимов**: расширить исключения SNI/DNS на Hybrid (готово), затем добавить доменный роутер для MASQUE/AWG через единый Go L3-dispatcher: классификация first-packet → выбор dialer (direct/base/AWG/MASQUE).
4. **Failover**: dead video CDN по SNI-кластерам, автоматический перевод YouTube во WARP при ограничении трафика (Hybrid), health-счётчики и быстрый откат.
5. **IPv6**: политика `no-ipv6`/guard по всем режимам, единая проверка утечек.

Критерий: тесты на синтетических IP-пакетах (SYN, UDP, ICMP), проверка MSS/чексумм, интеграционный тест TUN в памяти.

## Этап 5. Автопилот и стратегии (P1–P2)

Файлы: новые `internal/baseengine/autopilot/{probe,synth,learner,triplet}.go`, Android `base/autopilot/*`.

1. **Классификатор сети**: `clean/sni_rst/zero_eof/sni_blackhole/tls_alert/http_redirect/16kb_shaper/hard_block/offline`, измерение входящего TTL, безопасный TTL-предел, верификация PQ-TLS.
2. **Пробы**: волна канареечных проб с курированным набором каскадов, таймауты и параллелизм, запись метрик (handshake, rx bytes, latency), ограничение до ~52 с.
3. **Синтезатор**: детерминированная сборка каскада из классификации и победителей проб, round-trip в DSL, метки профиля.
4. **Genome learner**: сэмплы счётчиков стратегий, мутации (включение anti-16KB, смена TTL/split), эскалация на WARP при деградации, откат после восстановления.
5. **Triplet store**: `(network_key, ISP/ASN)` → топ-3 стратегии, счёт по формуле пропускная способность/задержка, 3 последовательных фейла удаляют запись, атомарная запись TSV, лимит 32 сети.
6. **Android-интеграция**: отдельные слоты Wi-Fi/mobile, обнаружение белых списков Рунет, отображение объяснения выбора в UI.

Критерий: детерминированные unit-тесты классификатора/синтезатора/learner, сохранение и восстановление triplet-стора.

## Этап 6. Эксклюзивные функции (P2)

1. **Мульти-транспортный каскад**: Базовый режим → AWG → MASQUE → Tor/DNS-туннель с автоматическим выбором по сети и health-проверкам; ручные цепочки для продвинутых.
2. **Единая матрица маршрутизации**: приложение × домен × протокол × транспорт (direct/base/AWG/MASQUE/Tor/ограничение), экспорт/импорт правил.
3. **Live flow inspector**: какие соединения куда идут, применённая стратегия, причина маршрута, кнопка «закрепить правило».
4. **Серверная синергия**: собственные узлы с FEC/обфускацией, DNS-туннели (dnstt/vaydns/slipstream/masterdns/stormdns/cottendns/soar/slipnet) с умным переключением и общим кэшем стратегий.
5. **Telegram**: умный выбор между встроенным TG-сервис, WARP и базовый режим; VoIP-приоритет; отдельные правила для звонков.
6. **Диагностика**: встроенный тест сетевых ограничений, экспорт отчёта (без секретов), сравнение Wi-Fi/LTE профилей, self-test после reconnect.

## Этап 7. Инженерия и качество (постоянно)

1. **16 КБ ELF alignment** для всех нативных библиотек + скрипт проверки в CI (Go флаги линковки и NDK).
2. **Fuzz-тесты** (Go native fuzzing) для TLS/HTTP/QUIC/DNS парсеров; прогон короткого фаззинга в CI.
3. **Benchmarks** для ClientHello split, DNS resolve, suppress/synth; сравнение до/после в PR-комментарии.
4. **Panic/error safety**: все границы процессов/JNI без необработанных паник, лимиты размеров пакетов и кэшей, таймауты на все синхронные вызовы.
5. **Тестовые фикстуры**: синтетический «симулятор фильтрации» (RST/alert/чёрная дыра/16 КБ shaping) для проверки стратегий без реального провайдера.
6. **CI-гейты**: `go test -race ./...`, `gofmt`, `go vet`, Android unit tests, проверка размера APK и нативных библиотек.

## Приоритеты и порядок работ

- **P0 (сразу)**: Этап 1 (парсеры + базовые новые режимы + blackhole/Happy Eyeballs + anti-shaping), Этап 2 (Smart-DNS полностью).
- **P1**: Этап 3 (3-фазный WARP, кэш, `.conf`), Этап 4 (L3 clamp/split/failover), Этап 5 (классификатор сети, synthesizer, triplet store).
- **P2**: единый Go L3-dispatcher для MASQUE/AWG, каскады и матрица маршрутизации, flow inspector, серверная синергия, 16 КБ/fuzz/bench гейты.

## Проверка результата

Каждый этап: статическая проверка локально (`gofmt`, `git diff --check`), затем GitHub CI (`go test -race ./...`, Android unit tests + debug APK) и отдельные новые тесты. Этап считается закрытым только при зелёном CI и наличии тестов/бенчмарков на новое поведение. Финальный чек-лист паритета: все split-режимы и anti-shaping, Smart-DNS приоритеты и синтез, 3-фазный WARP, L3-маршрутизация, сетевой автопилот и triplet-память, плюс эксклюзивные мульти-транспорт и серверные протоколы FrameCraft.

## Статус реализации

- Этап 1 Сетевые стратегии: PQ-TLS/классификатор ответов, MSS clamp, SYN/TLS blackhole tracker, dead video CDN failover по SNI-кластерам, Happy Eyeballs (`--race-groups`), симулятор фильтрации в тестах, fuzz/bench — реализовано.
- Этап 2 Smart-DNS: 0-мс синтез (YouTube/AI/Game), degraded media filter, pinning, DoT fallback, no-fallback режим, кэш TTL, счётчики в телеметрии — реализовано.
- Этап 3 WARP/AWG: 3-фазный селектор, phase cache/network key wired в Android, STUN burst, кастомные CPS-пакеты I1..I5, валидация `.conf`, HTTP/2-слот Phase2 реализован в MASQUE-движке и Auto WARP fallback — реализовано.
- Этап 4 TUN/L3: MSS clamp, ICMP port unreachable, IPv6 guard (`--no-ipv6` из Android), единый L3-dispatcher с DNS-выученными IP-правилами, статический WARP split — реализовано.
- Этап 5 Автопилот: классификатор сети, синтезатор каскада, genome learner, triplet store, Android-интеграция — реализовано.
- Этап 6 Эксклюзив: per-domain правила direct/warp/block/dpi, flow inspector + Android UI с закреплением правила в один тап, диагностика Base — реализовано; MASQUE/AWG остаются на своих нативных движках.
- Этап 7 Инженерия: fuzz smoke и 16 КБ ELF проверка в CI, APK/размер библиотек, race-тесты, бенчмарки, симулятор фильтрации — реализовано.

## Догон VelaMirel (v1.9.7)

- Сетевые стратегии: promoted-группа после 2 побед, кэш по родительскому домену, кольцо наблюдённых GGC-хостов, HRR multi-record split (`--hrr`).
- Smart-DNS: health-check AI SNI-узел (300 с) с фильтрацией мёртвых IP, diverse IPv4 через чистые DoH-пулы, discovery YouTube SNI-узел, кастомные порты DoH/DoT (`--doh-port`, `--dot-port`), изолированный full-tunnel DNS-кэш.
- AWG: low-TTL STUN burst (TTL 3–4 через setsockopt), soft rekey каждые 120 с, быстрый сброс stale-сессии.
- Android: счётчики AI-dead/diverse/GGC/Smart-DNS в телеметрии, статус-карточке, диагностике и логах; переключатель HRR в настройках движка.
