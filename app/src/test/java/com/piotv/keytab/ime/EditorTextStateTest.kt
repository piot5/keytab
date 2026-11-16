package com.piotv.keytab.ime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * EditorTextState (v0.25): die Android-freien Editor-Berechnungen —
 * Cursor-/Löschbereiche, Gutter-Nummerierung mit umbrochenen Zeilen,
 * Ordner-Browser-Sortierung (Ordner zuerst), Picker-Zeilen und Send-to-App.
 */
class EditorTextStateTest {

    // ---------- Bereiche / Clamp ----------

    @Test
    fun `deleteBeforeRange haengt count Zeichen vor den Cursor`() {
        assertEquals(EditorTextState.Range(3, 5),
            EditorTextState.deleteBeforeRange(length = 5, cursor = 5, count = 2))
        assertEquals("weniger Text als count klemmt am Anfang",
            EditorTextState.Range(0, 3),
            EditorTextState.deleteBeforeRange(5, 3, 10))
        assertEquals("negativer count wirkt wie 0 (leerer Bereich)",
            EditorTextState.Range(3, 3),
            EditorTextState.deleteBeforeRange(5, 3, -2))
    }

    @Test
    fun `clamp begrenzt Selection auf Textlaenge`() {
        assertEquals(0, EditorTextState.clamp(-2, 5))
        assertEquals(5, EditorTextState.clamp(9, 5))
        assertEquals(3, EditorTextState.clamp(3, 5))
    }

    // ---------- Gutter ----------

    @Test
    fun `gutterForLineStarts nummeriert logische Zeilen und spart Umbrochene aus`() {
        val text = "ab\ncd ef\ng"
        // Zeilen-Starts ohne Umbruch: 0, 3, 9 → fortlaufende Nummerierung.
        assertEquals("1\n2\n3",
            EditorTextState.gutterForLineStarts(text, intArrayOf(0, 3, 9)))
        // Start 2 liegt INNERHALB von "cd ef" (davor kein \n) → Leerzeile.
        assertEquals("1\n \n2",
            EditorTextState.gutterForLineStarts("abcd\nef", intArrayOf(0, 2, 5)))
    }

    @Test
    fun `gutterLogical zaehlt logische Zeilen ohne Layout`() {
        assertEquals("1\n2\n3", EditorTextState.gutterLogical("a\nb\nc"))
        assertEquals("1", EditorTextState.gutterLogical(""))
    }

    // ---------- Ordner-Browser ----------

    @Test
    fun `entryLabel unterscheidet Ordner und Datei`() {
        val dir = java.nio.file.Files.createTempDirectory("ets").toFile()
        val file = File(dir, "note.txt")
        assertTrue(file.createNewFile())
        assertEquals("📁 ${dir.name}/", EditorTextState.entryLabel(dir))
        assertEquals("📄 note.txt", EditorTextState.entryLabel(file))
        file.delete(); dir.delete()
    }

    @Test
    fun `visibleEntries sortiert Ordner zuerst versteckte weg und null leer`() {
        val dir = java.nio.file.Files.createTempDirectory("ets").toFile()
        val sub = File(dir, "sub").apply { mkdirs() }
        val a = File(dir, "a.txt").apply { createNewFile() }
        File(dir, ".hidden").apply { createNewFile() }

        val entries = EditorTextState.visibleEntries(dir)
        assertEquals("Ordner zuerst, Versteckte gefiltert",
            listOf(sub.name, a.name), entries.map { it.name })

        assertEquals("null-Dir liefert leere Liste (defensiv)",
            emptyList<File>(), EditorTextState.visibleEntries(null))

        File(dir, "z.txt").apply { createNewFile() }
        assertEquals("mehrere Dateien alphabetisch (lowercase)",
            listOf("a.txt", "z.txt"),
            EditorTextState.visibleEntries(dir).filter { it.isFile }.map { it.name })

        a.delete(); sub.delete(); dir.delete()
    }

    @Test
    fun `readFile fehlt als leerer String`() {
        val missing = File(java.lang.System.getProperty("java.io.tmpdir"), "nicht_da_$$.txt")
        assertEquals("", EditorTextState.readFile(missing))
    }

    @Test
    fun `pickerItems setzt Parent-Zeile oben und Leerhinweis`() {
        assertEquals(listOf("▲ ..", "a", "b"),
            EditorTextState.pickerItems(hasParent = true,
                items = listOf("a", "b"), upLabel = "▲ ..", emptyLabel = "(leer)"))
        assertEquals(listOf("(leer)"),
            EditorTextState.pickerItems(false, emptyList(), "▲ ..", "(leer)"))
        assertEquals(listOf("nur"),
            EditorTextState.pickerItems(false, listOf("nur"), "▲ ..", "(leer)"))
    }

    // ---------- Send-to-App ----------

    @Test
    fun `sendUpText nimmt die Auswahl sonst den ganzen Text`() {
        assertEquals("cde", EditorTextState.sendUpText("abcdef", 2, 5))
        assertEquals("abcdef", EditorTextState.sendUpText("abcdef", 3, 3))
        assertEquals("Umgekehrte Auswahl wird normalisiert", "cde",
            EditorTextState.sendUpText("abcdef", 5, 2))
        assertEquals("Clamp bei ausserhalb liegenden Selections", "abcdef",
            EditorTextState.sendUpText("abcdef", -1, 99))
    }

    // ---------- Farb-Ressourcen ----------

    @Test
    fun `colorRes mappt jede Highlight-Art auf eine eigene Farbe`() {
        val colors = EditorHighlightLogic.Kind.entries.map { EditorTextState.colorRes(it) }
        assertEquals(" jede Highlight-Art hat ihre eigene Ressource",
            colors.size, colors.toSet().size)
        assertArrayEquals(colors.toTypedArray(),
            EditorHighlightLogic.Kind.entries.map { EditorTextState.colorRes(it) }
                .toTypedArray())
    }
}
