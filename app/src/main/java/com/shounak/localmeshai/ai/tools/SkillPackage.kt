package com.shounak.localmeshai.ai.tools

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Raised for any package that cannot be installed; the message is shown to the user as is. */
class SkillPackageException(message: String) : Exception(message)

/** Name, description and version from SKILL.md; enough to list a package without loading its files. */
data class SkillPackageInfo(val name: String, val description: String, val version: String)

/** A validated package: [files] maps package-relative paths (SKILL.md included) to their bytes. */
class ParsedSkillPackage(val info: SkillPackageInfo, val instructions: String, val files: Map<String, ByteArray>)

/**
 * A package read back from disk. [resources] are package-relative paths, [scripts] are names under the scripts folder,
 * and [libraries] are package-relative `lib/<file>.js` paths that run_javascript can import.
 */
data class SkillPackage(val info: SkillPackageInfo, val instructions: String,
    val resources: List<String>, val scripts: List<String>, val libraries: List<String> = emptyList())

/**
 * SKILL.md packages: a folder or .zip with `SKILL.md` (front matter + instructions), optional text
 * resources, optional JavaScript files under `scripts/` (run with run_skill_script) and optional JavaScript
 * libraries under `lib/` (one level, `lib/<file>.js`). A library is a CommonJS style module that assigns its API to
 * `module.exports`; run_javascript imports it as `skill-name/lib/<file>.js` and the code loads it with
 * `solus.require`. Parsing is pure Kotlin so it can be unit tested on the JVM.
 */
object SkillPackageFormat {
    const val SKILL_FILE = "SKILL.md"
    const val MAX_PACKAGES = 32
    const val MAX_DESCRIPTION_CHARS = 1024
    const val MAX_INSTRUCTION_CHARS = 32 * 1024
    const val MAX_FILE_BYTES = 200 * 1024
    const val MAX_TOTAL_BYTES = 2 * 1024 * 1024
    const val MAX_FILES = 64
    const val MAX_ZIP_ENTRIES = 400
    const val MAX_ARCHIVE_BYTES = 8 * 1024 * 1024
    /** Scripts and libraries must fit [JavaScriptTool.MAX_CODE_CHARS] together with the `input` prelude or user code. */
    const val MAX_SCRIPT_CHARS = 16_000
    const val LIB_DIR = "lib/"
    const val MAX_INPUT_CHARS = 3_000
    private val NAME = Regex("[a-z0-9-]{1,48}")
    private val RESOURCE_EXTENSIONS = setOf("md", "txt", "json", "csv")

    fun isValidName(name: String) = NAME.matches(name)

    data class FrontMatter(val values: Map<String, String>, val body: String)

    /** Splits `---` fenced `key: value` lines from the markdown body. Indented lines continue the previous value. */
    fun parseFrontMatter(text: String): FrontMatter {
        val lines = text.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var index = 0
        while (index < lines.size && lines[index].isBlank()) index++
        if (index >= lines.size || lines[index].trim() != "---") throw SkillPackageException("SKILL.md must start with a --- front matter block")
        index++
        val values = LinkedHashMap<String, String>()
        var lastKey: String? = null
        var closed = false
        while (index < lines.size) {
            val line = lines[index++]
            if (line.trim() == "---") { closed = true; break }
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            if (line.first().isWhitespace()) {
                val key = lastKey ?: throw SkillPackageException("Unexpected indented line in the front matter")
                values[key] = (values.getValue(key) + " " + line.trim()).trim()
                continue
            }
            val colon = line.indexOf(':')
            if (colon <= 0) throw SkillPackageException("Front matter lines must look like key: value")
            val key = line.substring(0, colon).trim()
            var value = line.substring(colon + 1).trim()
            if (value == ">" || value == "|" || value == ">-" || value == "|-") value = ""
            if (value.length >= 2 && (value.first() == '"' && value.last() == '"' || value.first() == '\'' && value.last() == '\'')) {
                value = value.substring(1, value.length - 1)
            }
            values[key] = value
            lastKey = key
        }
        if (!closed) throw SkillPackageException("The front matter block is not closed with ---")
        return FrontMatter(values, lines.drop(index).joinToString("\n").trim())
    }

    /** Validates a SKILL.md text and returns its info and instructions. */
    fun parseSkillMd(text: String): Pair<SkillPackageInfo, String> {
        val front = parseFrontMatter(text)
        val name = front.values["name"]?.trim().orEmpty()
        if (name.isEmpty()) throw SkillPackageException("SKILL.md needs a name")
        if (!isValidName(name)) throw SkillPackageException("The name must use only a-z, 0-9 and - (1 to 48 characters)")
        val description = front.values["description"]?.trim().orEmpty()
        if (description.isEmpty()) throw SkillPackageException("SKILL.md needs a description")
        if (description.length > MAX_DESCRIPTION_CHARS) throw SkillPackageException("The description is longer than $MAX_DESCRIPTION_CHARS characters")
        if (front.body.isEmpty()) throw SkillPackageException("SKILL.md has no instructions after the front matter")
        if (front.body.length > MAX_INSTRUCTION_CHARS) throw SkillPackageException("The instructions are longer than ${MAX_INSTRUCTION_CHARS / 1024} KB")
        return SkillPackageInfo(name, description, front.values["version"]?.trim().orEmpty().take(32)) to front.body
    }

