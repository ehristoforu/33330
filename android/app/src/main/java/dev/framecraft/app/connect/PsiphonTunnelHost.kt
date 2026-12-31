package dev.framecraft.app.connect

import android.content.Context
import ca.psiphon.PsiphonTunnel
import dev.framecraft.app.tunnel.FrameCraftVpnService

internal class PsiphonTunnelHost(
    private val appContext: Context,
    private val generation: Int,
    private val configProvider: () -> String,
) : PsiphonTunnel.HostService {
    override fun getContext(): Context = appContext

    override fun getPsiphonConfig(): String = configProvider()

    override fun loadLibrary(name: String) {
        val mapped = if (name == "gojni") "fpgojni" else name
        System.loadLibrary(mapped)
    }

    override fun bindToDevice(fd: Long) {
        if (!FrameCraftVpnService.protectExternalFd(fd.toInt())) {
            throw PsiphonTunnel.Exception("protect(fd=$fd) failed")
        }
    }

    override fun onListeningSocksProxyPort(port: Int) {
        PsiphonService.handleSocksPort(generation, port)
    }

    override fun onConnecting() {
        PsiphonService.handleConnecting(generation)
    }

    override fun onConnected() {
        PsiphonService.handleConnected(generation)
    }

    override fun onExiting() {
        PsiphonService.handleExiting(generation)
    }

    override fun onConnectedServerRegion(region: String?) {
        PsiphonService.handleRegion(generation, region.orEmpty())
    }

    override fun onAvailableEgressRegions(regions: MutableList<String>?) {
        PsiphonService.handleRegions(generation, regions?.filterNotNull().orEmpty())
    }

    override fun onBytesTransferred(sent: Long, received: Long) {
        PsiphonService.handleBytes(generation, sent, received)
    }

    override fun onClientAddress(address: String?) {
        PsiphonService.handleClientAddress(generation, address.orEmpty())
    }

    override fun onHomepage(homepage: String?) {
        PsiphonService.handleHomepage(generation, homepage.orEmpty())
    }

    override fun onClientRegion(region: String?) {
        PsiphonService.handleClientRegion(generation, region.orEmpty())
    }

    override fun onDiagnosticMessage(message: String) {
        PsiphonService.handleDiagnostic(generation, message)
    }
}
