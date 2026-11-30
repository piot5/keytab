package com.piotv.keytab.ime

import android.Manifest
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import com.piotv.keytab.Prefs
import com.piotv.keytab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Files-Panel: Navigation in Unterverzeichnisse, Back-Stack (Zurück-Button),
 * Up-Navigation, Tipp auf Datei → Pfad-Commit, Zustands-Persistenz in Prefs.
 * Startverzeichnis wird über die Prefs gesetzt (restoreSaved), damit die
 * Tests deterministisch sind und nicht vom echten Speicher abhängen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileManagerPanelTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var base: File
    private lateinit var sub: File
    /** Testhaken für den SAF-Ordnerzugriff zurücksetzen (kein echter Provider in JVM-Tests). */
    @org.junit.After
    fun resetStorageAccessOverride() {
        SafAccess.resetForTests()
    }



    /** legt <tmp>/fmp-<suffix>/ an, setzt fm_dir-Prefs und baut das Panel */
    private fun panelWithTree(suffix: String, committed: MutableList<String>? = null): Triple<View, FileManagerPanel, File> {
        base = File(app.filesDir, "fmp-$suffix").apply {
            deleteRecursively(); mkdirs()
        }
        sub = File(base, "sub").apply { mkdirs() }
        File(base, "a.txt").writeText("inhalt")
        Prefs.of(app).edit()
            .putString("fm_dir", base.absolutePath)
            .putString("fm_backstack", null)
            .commit()
        val root = inflateKeyboardRoot(app)
        val panel = FileManagerPanel(
            app, root, directExecutor, mainHandler,
            FileManagerPanel.FileManagerCallbacks(onCommit = { committed?.add(it) })
        )
        shadowOf(Looper.getMainLooper()).idle()
        return Triple(root, panel, base)
    }

    private fun labels(root: View): List<String> {
        val list = root.findViewById<ListView>(R.id.file_list)
        return (0 until list.adapter.count).map { list.adapter.getItem(it).toString() }
    }

    private fun click(list: ListView, position: Int) {
        list.performItemClick(list, position, list.getItemIdAtPosition(position))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun dirLabel(root: View) = root.findViewById<TextView>(R.id.file_dir).text.toString()

    @Test
    fun `Start zeigt das gespeicherte Verzeichnis mit Inhalt`() {
        val (root, _, _) = panelWithTree("start")
        assertEquals(base.absolutePath, dirLabel(root))
        val labels = labels(root)
        assertTrue("Unterordner sollte zuerst kommen (dirs zuerst)", labels.first().contains("sub"))
        assertTrue(labels.any { it.contains("a.txt") })
    }

    @Test
    fun `Tipp auf Ordner navigiert hinein und Zurueck kehrt zum Ausgangsort zurueck`() {
        val (root, _, _) = panelWithTree("nav")
        click(root.findViewById(R.id.file_list), 0)
        assertEquals(sub.absolutePath, dirLabel(root))
        val back = root.findViewById<Button>(R.id.btn_back_dir)
        assertEquals("Zurück-Button sichtbar, wenn BackStack gefüllt", View.VISIBLE, back.visibility)
        back.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(base.absolutePath, dirLabel(root))
        assertEquals("BackStack leer → Zurück ausgeblendet", View.GONE, back.visibility)
    }

    @Test
    fun `Up-Button navigiert zum Elternverzeichnis`() {
        val (root, _, _) = panelWithTree("up")
        click(root.findViewById(R.id.file_list), 0)
        root.findViewById<Button>(R.id.btn_up_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(base.absolutePath, dirLabel(root))
    }

    @Test
    fun `Tipp auf Datei commitet den absoluten Pfad`() {
        val committed = mutableListOf<String>()
        panelWithTree("commit", committed)
        // nur die Datei zählt: erst in sub navigieren (nur a.txt liegt in base;
        // darum navigieren wir in ein leeres Verzeichnis mit genau einer Datei)
        val only = File(base, "only").apply { mkdirs() }
        File(only, "note.md").writeText("x")
        Prefs.of(app).edit().putString("fm_dir", only.absolutePath).commit()
        val root2 = inflateKeyboardRoot(app)
        FileManagerPanel(
            app, root2, directExecutor, mainHandler,
            FileManagerPanel.FileManagerCallbacks(onCommit = { committed.add(it) })
        )
        shadowOf(Looper.getMainLooper()).idle()
        click(root2.findViewById(R.id.file_list), 0)
        assertEquals(listOf(File(only, "note.md").absolutePath), committed)
    }

    @Test
    fun `Navigation persistiert Verzeichnis und BackStack in den Prefs`() {
        val (root, _, _) = panelWithTree("persist")
        click(root.findViewById(R.id.file_list), 0)
        val prefs = Prefs.of(app)
        assertEquals(sub.absolutePath, prefs.getString("fm_dir", null))
        assertEquals(base.absolutePath, prefs.getString("fm_backstack", null))
        root.findViewById<Button>(R.id.btn_back_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Nach Zurück ist fm_dir wieder base",
            base.absolutePath, prefs.getString("fm_dir", null))
    }

    /**
     * Android 13+: `READ_MEDIA_IMAGES` gibt nur Bilder frei — der Hinweis über der
     * Liste nennt deshalb „Ordner und Bilder“, nicht nur Zahlen. Ohne diesen Zusatz
     * wirkt ein Ordner ohne Bilder wie ein Fehler (F-Droid-Testerbericht 2026-10-13).
     */
    @Test
    fun `Mit Medienzugriff nennt der Hinweis nur Ordner und Bilder`() {
        shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        val (root, _, _) = panelWithTree("media")
        val hint = root.findViewById<TextView>(R.id.file_hint).text.toString()
        assertEquals(app.getString(R.string.fm_dir_summary_media, 1, 1), hint)
    }

    /** Bis Android 12 deckt `READ_EXTERNAL_STORAGE` den ganzen Speicher ab → alte Zeile. */
    @Test
    fun `Ohne Medienzugriff bleibt der Hinweis bei reinen Zahlen`() {
        val (root, _, _) = panelWithTree("plain")
        val hint = root.findViewById<TextView>(R.id.file_hint).text.toString()
        assertEquals(app.getString(R.string.fm_dir_summary, 1, 1), hint)
    }

    /**
     * SAF-Modus (ab v0.24, Ersatz für „Alle Dateien“): bei freigegebenem Ordner
     * sind alle Dateitypen sichtbar — der Hinweis nennt keine Bild-Einschränkung.
     * In Robolectric gibt es keinen echten Dokument-Provider: das Listing liefert
     * keinen Zugriff, der Hinweis fällt sauber auf „Kein Speicherzugriff“ zurück
     * (der Zusatz „nur Bilder“ wäre hier falsch).
     */
    @Test
    fun `Im SAF-Modus bleibt der Hinweis ehrlich statt Bilder anzunehmen`() {
        SafAccess.override = true
        Prefs.of(app).edit()
            .putString("fm_dir", "saf|" + SafAccess.TEST_URI + "|primary:Download")
            .putString("fm_backstack", null)
            .commit()
        val root = inflateKeyboardRoot(app)
        FileManagerPanel(
            app, root, directExecutor, mainHandler,
            FileManagerPanel.FileManagerCallbacks(onCommit = {})
        )
        shadowOf(Looper.getMainLooper()).idle()
        val hint = root.findViewById<TextView>(R.id.file_hint).text.toString()
        assertEquals(app.getString(R.string.fm_no_storage_access), hint)
    }

    /**
     * Regression zum Geräteabsturz vom 2026-10-12 (`WindowManager$BadTokenException`,
     * „token null is not valid“) und Abdeckung des in v0.20 ergänzten Menüpunkts
     * „Im Editor öffnen“ (`FileManagerCallbacks.onOpenInEditor`): der Long-Press muss
     * das Kontextmenü aufbauen und `true` melden. Im Test gibt es kein Fenster-Token,
     * `ImeDialog.show` zeigt dann nur einen Hinweis — vorher stürzte es hier ab.
     */
    @Test
    fun `Long-Press auf eine Datei baut das Kontextmenue ohne Absturz auf`() {
        val (root, _, _) = panelWithTree("menu")
        val list = root.findViewById<ListView>(R.id.file_list)
        val position = labels(root).indexOfFirst { it.contains("a.txt") }
        assertTrue("a.txt muss in der Liste stehen", position >= 0)
        val handled = list.onItemLongClickListener
            ?.onItemLongClick(list, null, position, list.getItemIdAtPosition(position))
        assertTrue("Long-Press muss als behandelt gemeldet werden", handled == true)
    }

    // ---------- Restore-Modi, Fallback-Kanten und Paste-Defense (Branch-Deckung) ----------

    private fun panelFromPrefs(): View {
        val root = inflateKeyboardRoot(app)
        FileManagerPanel(
            app, root, directExecutor, mainHandler,
            FileManagerPanel.FileManagerCallbacks(onCommit = {})
        )
        shadowOf(Looper.getMainLooper()).idle()
        return root
    }

    @Test
    fun `Konstruktion ohne jede Pref faellt ohne Crash auf einen Fallback`() {
        Prefs.of(app).edit().clear().commit()
        SafAccess.override = false
        val root = panelFromPrefs()
        // Kein gespeichertes Verzeichnis, kein Baum: Init stuft auf externen
        // Speicher / Download-Fallback bzw. "/" — Hauptsache gesetzt und stabil.
        assertTrue("Fallback-Verzeichnis muss gesetzt sein", dirLabel(root).isNotEmpty())
    }

    @Test
    fun `SAF-Eintrag ohne aktiven Baum startet im Datei-Modus`() {
        Prefs.of(app).edit()
            .putString("fm_dir", "saf|" + SafAccess.TEST_URI + "|subdir")
            .putString("fm_backstack", null)
            .commit()
        SafAccess.override = false // kein Baum: SAF-Eintrag darf nicht greifen
        val root = panelFromPrefs()
        assertFalse("SAF-Eintrag darf ohne Baum nicht als Pfad landen",
            dirLabel(root).contains("subdir"))
    }

    @Test
    fun `SAF-Modus startet an der Baumwurzel und Back ruft den Doc-Stack ab`() {
        SafAccess.override = true
        Prefs.of(app).edit()
            // File-Eintrag im SAF-Modus: irrelevant, Wurzel gilt.
            .putString("fm_dir", File(app.filesDir, "egal").absolutePath)
            .putString("fm_backstack", "saf|" + SafAccess.TEST_URI + "|docA\n/robo/nicht/da")
            .commit()
        val root = panelFromPrefs()

        // Back 1: docBackStack=[docA] wird abgerufen, refresh() laeuft (Provider leer).
        root.findViewById<Button>(R.id.btn_back_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Back 2/3: Stapel leer, File-Stapel bleibt unberuehrt -> stabil.
        root.findViewById<Button>(R.id.btn_back_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        root.findViewById<Button>(R.id.btn_back_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Up im SAF-Modus: parentDocId("docA") ist null -> no-op, kein Crash.
        root.findViewById<Button>(R.id.btn_up_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Panel bleibt nach Navigation gueltig", dirLabel(root).isNotEmpty())
    }

    @Test
    fun `SAF-Eintrag eines fremden Baums greift nicht`() {
        SafAccess.override = true // aktiver Baum = TEST_URI
        Prefs.of(app).edit()
            .putString("fm_dir", "saf|content://anderer/baum|x")
            .putString("fm_backstack", null)
            .commit()
        val root = panelFromPrefs()
        // Der gespeicherte Baum gleicht nicht dem aktiven -> Start an der Wurzel.
        assertFalse("fremder Baum darf nicht uebernommen werden",
            dirLabel(root).contains("anderer"))
    }

    @Test
    fun `Paste ohne Kopiervorlage tut nichts`() {
        val (root, _, _) = panelWithTree("pasteempty")
        val paste = root.findViewById<Button>(R.id.btn_paste_dir)
        val before = dirLabel(root)
        paste.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("kein Zustandswechsel ohne pendingCopy", before, dirLabel(root))
    }

    @Test
    fun `Kaputte SAF-Zeilen im File-BackStack fallen weg`() {
        base = File(app.filesDir, "fmp-brokenstack").apply { deleteRecursively(); mkdirs() }
        val unterordner = File(base, "unterordner").apply { mkdirs() }
        Prefs.of(app).edit()
            .putString("fm_dir", base.absolutePath)
            // Zeile 1: "saf|ohne-docId" -> tree ohne docId (parseSafStack null)
            // Zeile 3: vollstaendiges SAF-Format -> im File-Modus unerwuenscht
            .putString("fm_backstack",
                "saf|ohne-docId\n${unterordner.absolutePath}\nsaf|zwei|vier|fuenf")
            .commit()
        SafAccess.override = false
        val root = panelFromPrefs()
        root.findViewById<Button>(R.id.btn_back_dir).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Back fuehrt in den einzigen validen Eintrag",
            unterordner.absolutePath, dirLabel(root))
    }
}
