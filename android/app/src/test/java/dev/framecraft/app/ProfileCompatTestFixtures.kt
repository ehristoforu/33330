package dev.framecraft.app

import dev.framecraft.app.data.Profile
import dev.framecraft.app.data.Server

internal val profileCompatTestUuid = "11111111-1111-1111-1111-111111111111"
internal val profileCompatTestPsk = "0123456789abcdef".repeat(4)
internal val profileCompatTestCa = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----"

internal fun profileCompatTestBase() = Profile(
    id = "p1",
    carrier = "turn",
    provider = "manual",
    authMode = "guest",
    server = Server(host = "example.com"),
    turnUrls = listOf("turn:example.com:3478"),
)
