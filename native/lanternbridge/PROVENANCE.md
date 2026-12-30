# Lantern bridge provenance

Исходники `core/lanternbridge` перенесены из проекта MSN-GUARD
(https://github.com/mbm110/msn-guard) на коммите
`7dec9b770127b5786b33aed607ca8ad9cdee5af2` (ветка
`backup/proton-account-actions-7dec9b77`).

Вендоренная копия Radiance находится в `third_party/radiance` (лицензия
GPL-3.0, текст — `third_party/radiance/LICENSE`). Вендоренная копия
соответствует upstream `getlantern/radiance` `0c920c73b969` с изменением:
на Android всегда используется gVisor TUN-стек.

Изменения FrameCraft: удалена лишняя закрывающая скобка в
`third_party/radiance/vpn/boxoptions_tun_test.go` и применено форматирование
`gofmt`. Сборка sidecar для Android — `scripts/build-lantern-android.sh`.
