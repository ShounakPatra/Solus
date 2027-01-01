package com.shounak.localmeshai.ai.tools

import android.content.Context
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Installed SKILL.md packages under `<root>/<name>/`. Installs extract to a temporary sibling directory, are
 * validated first, and only then renamed into place, so a failed install never leaves a half-written package.
 */
class SkillPackageStore(private val root: File) {
    @Synchronized fun list(): List<SkillPackageInfo> {
        val dirs = root.listFiles { file -> file.isDirectory && SkillPackageFormat.isValidName(file.name) } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            runCatching { SkillPackageFormat.parseSkillMd(File(dir, SkillPackageFormat.SKILL_FILE).readText(Charsets.UTF_8)).first }.getOrNull()
                ?.takeIf { it.name == dir.name }
        }.sortedBy { it.name }
    }

    /** Installs from a .zip or a lone SKILL.md. Replaces a package with the same name. */
    fun install(input: InputStream): SkillPackageInfo =
        install(SkillPackageFormat.fromBytes(SkillPackageFormat.readLimited(input, SkillPackageFormat.MAX_ARCHIVE_BYTES, "The file")))

    @Synchronized fun install(parsed: ParsedSkillPackage): SkillPackageInfo {
        val name = parsed.info.name
        val target = File(root, name)
        if (!target.exists() && list().size >= SkillPackageFormat.MAX_PACKAGES) {
            throw SkillPackageException("At most ${SkillPackageFormat.MAX_PACKAGES} skill packages can be installed")
        }
        if (!root.exists() && !root.mkdirs()) throw SkillPackageException("Could not create the skills folder")
        val temp = File(root, ".tmp-" + UUID.randomUUID())
        val backup = File(root, ".old-" + UUID.randomUUID())
        try {
            for ((path, bytes) in parsed.files) {
                require(SkillPackageFormat.isSafePath(path))
                val file = File(temp, path)
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
            // Re-read what was written so the stored package is exactly what validation accepted.
            SkillPackageFormat.parseSkillMd(File(temp, SkillPackageFormat.SKILL_FILE).readText(Charsets.UTF_8))
            val hadOld = target.exists()
            if (hadOld && !target.renameTo(backup)) throw SkillPackageException("Could not replace the installed package")
            if (!temp.renameTo(target)) {
                if (hadOld) backup.renameTo(target)
                throw SkillPackageException("Could not save the package")
            }
            backup.deleteRecursively()
        } catch (failure: SkillPackageException) { throw failure
        } catch (failure: Exception) { throw SkillPackageException("Could not save the package: ${failure.message?.take(120) ?: "storage error"}")
        } finally { temp.deleteRecursively() }
        return parsed.info
    }

    @Synchronized fun delete(name: String): Boolean {
        if (!SkillPackageFormat.isValidName(name)) return false
        val dir = File(root, name)
        return !dir.exists() || dir.deleteRecursively()
    }

    @Synchronized fun load(name: String): SkillPackage? {
        if (!SkillPackageFormat.isValidName(name)) return null
        val dir = File(root, name)
        val skill = File(dir, SkillPackageFormat.SKILL_FILE)
        if (!skill.isFile) return null
        val (info, instructions) = runCatching { SkillPackageFormat.parseSkillMd(skill.readText(Charsets.UTF_8)) }.getOrNull() ?: return null
        val files = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }.sorted().toList()
        return SkillPackage(info, instructions,
            resources = files.filter { it != SkillPackageFormat.SKILL_FILE && !it.startsWith("scripts/") && !it.startsWith(SkillPackageFormat.LIB_DIR) },
            scripts = files.filter { it.startsWith("scripts/") }.map { it.removePrefix("scripts/") },
            libraries = files.filter { it.startsWith(SkillPackageFormat.LIB_DIR) && it.endsWith(".js") })
    }

    /** Reads a listed resource or script; paths outside the installed file list are never touched. */
    @Synchronized fun readFile(name: String, relativePath: String): String? {
        val pkg = load(name) ?: return null
        val allowed = relativePath in pkg.resources || relativePath in pkg.libraries || (relativePath.startsWith("scripts/") && relativePath.removePrefix("scripts/") in pkg.scripts)
        if (!allowed) return null
        return runCatching { File(File(root, name), relativePath).readText(Charsets.UTF_8) }.getOrNull()
    }

    companion object {
        private var instance: SkillPackageStore? = null
        @Synchronized fun get(context: Context): SkillPackageStore {
            val root = File(context.applicationContext.filesDir, "skills")
            return instance?.takeIf { it.root == root } ?: SkillPackageStore(root).also { instance = it }
        }
    }
}
