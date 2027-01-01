package dev.framecraft.app.base
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

data class StrategyValidation(
    val ok: Boolean,
    val errors: List<String>,
    val warnings: List<String> = emptyList(),
    val normalizedArgs: String = "",
    val groupCount: Int = 1,
    val hasFake: Boolean = false,
    val hasOob: Boolean = false,
    val hasTlsRec: Boolean = false,
    val hasAnti16kb: Boolean = false,
    val hasDropSack: Boolean = false,
    val hasHostFilter: Boolean = false,
    val hasCircular: Boolean = false,
)

object StrategyValidator {
    internal val longValueOptions = setOf(
        "--ip", "--port", "--max-conn", "--buf-size", "--debug", "--def-ttl",
        "--tcp-timeout", "--tls-timeout", "--cache-ttl", "--cache-file", "--proto",
        "--conn-ip", "--copy", "--await-int", "--protect-path", "--cache-merge", "--pidfile",
        "--hosts", "--ipset", "--pf", "--round", "--split", "--multisplit",
        "--disorder", "--multidisorder", "--oob", "--disoob", "--fake",
        "--hostfakesplit", "--fake-sni", "--fake-host", "--ttl", "--fake-offset",
        "--fake-data", "--fake-tls-mod", "--tls-mod", "--oob-data", "--mod-http",
        "--tlsrec", "--tlsminor", "--tls-minor", "--udp-fake",
        "--auto", "--new", "--auto-mode", "--connect-to", "--comment", "--disorder-ttl",
        "--rcvbuf", "--mss", "--tiny-mss", "--wssize", "--anti-16kb", "--udp-pad",
        "--udp-ttl", "--fake-data2", "--udp-fake2", "--autottl", "--host-cache-file",
        "--tls-pad", "--udp-redirect", "--circular-cfg", "--payload", "--pf",
    )

    internal val longFlagOptions = setOf(
        "--no-domain", "--no-ipv6", "--no-udp", "--no-tlsrec", "--help", "--version", "--chameleon",
        "--transparent", "--tfo", "--md5sig", "--drop-sack", "--no-drop-sack",
        "--rst", "--wait-send", "--drop-quic", "--quic-upgrade", "--quic-rand", "--hrr",
        "--host-cache", "--no-host-cache", "--circular", "--methodeol", "--daemon",
    )

    internal val optionalValueOptions = setOf(
        "--split", "--multisplit", "--disorder", "--multidisorder", "--oob",
        "--disoob", "--fake", "--tlsrec", "--hostfakesplit", "--fake-offset",
        "--udp-fake", "--autottl", "--wssize", "--anti-16kb", "--mss", "--tiny-mss",
        "--circular-cfg", "--auto", "--new",
    )

    internal val posValueOptions = setOf(
        "--split", "--multisplit", "--disorder", "--multidisorder", "--oob",
        "--disoob", "--fake", "--tlsrec", "--fake-offset",
    )

    internal val shortValueOptions = setOf(
        'i', 'p', 'c', 'b', 'T', 'W', 'u', 'K', 'H', 'j', 'V', 'R', 's', 'd',
        'o', 'q', 'f', 'n', 't', 'O', 'l', 'Q', 'e', 'M', 'r', 'm', 'a', 'g',
        'A', 'L', 'B', 'y', 'C', 'x', 'I', 'P', 'z', 'w',
    )

    internal val shortFlagOptions = setOf('S', 'N', 'U', 'X', 'F', 'E', 'Y', '0', 'D', 'h', 'v', 'Z')

    internal val warningValueOptions = setOf(
        "--fake-tls", "--fake-http", "--fake-data", "--fake-data-external",
        "--fake-tls-blob", "--fake-http-blob",
        "--badsum", "--badseq", "--seqovl", "--tcp-ts", "--ip-id", "--ip-id-seq",
        "--repeats", "--dup", "--dup-ttl", "--dpi-desync-fooling",
        "--filter-tcp", "--filter-udp", "--filter-l7", "--wf-tcp", "--wf-udp",
    )

    fun validate(args: String): StrategyValidation = validateStrategyTokens(BaseStrategies.splitArgs(args))

    fun validateTokens(rawTokens: List<String>): StrategyValidation = validateStrategyTokens(rawTokens)

    fun supportedTokens(rawTokens: List<String>): List<String> = supportedStrategyTokens(rawTokens)
}
