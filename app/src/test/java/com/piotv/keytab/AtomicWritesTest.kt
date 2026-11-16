package com.piotv.keytab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

/**
 * AtomicWrites (v0.25): atomarer Schreibpfad — .tmp + renameTo, inklusive der
 * beiden Defensive-Zweige: Fallback wenn das rename scheitert und tmp-Rest
 * (`.tmp` wird auch im Fehlerfall weggeputzt).
 */
class AtomicWritesTest {

    private val tmpRoot: File
        get() = File(System.getProperty("java.io.tmpdir"), "atomicwrites_test")

    @Test
    fun `writeText legt fehlende Elternverzeichnisse an und ueberschreibt atomar`() {
        val target = File(tmpRoot, "a/b/c.txt")
        AtomicWrites.writeText(target, "inhalt")
        assertEquals("Eltern-Verzeichnis angelegt, Inhalt da", "inhalt", target.readText())
        AtomicWrites.writeText(target, "inhalt-2")
        assertEquals("Erneutes Schreiben ueberschreibt den alten Inhalt", "inhalt-2", target.readText())
        assertFalse("kein .tmp-Rest nach erfolgreichem rename",
            File(target.parentFile, target.name + ".tmp").exists())
        assertTrue(target.deleteRecursively())
    }

    @Test
    fun `writeText wirft fuer ein Verzeichnis statt es still zu ersetzen`() {
        val dir = File(tmpRoot, "zieldir").apply { mkdirs() }
        val tmp = File(dir.parentFile, dir.name + ".tmp")
        var thrown = false
        try {
            AtomicWrites.writeText(dir, "inhalt")
        } catch (_: IOException) {
            thrown = true
        }
        assertTrue("renameTo auf ein Verzeichnis schlaegt fehl → Fallback writeText wirft",
            thrown)
        assertTrue("Ziel ist weiterhin das (leere) Verzeichnis — nicht ersetzt",
            dir.isDirectory && dir.listFiles().isNullOrEmpty())
        assertFalse("tmp wird auch im Fehlerfall aufgeraeumt", tmp.exists())
        dir.deleteRecursively()
    }

    @Test
    fun `tmp-Datei verschwindet nach jedem Schreibvorgang`() {
        val target = File(tmpRoot, "ok/ok.txt")
        AtomicWrites.writeText(target, "x")
        val tmp = File(target.parentFile, target.name + ".tmp")
        assertFalse(tmp.exists())
        assertEquals("x", target.readText())
        target.deleteRecursively()
    }

    @Test
    fun `writeText toleriert Ziele ohne Parent-Angabe`() {
        // Relativer Pfad im Arbeitsverzeichnis: File.parentFile == null deckt den
        // null-afe Zweig von parentFile?.mkdirs(). Aufgeräumt wird im finally.
        val target = File("aw_no_parent_test.tmp")
        try {
            AtomicWrites.writeText(target, "solo")
            assertEquals("solo", target.readText())
            assertFalse("auch hier bleibt kein .tmp liegen",
                File(target.parent, target.name + ".tmp").exists())
        } finally {
            target.delete()
        }
    }
}
