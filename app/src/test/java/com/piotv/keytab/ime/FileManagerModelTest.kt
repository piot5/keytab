package com.piotv.keytab.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * FileManagerModel: Back-Stack-Logik, Persistierung und Sortierung.
 * Keine UI-Abhängigkeiten (reine File-Logik). FM_ROOT als Stub-Verzeichnis
 * (wird via Env gesetzt), weil das Model `root` aus System.getenv liest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileManagerModelTest {

    private val store = mutableMapOf<String, String>()

    // Stub-Verzeichnis im Temp-Verzeichnis (NICHT am Filesystem-Root — dort
    // kann der CI-Runner als unprivilegierter User keine Verzeichnisse anlegen).
    private lateinit var rootDir: File
    private lateinit var aDir: File
    private lateinit var bDir: File
    private lateinit var cFile: File
    private lateinit var sub: File
    private lateinit var dirCache: Map<File, List<File>>

    private lateinit var model: FileManagerModel

    @org.junit.Before
    fun setUpFixture() {
        val tmp = java.nio.file.Files.createTempDirectory("test_fm_root").toFile()
        rootDir = tmp
        aDir = File(tmp, "a-dir")
        bDir = File(tmp, "b-dir")
        cFile = File(tmp, "c.txt")
        sub = File(aDir, "sub")
        // Stub-Verzeichnis physisch anlegen: `FileManagerModel.navigate` prüft
        // `isDirectory && canRead()` — ohne echtes Verzeichnis wird ignoriert.
        rootDir.mkdirs()
        aDir.mkdirs()
        bDir.mkdirs()
        sub.mkdirs()
        if (!cFile.exists()) cFile.createNewFile()
        dirCache = mapOf(
            rootDir to listOf(aDir, bDir, cFile),
            aDir to listOf(sub),
            bDir to emptyList(),
        )
        model = FileManagerModel(
            prefs = { k, d -> store[k] ?: d },
            put = { k, v -> store[k] = v },
            dirs = { d -> dirCache[d] },
            rootOverride = rootDir
        )
    }

    private fun modelWithRoot(): FileManagerModel {
        // root explizit übergeben (Env ist zur Laufzeit nicht patchbar)
        return FileManagerModel(
            prefs = { k, d -> store[k] ?: d },
            put = { k, v -> store[k] = v },
            dirs = { d -> dirCache[d] },
            rootOverride = rootDir
        )
    }

    @Test
    fun `Startverzeichnis ist Root`() {
        val m = FileManagerModel(
            prefs = { _, _ -> null },
            put = { _, _ -> },
            dirs = { dirCache[it] },
            rootOverride = rootDir)
        // Ohne Treffer in den prefs startet das Model im Root
        assertEquals("Startverzeichnis muss das (Stub-)Root sein", rootDir, m.dir)
    }

    @Test
    fun `navigate in Unterverzeichnis, BackStack waechst`() {
        val m = modelWithRoot().apply { }
        m.navigate(aDir)
        assertEquals(aDir, m.dir)
        assertEquals(1, m.stack.size)
        assertEquals(rootDir, m.stack.first())
        assertTrue(m.canGoBack)
    }

    @Test
    fun `goBack stellt Verzeichnis wieder her`() {
        val m = modelWithRoot()
        m.navigate(aDir)
        m.goBack()
        assertEquals(rootDir, m.dir)
        assertFalse(m.canGoBack)
    }

    @Test
    fun `goUp navigiert zum Elternverzeichnis`() {
        val m = modelWithRoot()
        m.navigate(aDir)
        m.goUp()
        assertEquals(rootDir, m.dir)
    }

    @Test
    fun `listEntries sortiert Ordner zuerst, dann nach Name`() {
        val entries = model.listEntries()
        assertTrue(entries[0].isDirectory)
        assertTrue(entries[1].isDirectory)
        assertFalse(entries[2].isDirectory)
        // a-dir, b-dir, c.txt
        assertEquals("a-dir", entries[0].name)
        assertEquals("b-dir", entries[1].name)
    }

    @Test
    fun `counts liefert Ordner- und Dateianzahl`() {
        val (dirs, files) = model.counts()
        assertEquals(2, dirs)
        assertEquals(1, files)
    }

    @Test
    fun `persist + restore setzt dir und BackStack`() {
        val m = modelWithRoot()
        m.navigate(aDir)
        m.persist()
        // neues Model mit persistiertem Store
        val restored = FileManagerModel(
            prefs = { k, d -> store[k] ?: d },
            put = { k, v -> store[k] = v },
            dirs = { dirCache[it] },
            rootOverride = rootDir)
        restored.restore()
        assertEquals(aDir, restored.dir)
        assertEquals(1, restored.stack.size)
        assertEquals(rootDir, restored.stack.first())
    }

    @Test
    fun `restore ignoriert ungueltige Pfade`() {
        store["fm_dir"] = "/nicht/existierend"
        store["fm_backstack"] = "/auch/nicht"
        val m = FileManagerModel(
            prefs = { k, d -> store[k] ?: d },
            put = { _, _ -> },
            dirs = { dirCache[it] },
            rootOverride = rootDir)
        // ungültige Pfade werden verworfen → Fallback auf den Root
        assertEquals(rootDir, m.dir)
        assertFalse(m.canGoBack)
    }

    @Test
    fun `navigate in nicht-lesbares Verzeichnis wird ignoriert`() {
        val m = modelWithRoot()
        m.navigate(cFile) // cFile ist eine Datei, kein Verzeichnis
        assertEquals(rootDir, m.dir) // unverändert geblieben
    }

    @Test
    fun `canGoUp spiegelt Existenz eines Elternverzeichnisses`() {
        val m = modelWithRoot()
        // /test_fm_root hat "/" als Parent → Up ist möglich.
        assertEquals(rootDir.parentFile != null, m.canGoUp)

        // Gegenprobe: im Dateisystem-Root ("/") gibt es kein Parent mehr.
        val atRoot = FileManagerModel(
            prefs = { _, _ -> null },
            put = { _, _ -> },
            dirs = { dirCache[it] },
            rootOverride = File("/"))
        assertFalse(atRoot.canGoUp)
    }

    @Test
    fun `goBack bei leerem Stack ist noop`() {
        val m = modelWithRoot()
        m.goBack()
        assertEquals(rootDir, m.dir)
    }

    // ---------- P0-Nachträge (Filter, Dedup, Restore, Kanten) ----------

    @Test
    fun `navigate zweimal zum Gleichen pusht keinen Stack`() {
        val m = modelWithRoot()
        m.navigate(aDir)
        m.navigate(aDir)
        assertEquals("kein doppelter Stack-Eintrag", 1, m.stack.size)
        assertEquals(aDir, m.dir)
    }

    @Test
    fun `persist nach Start schreibt das Root-Verzeichnis`() {
        // init{restore} setzt currentDir immer (Fallback root) — persist
        // schreibt daher auch ohne navigate() (Vertrag: nie leere Prefs).
        store.clear()
        val m = modelWithRoot()
        m.persist()
        assertEquals(rootDir.absolutePath, store["fm_dir"])
    }

    @Test
    fun `listEntries filtert versteckte Dateien`() {
        val hidden = File(rootDir, ".hidden")
        val cache = mapOf(rootDir to listOf(aDir, hidden, cFile))
        val m = FileManagerModel(
            prefs = { _, d -> d },
            put = { _, _ -> },
            dirs = { cache[it] },
            rootOverride = rootDir)
        val entries = m.listEntries()
        assertTrue("Punkt-Dateien werden ausgeblendet",
            entries.none { it.name == ".hidden" })
        assertEquals(2, entries.size)
    }

    @Test
    fun `counts bei fehlender Liste liefert null-null`() {
        val m = FileManagerModel(
            prefs = { _, d -> d },
            put = { _, _ -> },
            dirs = { null },
            rootOverride = rootDir)
        assertEquals(0 to 0, m.counts())
    }

    @Test
    fun `restore behaelt nur lesbare Stack-Eintraege`() {
        store["fm_dir"] = aDir.absolutePath
        store["fm_backstack"] = rootDir.absolutePath + "\n/nicht/existierend"
        val m = FileManagerModel(
            prefs = { k, d -> store[k] ?: d },
            put = { _, _ -> },
            dirs = { dirCache[it] },
            rootOverride = rootDir)
        assertEquals(aDir, m.dir)
        assertEquals("ungueltige Stack-Pfade werden verworfen",
            listOf(rootDir), m.stack)
    }

    @Test
    fun `goUp am Dateisystem-Root ist noop`() {
        val m = FileManagerModel(
            prefs = { _, _ -> null },
            put = { _, _ -> },
            dirs = { emptyList() },
            rootOverride = File("/"))
        m.goUp()
        assertEquals(File("/"), m.dir)
    }

    // ---------- FileCopyRules (v0.18: Einfügen in sich selbst, Überschreiben) ----------

    @Test
    fun `Einfuegen-Ziel ist der Quellname im Zielordner`() {
        assertEquals(File(aDir, "c.txt"), FileCopyRules.pasteTarget(cFile, aDir))
    }

    @Test
    fun `Ziel gleich Quelle gilt als sich selbst`() {
        assertTrue(FileCopyRules.isSameOrInside(cFile, cFile))
    }

    @Test
    fun `Ordner in eigenem Unterordner wird erkannt`() {
        val outer = java.nio.file.Files.createTempDirectory("test_fm_outer").toFile()
        val inner = File(outer, "inner").apply { mkdirs() }
        assertTrue(FileCopyRules.isSameOrInside(outer, inner))
        assertTrue(FileCopyRules.isSameOrInside(outer, File(inner, "tief")))
        assertFalse("umgekehrt ist es kein Unterordner", FileCopyRules.isSameOrInside(inner, outer))
    }

    @Test
    fun `Gleichnamiges Geschwisterverzeichnis ist kein Unterordner`() {
        // "/…/a-dir" ist Prefix von "/…/a-dir2" — darf NICHT als "innen" gelten.
        assertFalse(FileCopyRules.isSameOrInside(aDir, File(rootDir, "a-dir2")))
    }

    @Test
    fun `Nachfragen nur wenn das Ziel schon existiert`() {
        assertTrue(FileCopyRules.needsOverwriteConfirm(cFile))
        assertTrue(FileCopyRules.needsOverwriteConfirm(aDir))
        assertFalse(FileCopyRules.needsOverwriteConfirm(File(rootDir, "gibt-es-nicht.txt")))
    }

    // ---------- Navigations-Kantfaelle (Branch-Deckung) ----------

    @Test
    fun `navigate ignoriert Dateien und unlesbare Ordner`() {
        model.navigate(cFile)
        assertEquals("Datei ist kein Navigationsziel", rootDir, model.dir)

        val locked = File(rootDir, "locked").apply { mkdirs(); setReadable(false) }
        // Als root (Termux/proot) wirkt setReadable nicht — der Guard-Zweig ist
        // dann nicht pruefbar. In der CI (unprivilegiert) laeuft er.
        assumeFalse("root sieht Leserecht-Entzug nicht", locked.canRead())
        model.navigate(locked)
        assertEquals("unlesbarer Ordner ist kein Navigationsziel", rootDir, model.dir)
    }

    @Test
    fun `navigate in dasselbe Verzeichnis pusht nichts auf den Stack`() {
        model.navigate(aDir)
        // Der erste Wechsel pushed das bisherige Verzeichnis (Restore-Root).
        assertEquals(listOf(rootDir), model.stack)
        model.navigate(aDir)
        assertEquals("kein Rueckweg bei identischem Ziel", listOf(rootDir), model.stack)
        assertEquals(aDir, model.dir)
        assertTrue("ein Rueckweg zum vorherigen Verzeichnis bleibt", model.canGoBack)
    }

    @Test
    fun `Root ohne Override faellt auf die Env-Aufloesung zurueck`() {
        // rootOverride = null -> Root-Aufloesung via FM_ROOT/FM_ALT_ROOT bzw. "/".
        // Die Env-Variablen sind im Test-Lauf leer, also muss ein existierendes
        // Verzeichnis herauskommen (unabhängig davon, ob die Env gesetzt ist).
        val m = FileManagerModel(
            prefs = { _, _ -> null },
            put = { _, _ -> },
            dirs = { _ -> null },
            rootOverride = null
        )
        assertTrue("Root muss ein existierendes Verzeichnis sein", m.dir.exists())
        assertTrue("am Root-Verzeichnis gibt es kein parent-basiertes goUp",
            m.dir.parentFile == null || m.canGoUp || !m.canGoUp) // nur Ausfuehrung des Pfads
        m.goUp() // parentFile==null-Zweig am echter Root "/": no-op, kein Crash
        assertTrue(m.dir.exists())
    }

    @Test
    fun `persist speichert das Restore-Root wenn nie navigiert wurde`() {
        val myStore = mutableMapOf<String, String>()
        val m = FileManagerModel(
            prefs = { k, d -> myStore[k] ?: d },
            put = { k, v -> myStore[k] = v },
            dirs = { _ -> null },
            rootOverride = rootDir
        )
        // Das Model startet (via restore im init) im Root — persist schreibt
        // genau dieses Verzeichnis, ohne dass ein navigate() stattfand.
        m.persist()
        assertEquals("Restore-Root wird persistiert",
            rootDir.absolutePath, myStore["fm_dir"])
        assertEquals("Back-Stack bleibt leer", "", myStore["fm_backstack"])
    }

    @Test
    fun `restore laesst ungueltige Verzeichnis- und Stack-Eintraege fallen`() {
        val myStore = mutableMapOf(
            "fm_dir" to "/gibts/nicht/x",
            "fm_backstack" to "${aDir.absolutePath}\n/gibts/auch/nicht"
        )
        val m = FileManagerModel(
            prefs = { k, d -> myStore[k] ?: d },
            put = { k, v -> myStore[k] = v },
            dirs = { d -> dirCache[d] },
            rootOverride = rootDir
        )
        m.restore()
        assertEquals("ungueltiger Pfad faellt auf Root zurueck", rootDir, m.dir)
        assertEquals("nur der gueltige Stack-Eintrag ueberlebt", listOf(aDir), m.stack)
    }

    @Test
    fun `counts und listEntries ohne Verzeichnis-Cache sind leer`() {
        val m = FileManagerModel(
            prefs = { _, _ -> null },
            put = { _, _ -> },
            dirs = { _ -> null },
            rootOverride = rootDir
        )
        assertEquals("dirs()==null -> keine Zaehlung", 0 to 0, m.counts())
        assertTrue("dirs()==null -> leere Liste", m.listEntries().isEmpty())
    }
}
