package com.zedokmusic.model

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A project as one zip file, to move it between the phone and a PC (or another phone). The zip holds one folder named after the project:
 *
 *     <Name>/<Name>.zedok   <Name>/Samples/   <Name>/Presets/   <Name>/Kits/   <Name>/Banks/
 *
 * Not included: Exports (rendered audio, can be big and is rebuilt), Backup (earlier saves) and Cache (temporary files). Paths inside the project file are absolute on the machine that wrote it;
 * the app looks them up again inside the project's own folders when it opens the project (see DawViewModel.relocate), so a zip opens anywhere.
 * No Android dependency.
 */
object ProjectZip {
    val parts = listOf("Samples", "Presets", "Kits", "Banks")
    const val MAX_ENTRIES = 50_000
    const val MAX_BYTES = 8L * 1024 * 1024 * 1024
    class Result(val name: String, val files: Int, val bytes: Long)

    /** Writes [dir] (a project folder named [name]) into [out]. Returns how many files and how many bytes went in. */
    fun write(name: String, dir: File, out: OutputStream): Result {
        var files = 0; var bytes = 0L
        ZipOutputStream(out.buffered()).use { z ->
            z.setLevel(6)
            fun add(f: File, entry: String) {
                z.putNextEntry(ZipEntry(entry).also { it.time = f.lastModified() })
                f.inputStream().use { it.copyTo(z) }; z.closeEntry(); files++; bytes += f.length()
            }
            val main = File(dir, "$name.zedok"); require(main.isFile) { "the project file is missing" }
            add(main, "$name/$name.zedok")
            for (p in parts) File(dir, p).takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile }?.sortedBy { it.path }?.forEach { f ->
                add(f, "$name/" + f.relativeTo(dir).path.replace(File.separatorChar, '/'))
            }
        }
        return Result(name, files, bytes)
    }

    /**
     * Reads a project zip from [input] into a new folder. [newName] is called with the project's name inside the zip and returns the name to use (it must be free); the folder is created
     * under [root]. Entries outside the project's own folders, with ".." or absolute paths are skipped, and the size and the number of entries are limited (a zip bomb stops with an error and
     * leaves nothing behind). Throws [IllegalArgumentException] with a message the user can read.
     */
    fun read(input: InputStream, root: File, newName: (String) -> String, maxEntries: Int = MAX_ENTRIES, maxBytes: Long = MAX_BYTES): Result {
        val staging = File(root, ".import_" + System.nanoTime()); staging.mkdirs()
        try {
            var files = 0; var bytes = 0L; var original: String? = null; var entries = 0
            ZipInputStream(input.buffered()).use { z ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val e = z.nextEntry ?: break
                    require(++entries <= maxEntries) { "the zip has too many files" }
                    if (e.isDirectory) continue
                    val path = e.name.replace('\\', '/')
                    if (path.startsWith("/") || path.split('/').any { it == ".." || it.isEmpty() } || path.contains(':')) continue
                    val seg = path.split('/'); if (seg.size < 2) continue
                    if (original == null) original = seg[0] else if (original != seg[0]) continue   // one project per zip
                    val rel = seg.drop(1)
                    val ok = (rel.size == 1 && rel[0] == "${seg[0]}.zedok") || (rel.size >= 2 && rel[0] in parts)
                    if (!ok) continue
                    val target = File(staging, rel.joinToString("/"))
                    require(target.canonicalPath.startsWith(staging.canonicalPath + File.separator)) { "the zip has an unsafe path" }
                    target.parentFile?.mkdirs()
                    target.outputStream().use { o ->
                        while (true) { val n = z.read(buf); if (n < 0) break; bytes += n; require(bytes <= maxBytes) { "the project is larger than ${maxBytes / (1024 * 1024)} MB uncompressed" }; o.write(buf, 0, n) }
                    }
                    files++
                }
            }
            val orig = original ?: throw IllegalArgumentException("the zip is empty or is not a ZedokMusic project")
            val main = File(staging, "$orig.zedok"); require(main.isFile) { "there is no project file in the zip (is it a ZedokMusic project?)" }
            val name = newName(orig); val dest = File(root, name)
            require(!dest.exists()) { "a project named \"$name\" already exists" }
            if (name != orig) main.renameTo(File(staging, "$name.zedok"))
            for (p in listOf("Exports", "Backup", "Cache")) File(staging, p).mkdirs()
            require(staging.renameTo(dest)) { "could not create the project folder" }
            return Result(name, files, bytes)
        } catch (t: Throwable) {
            staging.deleteRecursively(); throw t
        }
    }
}
