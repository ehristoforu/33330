package dev.framecraft.app

import java.util.Base64

internal val modeConfigTestKey = Base64.getEncoder().encodeToString(ByteArray(32) { 3 })
internal val modeConfigTestPeer = Base64.getEncoder().encodeToString(ByteArray(32) { 5 })
internal val modeConfigTestPsk = Base64.getEncoder().encodeToString(ByteArray(32) { 7 })
