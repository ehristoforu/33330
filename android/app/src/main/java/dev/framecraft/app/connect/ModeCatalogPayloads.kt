package dev.framecraft.app.connect
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

private const val QUIC_PAD = "43424140"

internal fun compactQuicPayload(): String =
    "<b 0xc000000001><b 0x08><r 8><b 0x08><r 8><b 0x004046><b 0x" +
        QUIC_PAD.repeat(17) + "4342>"

internal fun dnsDecoyPayload(): String =
    "<b 0x5a><r 1><b 0x01000001000000000000><b 0x0a636c6f7564666c61726503636f6d00><b 0x00010001>"

internal fun stunDecoyPayload(): String =
    "<b 0x000100082112a442><r 12><b 0x8022000446434654>"
