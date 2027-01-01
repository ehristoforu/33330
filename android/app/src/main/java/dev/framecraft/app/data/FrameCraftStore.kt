package dev.framecraft.app.data
import dev.framecraft.app.R
import dev.framecraft.app.ui.UiText

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

class FrameCraftStore(context: Context) {
    private val core = coreFor(context.applicationContext ?: context)

    fun load(): AppConfig = core.load()

    fun save(cfg: AppConfig) = core.save(cfg)

    fun upsertProfile(p: Profile): AppConfig = core.update { cfg ->
        val list = cfg.profiles.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = p else list.add(p)
        cfg.copy(profiles = list)
    }

    fun removeProfile(id: String): AppConfig = core.update { cfg ->
        val next = cfg.copy(profiles = cfg.profiles.filterNot { it.id == id })
        if (next.activeId == id) next.copy(activeId = next.profiles.firstOrNull()?.id ?: "") else next
    }

    fun setActive(id: String): AppConfig = core.update { it.copy(activeId = id) }

    fun upsertHost(h: ManagedHost): AppConfig = core.update { cfg ->
        val list = cfg.managedHosts.toMutableList()
        val i = list.indexOfFirst { it.id == h.id }
        if (i >= 0) list[i] = h else list.add(h)
        cfg.copy(managedHosts = list)
    }

    fun removeHost(id: String): AppConfig = core.update { cfg ->
        cfg.copy(managedHosts = cfg.managedHosts.filterNot { it.id == id })
    }

    fun upsertBridgeSet(set: BridgeSet): AppConfig = core.update { cfg ->
        val list = cfg.bridgeSets.toMutableList()
        val i = list.indexOfFirst { it.id == set.id }
        if (i >= 0) list[i] = set else list.add(set)
        cfg.copy(bridgeSets = list)
    }

    fun removeBridgeSet(id: String): AppConfig = core.update { cfg ->
        val sets = cfg.bridgeSets.filterNot { it.id == id }
        cfg.copy(
            bridgeSets = sets,
            settings = cfg.settings.copy(
                torCustomBridgeSetId = cfg.settings.torCustomBridgeSetId.takeIf { it != id }.orEmpty(),
            ),
            profiles = cfg.profiles.map { p -> if (p.torBridgeSetId == id) p.copy(torBridgeSetId = "") else p },
        )
    }

    fun setCustomBridgeSet(id: String): AppConfig = updateSettings { it.copy(torCustomBridgeSetId = id) }

