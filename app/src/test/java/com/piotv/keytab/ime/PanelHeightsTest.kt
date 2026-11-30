package com.piotv.keytab.ime

import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.piotv.keytab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Panel-Hoehen: alle Inhalts-Tabs (Editor, Files, Clipboard, Snippets) muessen im
 * Normalzustand gleich hoch sein — so hoch wie der Editor-Tab, der als einziger
 * zusaetzlich die Buchstaben-Tastatur zeigt.
 *
 * Vorher standen die Panels auf unterschiedlichen Hoehen (Editor 180dp aus dem
 * Layout, die anderen auf der *natuerlichen* Editorhoehe plus Tastatur), und die
 * Tastatur blieb in den Inhalts-Tabs INVISIBLE stehen und zaehlte ihre Hoehe
 * doppelt.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PanelHeightsTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun nightContext(): Context {
        val conf = Configuration(app.resources.configuration)
        conf.uiMode = (conf.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
            Configuration.UI_MODE_NIGHT_YES
        return app.createConfigurationContext(conf)
    }

    private fun inflateRoot(ctx: Context): View =
        LayoutInflater.from(ContextThemeWrapper(ctx, R.style.Theme_KeyTab))
            .inflate(R.layout.keyboard_view, null)

    // ---------- Normalhoehe: Editor + Tastatur ----------

    @Test
    fun `Inhalts-Hoehe ist Editor-Hoehe plus Tastatur`() {
        val root = inflateRoot(nightContext())
        val ed = root.findViewById<View>(R.id.editor_panel)
        val kb = root.findViewById<View>(R.id.kb_panel)
        val width = app.resources.displayMetrics.widthPixels

        val height = PanelHeights.contentPanelHeight(ed, kb, width)
        assertTrue("Tastatur muss messbar sein", kb.measuredHeight > 0)
        // Der Editor hat eine feste Layout-Hoehe (180dp) — genau die wird
        // benutzt, nicht seine (kleinere) Naturalhoehe.
        assertEquals(ed.layoutParams.height + kb.measuredHeight, height)
    }

    @Test
    fun `Inhalts-Hoehe ist 0 bei fehlenden Panels oder ungueltiger Breite`() {
        val root = inflateRoot(nightContext())
        val ed = root.findViewById<View>(R.id.editor_panel)
        val kb = root.findViewById<View>(R.id.kb_panel)
        val width = app.resources.displayMetrics.widthPixels
        assertEquals(0, PanelHeights.contentPanelHeight(null, kb, width))
        assertEquals(0, PanelHeights.contentPanelHeight(ed, null, width))
        assertEquals(0, PanelHeights.contentPanelHeight(ed, kb, 0))
        assertEquals(0, PanelHeights.contentPanelHeight(ed, kb, -5))
    }

    @Test
    fun `applyNormalHeights setzt Files Clip und Snippet auf dieselbe Hoehe`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val editorHeightBefore =
            root.findViewById<View>(R.id.editor_panel).layoutParams.height

        val height = PanelHeights.applyNormalHeights(root, width)
        assertTrue("Hoehe muss ermittelbar sein", height > 0)

        val heights = PanelHeights.CONTENT_PANEL_IDS.map {
            root.findViewById<View>(it).layoutParams.height
        }
        assertEquals("Files/Clip/Snippet: $heights", 1, heights.distinct().size)
        assertEquals(height, heights.first())
        // Das Editor-Panel ist die Referenz und bleibt unangetastet.
        assertEquals(editorHeightBefore,
            root.findViewById<View>(R.id.editor_panel).layoutParams.height)
    }

    @Test
    fun `applyNormalHeights ist idempotent und lässt die Panels nicht wachsen`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val first = PanelHeights.applyNormalHeights(root, width)
        val heightsAfterFirst = PanelHeights.CONTENT_PANEL_IDS.map {
            root.findViewById<View>(it).layoutParams.height
        }
        // Ein zweiter Aufruf (Tab-Wechsel) darf die Panels nicht veraendern —
        // genau daran ist die alte Logik gescheitert.
        val second = PanelHeights.applyNormalHeights(root, width)
        val heightsAfterSecond = PanelHeights.CONTENT_PANEL_IDS.map {
            root.findViewById<View>(it).layoutParams.height
        }
        assertEquals(first, second)
        assertEquals(heightsAfterFirst, heightsAfterSecond)
    }

    @Test
    fun `abc-Tab ist nicht Teil der Panels mit gleicher Hoehe`() {
        // Der Buchstaben-Tab zeigt die Tastatur selbst; seine Hoehe kommt aus
        // den Tasten und darf nicht auf die Editor-Hoehe gezwungen werden.
        assertNotEquals(R.id.kb_panel, PanelHeights.ALL_CONTENT_TAB_IDS[0])
        assertEquals(4, PanelHeights.ALL_CONTENT_TAB_IDS.size)
        assertEquals(3, PanelHeights.CONTENT_PANEL_IDS.size)
        for (id in intArrayOf(R.id.editor_panel, R.id.file_panel, R.id.clip_panel,
                R.id.snippet_panel)) {
            assertTrue("Tab-Panel fehlt: $id",
                PanelHeights.ALL_CONTENT_TAB_IDS.contains(id))
        }
    }

    // ---------- Messen robuster machen ----------

    @Test
    fun `measureHeight misst auch GONE-Views und schuetzt vor Unsinn`() {
        val root = inflateRoot(nightContext())
        val ed = root.findViewById<View>(R.id.editor_panel)
        val width = app.resources.displayMetrics.widthPixels
        // Beim Tab-Wechsel sind Editor-/Buchstaben-Panel bereits GONE —
        // measure() muss trotzdem eine Hoehe liefern.
        ed.visibility = View.GONE
        assertTrue("GONE-View wird trotzdem gemessen",
            PanelHeights.measureHeight(ed, width) > 0)
        assertEquals(0, PanelHeights.measureHeight(null, width))
        assertEquals(0, PanelHeights.measureHeight(ed, 0))
        assertEquals(0, PanelHeights.measureHeight(ed, -10))
    }

    @Test
    fun `editorPanelHeight entspricht der Editor-Hoehe`() {
        val root = inflateRoot(nightContext())
        val ed = root.findViewById<View>(R.id.editor_panel)
        val width = app.resources.displayMetrics.widthPixels
        // Erst messen lassen, dann vergleichen — measuredHeight ist vor dem
        // allerersten measure() noch 0.
        val term = PanelHeights.editorPanelHeight(ed, width)
        assertTrue("Editor-Hoehe muss messbar sein", term > 0)
        // Zweimal messen muss denselben Wert liefern (deterministisch).
        assertEquals(term, PanelHeights.editorPanelHeight(ed, width))
        assertEquals(0, PanelHeights.editorPanelHeight(null, width))
        assertEquals(0, PanelHeights.editorPanelHeight(ed, 0))
    }

    @Test
    fun `Inhalts-Hoehe bleibt bei grosser Schrift und schmaler Breite positiv`() {
        val conf = Configuration(app.resources.configuration)
        conf.fontScale = 1.3f
        val root = inflateRoot(app.createConfigurationContext(conf))
        val ed = root.findViewById<View>(R.id.editor_panel)
        val kb = root.findViewById<View>(R.id.kb_panel)
        val narrow = (app.resources.displayMetrics.widthPixels / 2).coerceAtLeast(1)
        assertTrue(PanelHeights.contentPanelHeight(ed, kb, narrow) > 0)
    }

    // ---------- Begrenzung auf das IME-Fenster ----------

    @Test
    fun `Panel-Hoehe bleibt innerhalb der Systemgrenze und laesst die Chrome-Zeilen frei`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val band = PanelHeights.availableHeight(root)
        val height = PanelHeights.applyNormalHeights(root, width)
        val chrome = PanelHeights.chromeHeight(root, width)

        assertTrue("Hoehe muss positiv bleiben: $height", height > 0)
        assertTrue("Inhalt + Chrome muss in das Band passen: " +
            "$height + $chrome > $band", height + chrome <= band)
    }

    @Test
    fun `chromeHeight zaehlt nur sichtbare Zeilen`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val tabs = root.findViewById<View>(R.id.ime_tabs)

        val withoutMax = PanelHeights.chromeHeight(root, width)
        assertTrue("Tab-Leiste zaehlt mit: $withoutMax", withoutMax > 0)

        tabs.visibility = View.GONE
        assertEquals("nur noch die Tab-Leiste sichtbar",
            0, PanelHeights.chromeHeight(root, width))
    }

    @Test
    fun `availableHeight ist dieselbe Systemgrenze wie beim Maximieren`() {
        val root = inflateRoot(nightContext())
        assertEquals("Normalzustand und Maximieren teilen das Band",
            PanelHeights.maximizeAvailableHeight(root),
            PanelHeights.availableHeight(root))
    }

    @Test
    fun `Band liegt zwischen Systemleisten und Bildschirmrand`() {
        // Band = Bildschirm − Statusleiste − Navigationsleiste. Die Systemleisten
        // koennen niemals 40 % des Bildschirms belegen — weniger als 60 % Band
        // waere ein Rechenfehler (und mehr als der Bildschirm sowieso).
        val root = inflateRoot(nightContext())
        val display = app.resources.displayMetrics.heightPixels
        val band = PanelHeights.maximizeAvailableHeight(root)
        assertTrue("Band muss positiv sein: $band", band > 0)
        assertTrue("Band muss unter dem Bildschirm liegen: $band >= $display", band <= display)
        assertTrue("Band muss mehr als 60 % des Bildschirms sein: $band",
            band > display * 0.6)
    }

    // ---------- Maximieren: das ganze Band (bildschirmfuellend) ----------

    @Test
    fun `maximizeAvailableHeight ist unabhaengig von der gerade gelayouteten Hoehe`() {
        val root = inflateRoot(nightContext())
        val band = PanelHeights.maximizeAvailableHeight(root)
        // Die transitorische Wurzelhoehe darf die Grenze nicht beeinflussen —
        // weder ein grosses noch ein kleines Layout (frueher war hier root.height,
        // das beim Tab-Wechsel noch den *vorherigen* Tab zeigte und das Panel
        // dauerhaft zu klein klemmte).
        root.layout(0, 0, 100, 1915)
        assertEquals("grosses Layout aendert das Band nicht", band,
            PanelHeights.maximizeAvailableHeight(root))
        root.layout(0, 0, 100, 200)
        assertEquals("kleines Layout zieht das Band nicht herunter", band,
            PanelHeights.maximizeAvailableHeight(root))
    }

    @Test
    fun `maximizedPanelHeight fuellt das Band und laesst die Chrome-Zeilen frei`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val window = PanelHeights.maximizeAvailableHeight(root)
        val height = PanelHeights.maximizedPanelHeight(root, width, keyboardVisible = false)
        assertTrue("Panel muss positiv sein: $height", height > 0)
        // Inhalts-Tab: Panel + obere Tab-Leiste + Maximieren-Zeile = Band.
        assertEquals("maximiert muss das Band fuellen",
            window, height + PanelHeights.chromeHeight(root, width))
    }

    @Test
    fun `maximizedPanelHeight laesst im Editor-Tab die Tastatur stehen`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        root.findViewById<View>(R.id.kb_panel).visibility = View.VISIBLE
        root.findViewById<View>(R.id.bottom_row).visibility = View.VISIBLE
        val withKeyboard = PanelHeights.maximizedPanelHeight(root, width, keyboardVisible = true)
        val withoutKeyboard = PanelHeights.maximizedPanelHeight(root, width, keyboardVisible = false)
        val block = PanelHeights.keyboardBlockHeight(root, width)
        assertTrue("Tastaturblock muss messbar sein: $block", block > 0)
        assertEquals("Tastatur wird abgezogen, nicht ignoriert",
            withoutKeyboard - block, withKeyboard)
    }

    // ---------- Keine separate Maximieren-Zeile mehr ----------

    @Test
    fun `maximizeRowHeight ist immer 0`() {
        val root = inflateRoot(nightContext())
        // Es gibt keine separate Maximieren-Zeile mehr, der Wert ist immer 0.
        assertEquals(0, PanelHeights.maximizeRowHeight(root))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `Inhalts-Panels haben dieselbe Hoehe wie der Editor-Tab`() {
        // Echtes Geraeteprofil (411x891dp, xhdpi): auf Robolectrics Standard-
        // Display (470px hoch) ist das IME-Fenster kleiner als Tastatur + Panel,
        // dann greift die Fensterbegrenzung und die Gleichheit ist rechnerisch
        // nicht mehr erreichbar.
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val panel = PanelHeights.applyNormalHeights(root, width)
        val editor = root.findViewById<View>(R.id.editor_panel)
        val keyboard = root.findViewById<View>(R.id.kb_panel)
        // Editor-Tab = Editor-Panel + Tastatur.
        val editorTab = PanelHeights.editorNormalHeight(editor, width) +
            (keyboard.height.takeIf { it > 0 } ?: PanelHeights.measureHeight(keyboard, width))
        // Alle Tabs gleich hoch (kein Max-Zeile-Abzug mehr).
        assertEquals("alle Tabs gleich hoch", editorTab, panel)
        // Und die Fensterbegrenzung greift hier nicht.
        assertTrue("Testfenster muss gross genug sein",
            PanelHeights.availableHeight(root) - PanelHeights.chromeHeight(root, width) >= editorTab)
    }

    @Test
    fun `maximizeRowHeight ist tab-unabhaengig`() {
        val root = inflateRoot(nightContext())
        val visible = PanelHeights.maximizeRowHeight(root)
        // Es gibt keine separate Maximieren-Zeile mehr — der Wert ist immer 0.
        assertEquals(0, visible)
    }

    // ---------- Vorgaben aus der Config-Datei (TabHeights) ----------

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `Config-Vorgabe gewinnt gegen die berechnete Normalhoehe`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val override = 300 * root.resources.displayMetrics.density.toInt()
        val height = PanelHeights.applyNormalHeights(root, width, override)
        assertEquals(override, height)
        for (id in PanelHeights.CONTENT_PANEL_IDS) {
            assertEquals(override, root.findViewById<View>(id).layoutParams.height)
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `zu grosse Normal-Vorgabe wird auf das Fenster begrenzt`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val fenster = PanelHeights.availableHeight(root) - PanelHeights.chromeHeight(root, width)
        assertEquals("Vorgabe passt nicht ins Fenster -> Fenster gewinnt", fenster,
            PanelHeights.applyNormalHeights(root, width, overridePx = 99_999))
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xhdpi")
    fun `maximierte Config-Vorgabe gilt, aber nie ueber das Fenster hinaus`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels
        val frei = PanelHeights.maximizeAvailableHeight(root) -
            PanelHeights.chromeHeight(root, width)
        val kleiner = frei / 2
        assertEquals(kleiner, PanelHeights.maximizedPanelHeight(root, width, false, kleiner))
        assertEquals("zu gross -> freier Platz", frei,
            PanelHeights.maximizedPanelHeight(root, width, false, 99_999))
    }

    // ---------- Maximieren-Schalter im Layout ----------

    @Test
    fun `Maximieren sitzt im File-Header, nicht in eigener Zeile`() {
        val root = inflateRoot(nightContext())
        // Die alte maximize_row ist aus dem Layout entfernt; ihre R.id lässt sich
        // nicht mehr referenzieren (wäre sie noch da, würde dieser Test gar
        // nicht kompilieren). Ersatz-Prüfung: der File-Header-Button existiert.
        assertTrue("btn_maximize_file vorhanden (Maximieren im File-Header)",
            root.findViewById<View>(R.id.btn_maximize_file) != null)
    }

    // ---------- Fallback-Kanten der Hoehenrechnung (Branch-Deckung) ----------

    @Test
    fun `measureHeight schuetzt vor null, Breite 0 und messgaben Views`() {
        val width = app.resources.displayMetrics.widthPixels
        assertEquals("kein View -> 0", 0, PanelHeights.measureHeight(null, width))
        assertEquals("Breite 0 -> 0", 0, PanelHeights.measureHeight(View(app), 0))
        // Eine leere View misst 0 Hoehe: der measuredHeight>0-Fallback greift.
        assertEquals("leere View misst 0", 0, PanelHeights.measureHeight(View(app), width))
    }

    @Test
    fun `editorNormalHeight bevorzugt die feste Layout-Hoehe und faellt auf Messung`() {
        val root = inflateRoot(nightContext())
        val ed = root.findViewById<View>(R.id.editor_panel)
        val width = app.resources.displayMetrics.widthPixels
        assertEquals("feste Layout-Hoehe gewinnt", ed.layoutParams.height,
            PanelHeights.editorNormalHeight(ed, width))
        assertEquals("ohne Editor-Panel -> 0", 0, PanelHeights.editorNormalHeight(null, width))
        assertEquals("Breite 0 -> 0", 0, PanelHeights.editorNormalHeight(ed, 0))
        // View ohne layoutParams (fixe Hoehe nicht ermittelbar) -> Mess-Fallback.
        assertEquals("Mess-Fallback ohne fixe Hoehe", 0,
            PanelHeights.editorNormalHeight(LinearLayout(app), width))
    }

    @Test
    fun `contentPanelHeight faellt auf Messung zurueck wenn nothing fix ist`() {
        val root = inflateRoot(nightContext())
        val kb = root.findViewById<View>(R.id.kb_panel)
        val width = app.resources.displayMetrics.widthPixels
        // Editor ohne fixe Hoehe UND Keyboard ohne Hoehe: beide messen 0 -> 0.
        val plain = LinearLayout(app)
        assertEquals("zwei uninformierte Views -> 0", 0,
            PanelHeights.contentPanelHeight(plain, plain, width))
        // Editor ohne fixe Hoehe (misst 0), Keyboard ueber measure ermittelt:
        // Keyboard ist vor dem Layout 0 hoch -> measure-Fallback liefert > 0.
        val withKb = PanelHeights.contentPanelHeight(plain, kb, width)
        assertTrue("Keyboard muss ueber die Messung beitragen", withKb > 0)
    }

    @Test
    fun `maximizeAvailableHeight ohne Root ist 0`() {
        assertEquals("ohne Root gibt es kein Hoehenband", 0,
            PanelHeights.maximizeAvailableHeight(null))
    }

    @Test
    fun `applyNormalHeights ist idempotent und Respektiert override`() {
        val root = inflateRoot(nightContext())
        val width = app.resources.displayMetrics.widthPixels

        val h1 = PanelHeights.applyNormalHeights(root, width)
        assertTrue("Layout-Root muss eine Hoehe berechnen", h1 > 0)
        val filesPanel = root.findViewById<View>(R.id.file_panel)
        assertEquals("Panel-Hoehe muss gesetzt sein", h1, filesPanel.layoutParams.height)

        // Zweiter Aufruf: Cache hit, kein Re-Messen, identisches Ergebnis.
        val h2 = PanelHeights.applyNormalHeights(root, width)
        assertEquals("idempotent", h1, h2)

        // Override gewinnt gegen den Cache (und wird wie immer begrenzt).
        val h3 = PanelHeights.applyNormalHeights(root, width, overridePx = h1 / 2)
        assertTrue("override muss eine positive Hoehe setzen", h3 > 0)
        assertEquals("override koemmt in den Panels an", h3,
            root.findViewById<View>(R.id.file_panel).layoutParams.height)
    }
}
