package com.zedokmusic

import com.zedokmusic.model.AtomicWrite
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AtomicWriteTest {
    @get:Rule val tmp = TemporaryFolder()
    @Test fun writesAndReplaces() {
        val f = tmp.newFile("p.zedok"); AtomicWrite.text(f, "one"); assertEquals("one", f.readText()); AtomicWrite.text(f, "two é"); assertEquals("two é", f.readText())
    }
    @Test fun createsFolderAndLeavesNoTmp() {
        val f = java.io.File(tmp.root, "a/b/p.zedok"); AtomicWrite.text(f, "x"); assertTrue(f.exists()); assertFalse(java.io.File(f.parentFile, "p.zedok.tmp").exists())
    }
    @Test fun aLeftoverTmpFromACrashDoesNotHurt() {
        val f = tmp.newFile("p.zedok"); f.writeText("good"); java.io.File(tmp.root, "p.zedok.tmp").writeText("{half")
        assertEquals("good", f.readText()); AtomicWrite.text(f, "newer"); assertEquals("newer", f.readText()); assertFalse(java.io.File(tmp.root, "p.zedok.tmp").exists())
    }
}