    fun removeBridgeGroup(group: String): AppConfig = core.update { cfg ->
        val groups = cfg.profiles.filter { it.torBridgeGroup == group }
        val ids = groups.map { it.id }.toSet()
        cfg.copy(
            profiles = cfg.profiles.filterNot { it.id in ids },
            activeId = if (cfg.activeId in ids) cfg.profiles.firstOrNull { it.id !in ids }?.id.orEmpty() else cfg.activeId,
            bridgeSets = cfg.bridgeSets.filterNot { it.source != "profile" && it.name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) } == group },
        )
    }

    fun renameBridgeGroup(old: String, newName: String): AppConfig {
        val name = newName.trim()
        if (name.isBlank() || name == old) return load()
        return core.update { cfg ->
            cfg.copy(
                profiles = cfg.profiles.map { p ->
                    if (p.torBridgeGroup != old) p
                    else p.copy(torBridgeGroup = name, name = p.name.replaceFirst("$old · ", "$name · "))
                },
                bridgeSets = cfg.bridgeSets.map { s ->
                    if (s.source != "profile" && s.name.trim().ifBlank { UiText.get(R.string.ui_moi_mosty) } == old) s.copy(name = name) else s
                },
            )
        }
    }

    fun saveAutoCache(cache: AutoBridgeCache): AppConfig = core.update { it.copy(autoBridges = cache) }

    fun clearAutoCache(): AppConfig = saveAutoCache(AutoBridgeCache())

    fun saveDnsAutoCache(cache: DnsAutoCache): AppConfig = core.update { it.copy(autoDns = cache) }

    fun clearDnsAutoCache(): AppConfig = saveDnsAutoCache(DnsAutoCache())

    fun saveTgRemoteCache(cache: TgRemoteCache): AppConfig = core.update { it.copy(tgRemote = cache) }

    fun clearTgRemoteCache(): AppConfig = saveTgRemoteCache(TgRemoteCache())

    fun saveSubscription(subscription: DnsSubscription, replaceProfiles: List<Profile>? = null): AppConfig = core.update { cfg ->
        val oldIds = cfg.subscriptions.firstOrNull { it.id == subscription.id }?.profileIds.orEmpty().toSet()
        val profiles = if (replaceProfiles != null) {
            val existing = cfg.profiles.associateBy { it.id }
            val merged = replaceProfiles.map { fresh ->
                val old = existing[fresh.id]
                if (old != null) fresh.copy(dns = if (old.dns.isNotEmpty()) old.dns else fresh.dns) else fresh
            }
            cfg.profiles.filterNot { it.id in oldIds } + merged
        } else {
            cfg.profiles
        }
        val activeId = if (replaceProfiles != null && cfg.activeId in oldIds && profiles.none { it.id == cfg.activeId }) {
            profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }?.id.orEmpty()
        } else {
            cfg.activeId
        }
        cfg.copy(
            profiles = profiles,
            activeId = activeId,
            subscriptions = cfg.subscriptions.filterNot { it.id == subscription.id } + subscription,
        )
    }

    fun removeSubscription(id: String): AppConfig = core.update { cfg ->
        val ids = cfg.subscriptions.firstOrNull { it.id == id }?.profileIds.orEmpty().toSet()
        val profiles = cfg.profiles.filterNot { it.id in ids }
        val activeId = if (cfg.activeId in ids) profiles.firstOrNull { it.compatibleWithMode(cfg.settings.netMode) }?.id.orEmpty() else cfg.activeId
        cfg.copy(
            profiles = profiles,
            activeId = activeId,
            subscriptions = cfg.subscriptions.filterNot { it.id == id },
        )
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings): AppConfig = core.update { cfg ->
        cfg.copy(settings = transform(cfg.settings))
    }

    fun effectiveProfile(p: Profile, cfg: AppConfig = load()): Profile = core.effectiveProfile(p, cfg)

    private class Core(private val app: Context) {
        private val file = File(app.filesDir, "framecraft.json")
        private val lock = Any()
        @Volatile private var cache: AppConfig? = null
        private val writer = Executors.newSingleThreadExecutor { r ->
            Thread(r, "framecraft-store-io").apply { isDaemon = true }
        }

        private fun loadLocked(): AppConfig {
            cache?.let { return it }
            val cfg = if (!file.exists()) {
                AppConfig()
            } else runCatching {
                val text = file.readText()
                val obj = JSONObject(text)
                if (obj.optInt("version", 1) < 4) {
                    val backup = File(app.filesDir, "framecraft.json.v3.bak")
                    if (!backup.exists()) backup.writeText(text)
                }
                decrypt(AppConfig.fromJson(obj))
            }.getOrDefault(AppConfig())
            cache = cfg
            return cfg
        }

        fun load(): AppConfig = synchronized(lock) { loadLocked() }

        fun save(cfg: AppConfig) {
            synchronized(lock) {
                cache = cfg
                writer.execute { write(cfg) }
            }
        }

        fun update(transform: (AppConfig) -> AppConfig): AppConfig {
            synchronized(lock) {
                val next = transform(loadLocked())
                cache = next
                writer.execute { write(next) }
                return next
            }
        }

        private fun write(cfg: AppConfig) {
            runCatching {
                val tmp = File(app.filesDir, "framecraft.json.tmp")
                tmp.writeText(encrypt(cfg).toJson().toString(2))
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        }

        fun effectiveProfile(p: Profile, cfg: AppConfig): Profile {
            val vkToken = p.vkAccessToken.ifBlank { cfg.settings.vkAccountToken }
            val base = if (vkToken.isNotBlank() && (p.provider == "vk-anon" || (p.provider == "vk" && p.authMode == "hashes"))) {
                p.copy(provider = "vk", authMode = "account")
            } else {
                p
            }
            val bridgeSetId = base.torBridgeSetId.ifBlank {
                cfg.bridgeSets.firstOrNull { it.profileId == base.id }?.id.orEmpty()
            }
            return base.copy(
                vkAccessToken = vkToken,
                maxToken = p.maxToken.ifBlank { cfg.settings.maxAccountToken },
                torBridgeSetId = bridgeSetId,
            )
        }

        private fun encrypt(cfg: AppConfig): AppConfig = cfg.copy(
            settings = cfg.settings.copy(
                vkAccountToken = SecureStore.encrypt(cfg.settings.vkAccountToken),
                maxAccountToken = SecureStore.encrypt(cfg.settings.maxAccountToken),
            ),
            profiles = cfg.profiles.map { p ->
                p.copy(
                    server = p.server.copy(password = SecureStore.encrypt(p.server.password)),
                    vkAccessToken = SecureStore.encrypt(p.vkAccessToken),
                    maxToken = SecureStore.encrypt(p.maxToken),
                    turnPass = SecureStore.encrypt(p.turnPass),
                    room = p.room.copy(token = SecureStore.encrypt(p.room.token)),
                    s3 = p.s3.copy(
                        accessKey = SecureStore.encrypt(p.s3.accessKey),
                        secretKey = SecureStore.encrypt(p.s3.secretKey),
                    ),
                )
            },
            managedHosts = cfg.managedHosts.map { h ->
                h.copy(
                    sshPassword = SecureStore.encrypt(h.sshPassword),
                    sshKey = SecureStore.encrypt(h.sshKey),
                    adminToken = SecureStore.encrypt(h.adminToken),
                    password = SecureStore.encrypt(h.password),
                )
            },
            subscriptions = cfg.subscriptions.map { it.copy(url = SecureStore.encrypt(it.url)) },
        )

        private fun decrypt(cfg: AppConfig): AppConfig = cfg.copy(
            settings = cfg.settings.copy(
                vkAccountToken = SecureStore.decrypt(cfg.settings.vkAccountToken),
                maxAccountToken = SecureStore.decrypt(cfg.settings.maxAccountToken),
            ),
            profiles = cfg.profiles.map { p ->
                p.copy(
                    server = p.server.copy(password = SecureStore.decrypt(p.server.password)),
                    vkAccessToken = SecureStore.decrypt(p.vkAccessToken),
                    maxToken = SecureStore.decrypt(p.maxToken),
                    turnPass = SecureStore.decrypt(p.turnPass),
                    room = p.room.copy(token = SecureStore.decrypt(p.room.token)),
                    s3 = p.s3.copy(
                        accessKey = SecureStore.decrypt(p.s3.accessKey),
                        secretKey = SecureStore.decrypt(p.s3.secretKey),
                    ),
                )
            },
            managedHosts = cfg.managedHosts.map { h ->
                h.copy(
                    sshPassword = SecureStore.decrypt(h.sshPassword),
                    sshKey = SecureStore.decrypt(h.sshKey),
                    adminToken = SecureStore.decrypt(h.adminToken),
                    password = SecureStore.decrypt(h.password),
                )
            },
            subscriptions = cfg.subscriptions.map { it.copy(url = SecureStore.decrypt(it.url)) },
        )
    }

    companion object {
        private val cores = ConcurrentHashMap<String, Core>()

        private fun coreFor(app: Context): Core =
            cores.computeIfAbsent(app.filesDir.absolutePath) { Core(app) }

        fun generatePassword(len: Int = 16): String {
            val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
            val r = SecureRandom()
            return buildString { repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) } }
        }
    }
}
