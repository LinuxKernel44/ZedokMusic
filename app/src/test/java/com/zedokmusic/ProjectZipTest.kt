package com.zedokmusic

import com.zedokmusic.model.ProjectZip
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ProjectZipTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun project(name: String): File {
        val d = tmp.newFolder("src_" + name)
        File(d, "$name.zedok").writeText("{\"v\":1}")
        File(d, "Samples/Recordings").mkdirs(); File(d, "Samples/kick.wav").writeBytes(ByteArray(1000) { it.toByte() }); File(d, "Samples/Recordings/take.wav").writeBytes(ByteArray(50) { 7 })
        File(d, "Presets/sampler").mkdirs(); File(d, "Presets/sampler/a.zpreset").writeText("x")
        File(d, "Kits/K").mkdirs(); File(d, "Kits/K/kit.zkit").writeText("k"); File(d, "Banks/B").mkdirs(); File(d, "Banks/B/b.sfz").writeText("<region>")
        File(d, "Exports").mkdirs(); File(d, "Exports/Mix.wav").writeBytes(ByteArray(5000)); File(d, "Backup").mkdirs(); File(d, "Backup/old.zedok").writeText("old"); File(d, "Cache").mkdirs(); File(d, "Cache/tmp.wav").writeBytes(ByteArray(10))
        return d
    }
    private fun zipOf(name: String, dir: File) = ByteArrayOutputStream().also { ProjectZip.write(name, dir, it) }.toByteArray()
    private fun entries(zip: ByteArray): List<String> { val l = ArrayList<String>(); java.util.zip.ZipInputStream(ByteArrayInputStream(zip)).use { z -> while (true) { l.add((z.nextEntry ?: break).name) } }; return l }

    @Test fun roundTripKeepsEveryFileAndLeavesOutExportsBackupCache() {
        val z = zipOf("Song", project("Song")); val names = entries(z)
        assertTrue(names.all { it.startsWith("Song/") }); assertFalse(names.any { it.contains("Exports") || it.contains("Backup") || it.contains("Cache") })
        val root = tmp.newFolder("root"); val r = ProjectZip.read(ByteArrayInputStream(z), root, { it })
        assertEquals("Song", r.name); assertEquals(6, r.files)
        val d = File(root, "Song"); assertEquals("{\"v\":1}", File(d, "Song.zedok").readText()); assertArrayEquals(ByteArray(1000) { it.toByte() }, File(d, "Samples/kick.wav").readBytes())
        assertTrue(File(d, "Samples/Recordings/take.wav").isFile && File(d, "Presets/sampler/a.zpreset").isFile && File(d, "Kits/K/kit.zkit").isFile && File(d, "Banks/B/b.sfz").isFile)
        assertTrue(File(d, "Exports").isDirectory && File(d, "Backup").isDirectory && File(d, "Cache").isDirectory); assertFalse(File(d, "Exports/Mix.wav").exists())
    }
    @Test fun anotherNameRenamesTheProjectFile() {
        val root = tmp.newFolder("root2"); val r = ProjectZip.read(ByteArrayInputStream(zipOf("Song", project("Song"))), root, { "Song (2)" })
        assertEquals("Song (2)", r.name); assertTrue(File(root, "Song (2)/Song (2).zedok").isFile); assertFalse(File(root, "Song (2)/Song.zedok").exists())
    }
    @Test fun unsafeEntriesAreSkippedAndNothingEscapes() {
        val bad = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z ->
            fun put(n: String, c: String) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() }
            put("Song/Song.zedok", "{}"); put("Song/Samples/../../evil.txt", "x"); put("/abs/evil.txt", "x"); put("Song/Samples/..\\..\\evil2.txt", "x"); put("Song/Samples/ok.wav", "ok"); put("Song/Other/ignored.txt", "x"); put("Other/Song.zedok", "x"); put("Song/C:/win.txt", "x")
        } }.toByteArray()
        val root = tmp.newFolder("root3"); val r = ProjectZip.read(ByteArrayInputStream(bad), root, { it })
        assertEquals(2, r.files); assertFalse(File(root, "evil.txt").exists() || File(root.parentFile, "evil.txt").exists() || File(root, "Song/evil.txt").exists()); assertTrue(File(root, "Song/Samples/ok.wav").isFile); assertFalse(File(root, "Song/Other").exists())
    }
    @Test fun aNameTakenIsRefusedAndNothingIsLeftBehind() {
        val root = tmp.newFolder("root4"); File(root, "Song").mkdirs()
        try { ProjectZip.read(ByteArrayInputStream(zipOf("Song", project("Song"))), root, { it }); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("already exists")) }
        assertEquals(listOf("Song"), root.list()!!.toList())
    }
    @Test fun notAProjectAndBombsAreRefused() {
        val root = tmp.newFolder("root5")
        for (bytes in listOf(ByteArray(0), "not a zip".toByteArray(), ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("Song/Samples/a.wav")); z.write(1); z.closeEntry() } }.toByteArray())) {
            try { ProjectZip.read(ByteArrayInputStream(bytes), root, { it }); fail("should be refused") } catch (e: IllegalArgumentException) { assertTrue(e.message!!.isNotEmpty()) }
        }
        val big = project("Big"); try { ProjectZip.read(ByteArrayInputStream(zipOf("Big", big)), root, { it }, maxBytes = 500); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("larger")) }
        try { ProjectZip.read(ByteArrayInputStream(zipOf("Big", big)), root, { it }, maxEntries = 3); fail() } catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("too many")) }
        assertTrue("no staging folder left", root.list()!!.none { it.startsWith(".import_") } && root.list()!!.isEmpty())
    }
}