    /** True for a safe relative path with no traversal, drive letters, backslashes or empty segments. */
    fun isSafePath(path: String): Boolean {
        if (path.isEmpty() || path.length > 200 || path.startsWith("/") || path.contains('\\') || path.contains('\u0000') || path.contains(':')) return false
        return path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }
    }

    /** Package-relative files that are kept: text resources anywhere and `.js` files directly under `scripts/` or `lib/`. */
    private fun isKept(path: String): Boolean {
        if (path == SKILL_FILE) return true
        val extension = path.substringAfterLast('.', "").lowercase()
        if ((path.startsWith("scripts/") || path.startsWith(LIB_DIR)) && path.count { it == '/' } == 1) return extension == "js"
        return extension in RESOURCE_EXTENSIONS
    }

    /** Reads at most [limit] bytes; fails instead of silently truncating. */
    fun readLimited(input: InputStream, limit: Int, what: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) throw SkillPackageException("$what is too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /** Reads a .zip into relative path -> bytes. Any unsafe entry name rejects the whole archive. */
    fun readZip(input: InputStream): Map<String, ByteArray> {
        val raw = LinkedHashMap<String, ByteArray>()
        var entries = 0
        var total = 0
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (++entries > MAX_ZIP_ENTRIES) throw SkillPackageException("The archive has too many entries")
                    val name = entry.name
                    val trimmed = name.removeSuffix("/")
                    if (!isSafePath(trimmed)) throw SkillPackageException("Unsafe path in the archive: ${name.take(80)}")
                    if (entry.isDirectory) continue
                    if (name.startsWith("__MACOSX/") || trimmed.substringAfterLast('/').startsWith(".")) continue
                    val keep = trimmed.substringAfterLast('/') == SKILL_FILE ||
                        trimmed.substringAfterLast('.', "").lowercase().let { it in RESOURCE_EXTENSIONS || it == "js" }
                    if (!keep) continue
                    val bytes = readLimited(zip, MAX_FILE_BYTES, "File ${trimmed.take(60)}")
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) throw SkillPackageException("The package is larger than ${MAX_TOTAL_BYTES / (1024 * 1024)} MB")
                    raw[trimmed] = bytes
                }
            }
        } catch (failure: SkillPackageException) { throw failure
        } catch (failure: java.io.IOException) { throw SkillPackageException("This is not a readable .zip file")
        } catch (failure: IllegalArgumentException) { throw SkillPackageException("This is not a readable .zip file") }
        return raw
    }

    /** Validates raw archive or folder contents. SKILL.md may sit at the root or inside one top-level folder. */
    fun build(raw: Map<String, ByteArray>): ParsedSkillPackage {
        val skillPaths = raw.keys.filter { it == SKILL_FILE || (it.endsWith("/$SKILL_FILE") && it.count { c -> c == '/' } == 1) }
        if (skillPaths.isEmpty()) throw SkillPackageException("The package has no SKILL.md at its top level")
        val skillPath = skillPaths.minByOrNull { it.length }!!
        val prefix = skillPath.removeSuffix(SKILL_FILE)
        val relative = LinkedHashMap<String, ByteArray>()
        for ((path, bytes) in raw) {
            if (!path.startsWith(prefix) || !isSafePath(path)) continue
            val rel = path.removePrefix(prefix)
            if (isKept(rel)) relative[rel] = bytes
        }
        val skillText = decode(relative.getValue(SKILL_FILE), SKILL_FILE)
        val (info, instructions) = parseSkillMd(skillText)
        if (relative.size > MAX_FILES) throw SkillPackageException("The package has more than $MAX_FILES files")
        var total = 0
        for ((path, bytes) in relative) {
            if (bytes.size > MAX_FILE_BYTES) throw SkillPackageException("$path is larger than ${MAX_FILE_BYTES / 1024} KB")
            total += bytes.size
            if (path.startsWith("scripts/") || path.startsWith(LIB_DIR)) {
                if (decode(bytes, path).length > MAX_SCRIPT_CHARS) throw SkillPackageException("$path is longer than $MAX_SCRIPT_CHARS characters")
            } else if (path != SKILL_FILE) decode(bytes, path)
        }
        if (total > MAX_TOTAL_BYTES) throw SkillPackageException("The package is larger than ${MAX_TOTAL_BYTES / (1024 * 1024)} MB")
        return ParsedSkillPackage(info, instructions, relative)
    }

    /** Builds a package from a lone SKILL.md. */
    fun fromSkillMd(bytes: ByteArray): ParsedSkillPackage = build(mapOf(SKILL_FILE to bytes))

    /** Accepts a .zip or a lone SKILL.md, detected by the zip signature. */
    fun fromBytes(bytes: ByteArray): ParsedSkillPackage {
        val zip = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && bytes[2].toInt() == 3 && bytes[3].toInt() == 4
        return if (zip) build(readZip(bytes.inputStream())) else fromSkillMd(bytes)
    }

    /** Strict UTF-8 so binary files renamed to .md are rejected rather than stored as garbage. */
    private fun decode(bytes: ByteArray, path: String): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes)).toString()
    } catch (_: java.nio.charset.CharacterCodingException) { throw SkillPackageException("$path is not valid UTF-8 text") }

    /** Enabled package names are stored as one comma separated setting. */
    fun parseEnabled(value: String): Set<String> = value.split(',').map { it.trim() }.filter { isValidName(it) }.toSortedSet()
    fun encodeEnabled(names: Set<String>): String = names.filter { isValidName(it) }.sorted().joinToString(",")
}
