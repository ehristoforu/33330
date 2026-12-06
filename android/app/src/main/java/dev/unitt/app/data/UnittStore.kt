package dev.unitt.app.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * The whole user configuration lives in one JSON file, like qWDTT's exported
 * profile. Secrets inside the file are Keystore-encrypted (v1:iv:ct).
 */
class UnittStore(private val ctx: Context) {
    private val file = File(ctx.filesDir, "unitt.json")
    private val lock = Any()

    // Кэш в памяти: UI-клики больше не читают и не расшифровывают файл на
    // каждое обновление. Запись — в одном фоновом потоке, чтобы не блокировать
    // main thread (это и давало «кнопки не всегда обновляются быстро»).
    @Volatile private var cache: AppConfig? = null
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "unitt-store-io").apply { isDaemon = true }
    }

    fun load(): AppConfig {
        synchronized(lock) {
            cache?.let { return it }
            val cfg = if (!file.exists()) {
                AppConfig()
            } else runCatching {
                val text = file.readText()
                val obj = JSONObject(text)
                if (obj.optInt("version", 1) < 4) {
                    val backup = File(ctx.filesDir, "unitt.json.v3.bak")
                    if (!backup.exists()) backup.writeText(text)
                }
                decrypt(AppConfig.fromJson(obj))
            }.getOrDefault(AppConfig())
            cache = cfg
            return cfg
        }
    }

    fun save(cfg: AppConfig) {
        synchronized(lock) { cache = cfg }
        writer.execute {
            synchronized(lock) {
                val tmp = File(ctx.filesDir, "unitt.json.tmp")
                tmp.writeText(encrypt(cfg).toJson().toString(2))
                tmp.renameTo(file)
            }
        }
    }

    fun upsertProfile(p: Profile): AppConfig {
        val cfg = load()
        val list = cfg.profiles.toMutableList()
        val i = list.indexOfFirst { it.id == p.id }
        if (i >= 0) list[i] = p else list.add(p)
        val next = cfg.copy(profiles = list)
        save(next)
        return next
    }

    fun removeProfile(id: String): AppConfig {
        val cfg = load()
        val next = cfg.copy(profiles = cfg.profiles.filterNot { it.id == id })
        if (next.activeId == id) save(next.copy(activeId = next.profiles.firstOrNull()?.id ?: ""))
        else save(next)
        return load()
    }

    fun setActive(id: String): AppConfig {
        val cfg = load()
        val next = cfg.copy(activeId = id)
        save(next)
        return next
    }

    fun upsertHost(h: ManagedHost): AppConfig {
        val cfg = load()
        val list = cfg.managedHosts.toMutableList()
        val i = list.indexOfFirst { it.id == h.id }
        if (i >= 0) list[i] = h else list.add(h)
        val next = cfg.copy(managedHosts = list)
        save(next)
        return next
    }

    fun removeHost(id: String): AppConfig {
        val cfg = load()
        val next = cfg.copy(managedHosts = cfg.managedHosts.filterNot { it.id == id })
        save(next)
        return next
    }

    fun upsertBridgeSet(set: BridgeSet): AppConfig {
        val cfg = load()
        val list = cfg.bridgeSets.toMutableList()
        val i = list.indexOfFirst { it.id == set.id }
        if (i >= 0) list[i] = set else list.add(set)
        val next = cfg.copy(bridgeSets = list)
        save(next)
        return next
    }

    fun removeBridgeSet(id: String): AppConfig {
        val cfg = load()
        val sets = cfg.bridgeSets.filterNot { it.id == id }
        val next = cfg.copy(
            bridgeSets = sets,
            settings = cfg.settings.copy(
                torCustomBridgeSetId = cfg.settings.torCustomBridgeSetId.takeIf { it != id }.orEmpty(),
            ),
            profiles = cfg.profiles.map { p -> if (p.torBridgeSetId == id) p.copy(torBridgeSetId = "") else p },
        )
        save(next)
        return next
    }

    fun setCustomBridgeSet(id: String): AppConfig = updateSettings { it.copy(torCustomBridgeSetId = id) }

    fun removeBridgeGroup(group: String): AppConfig {
        val cfg = load()
        val groups = cfg.profiles.filter { it.torBridgeGroup == group }
        val ids = groups.map { it.id }.toSet()
        val next = cfg.copy(
            profiles = cfg.profiles.filterNot { it.id in ids },
            activeId = if (cfg.activeId in ids) cfg.profiles.firstOrNull { it.id !in ids }?.id.orEmpty() else cfg.activeId,
            bridgeSets = cfg.bridgeSets.filterNot { it.source != "profile" && it.name.trim().ifBlank { "Мои мосты" } == group },
        )
        save(next)
        return next
    }

    fun renameBridgeGroup(old: String, newName: String): AppConfig {
        val name = newName.trim()
        if (name.isBlank() || name == old) return load()
        val cfg = load()
        val next = cfg.copy(
            profiles = cfg.profiles.map { p ->
                if (p.torBridgeGroup != old) p
                else p.copy(torBridgeGroup = name, name = p.name.replaceFirst("$old · ", "$name · "))
            },
            bridgeSets = cfg.bridgeSets.map { s ->
                if (s.source != "profile" && s.name.trim().ifBlank { "Мои мосты" } == old) s.copy(name = name) else s
            },
        )
        save(next)
        return next
    }

    fun saveAutoCache(cache: AutoBridgeCache): AppConfig {
        val cfg = load()
        val next = cfg.copy(autoBridges = cache)
        save(next)
        return next
    }

    fun clearAutoCache(): AppConfig = saveAutoCache(AutoBridgeCache())

    fun updateSettings(transform: (AppSettings) -> AppSettings): AppConfig {
        val cfg = load()
        val next = cfg.copy(settings = transform(cfg.settings))
        save(next)
        return next
    }

    fun effectiveProfile(p: Profile, cfg: AppConfig = load()): Profile {
        val vkToken = p.vkAccessToken.ifBlank { cfg.settings.vkAccountToken }
        // Анонимный VK отключён сервисом: при наличии токена аккаунта старые
        // qwdtt-профили должны идти через аккаунт, иначе подключаются в мёртвый
        // vk-anon и висят в auth.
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
    )

    companion object {
        fun generatePassword(len: Int = 16): String {
            val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
            val r = SecureRandom()
            return buildString { repeat(len) { append(alphabet[r.nextInt(alphabet.length)]) } }
        }
    }
}
