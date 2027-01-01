package dev.framecraft.app.ui

import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

internal object JvmTextResources {
    private val templates: Map<Int, String> by lazy { load() }

    fun get(id: Int, args: Array<out Any?>): String {
        val template = templates[id] ?: return ""
        if (args.isEmpty()) return template
        val safe = Array<Any>(args.size) { index -> args[index] ?: "null" }
        return runCatching { String.format(Locale.getDefault(), template, *safe) }.getOrDefault(template)
    }

    private fun load(): Map<Int, String> {
        val files = findStringsFiles()
        if (files.isEmpty()) return emptyMap()
        val names = resourceNamesById()
        val rawByName = HashMap<String, String>()
        files.forEach { file -> rawByName.putAll(parseStrings(file)) }
        return names.mapNotNull { (id, name) -> rawByName[name]?.let { id to it } }.toMap()
    }

    private fun findStringsFiles(): List<File> {
        val candidates = listOf(
            "src/main/res/values",
            "android/app/src/main/res/values",
            "app/src/main/res/values",
        )
        var dir: File? = File(System.getProperty("user.dir").orEmpty().ifBlank { "." }).absoluteFile
        repeat(8) {
            val base = dir ?: return emptyList()
            for (relative in candidates) {
                val valuesDir = File(base, relative)
                if (!valuesDir.isDirectory) continue
                val files = valuesDir.listFiles { file ->
                    file.isFile && file.name.startsWith("strings") && file.name.endsWith(".xml")
                }?.sortedBy { it.name }.orEmpty()
                if (files.isNotEmpty()) return files
            }
            dir = base.parentFile
        }
        return emptyList()
    }

    private fun resourceNamesById(): Map<Int, String> {
        val holder = runCatching { Class.forName("dev.framecraft.app.R\$string") }.getOrNull() ?: return emptyMap()
        return holder.fields.mapNotNull { field ->
            if (!java.lang.reflect.Modifier.isStatic(field.modifiers) || field.type != Int::class.javaPrimitiveType) return@mapNotNull null
            val id = runCatching { field.getInt(null) }.getOrNull() ?: return@mapNotNull null
            id to field.name
        }.toMap()
    }

    private fun parseStrings(file: File): Map<String, String> {
        val document = file.inputStream().use { stream ->
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stream)
        }
        val nodes = document.getElementsByTagName("string")
        val out = HashMap<String, String>()
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            val name = element.getAttribute("name")
            if (name.isBlank()) continue
            out[name] = decodeAndroidResource(element.firstChild?.nodeValue.orEmpty())
        }
        return out
    }

    private fun decodeAndroidResource(raw: String): String {
        val plain = if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
            raw.substring(1, raw.length - 1)
        } else {
            raw
        }
        val out = StringBuilder(plain.length)
        var index = 0
        while (index < plain.length) {
            val ch = plain[index]
            if (ch != '\\' || index + 1 >= plain.length) {
                out.append(ch)
                index++
                continue
            }
            val next = plain[index + 1]
            when (next) {
                'n' -> {
                    out.append('\n')
                    index += 2
                }
                't' -> {
                    out.append('\t')
                    index += 2
                }
                'r' -> {
                    out.append('\r')
                    index += 2
                }
                '\\' -> {
                    out.append('\\')
                    index += 2
                }
                '"' -> {
                    out.append('"')
                    index += 2
                }
                '\'' -> {
                    out.append('\'')
                    index += 2
                }
                'u' -> {
                    val hex = if (index + 6 <= plain.length) plain.substring(index + 2, index + 6) else ""
                    val code = hex.toIntOrNull(16)
                    if (code != null) {
                        out.append(code.toChar())
                        index += 6
                    } else {
                        out.append(next)
                        index += 2
                    }
                }
                else -> {
                    out.append(next)
                    index += 2
                }
            }
        }
        return out.toString()
    }
}
