package com.mirrly.tgproxy.service.masque

interface MasqueServiceCallback {
    fun protectAndBindSocket(fd: Int, expectedGeneration: Long, requireVpnProtection: Boolean): Int
    fun getUnderlyingFamilyMask(): Int
    fun getUnderlyingNetworkGeneration(): Long
    fun resolveUnderlyingHost(host: String): Array<String>
    fun onIdentityRefreshed(portableJsonBytes: ByteArray): Boolean

    companion object {
        const val BIND_BOUND = 0
        const val BIND_STALE = 1
        const val BIND_REJECTED = 2
        const val FAMILY_MASK_IPV4 = 1
        const val FAMILY_MASK_IPV6 = 2
        const val FAMILY_MASK_AUTHORITATIVE = 4
    }
}
