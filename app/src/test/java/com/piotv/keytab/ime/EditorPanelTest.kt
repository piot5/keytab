package com.piotv.keytab.ime

import android.content.Context
import android.content.ClipboardManager
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.piotv.keytab.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.util.concurrent.Executor

/** Direkter Executor: Runnables laufen synchron → deterministische Tests. */
internal val directExecutor: Executor = Executor { it.run() }

internal fun inflateKeyboardRoot(context: Context): View =
    LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_KeyTab))
        .inflate(R.layout.keyboard_view, null)

/**
 * Editor-Panel: Einfügen/Löschen am Cursor, Wort-Löschen, Gutter-Nummerierung,
 * Highlight-Spans. (Aus PanelsTest.kt getrennt — Name = Klasse.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorPanelTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `insert fügt am Ende ein`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        panel.insert("abc")
        assertEquals("abc", et.text.toString())
    }

    @Test
    fun `insert respektiert Cursorposition und Selektion`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("abc")
        et.setSelection(1)
        panel.insert("X")
        assertEquals("aXbc", et.text.toString())
        et.setSelection(0, 2)
        panel.insert("Y")
        assertEquals("Ybc", et.text.toString())
    }

    @Test
    fun `delete einzelnes Zeichen`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("abc")
        et.setSelection(3)
        panel.delete(word = false)
        assertEquals("ab", et.text.toString())
        assertEquals(2, et.selectionEnd)
    }

    @Test
    fun `delete Wort löscht bis Wortanfang ohne Extra-Zeichen`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("hello world")
        et.setSelection(11)
        panel.delete(word = true)
        assertEquals("hello ", et.text.toString())
    }

    @Test
    fun `delete Wort überspringt vorangehenden Whitespace`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("hello   world")
        et.setSelection(13)
        panel.delete(word = true)
        assertEquals("hello", et.text.toString())
    }

    @Test
    fun `delete am Stringanfang ist unkritisch`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("abc")
        et.setSelection(0)
        panel.delete(word = false)
        assertEquals("abc", et.text.toString())
    }

    @Test
    fun `Pfeil nach oben sendet ohne Auswahl den gesamten Editorinhalt`() {
        val root = inflateKeyboardRoot(app)
        val sent = mutableListOf<String>()
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()), sent::add)
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("ganzer Text")
        et.setSelection(et.length())
        root.findViewById<View>(R.id.btn_editor_send_up).performClick()
        assertEquals(listOf("ganzer Text"), sent)
    }

    @Test
    fun `Pfeil nach oben sendet nur die markierte Stelle`() {
        val root = inflateKeyboardRoot(app)
        val sent = mutableListOf<String>()
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()), sent::add)
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("vorher markiert nachher")
        et.setSelection(7, 15)
        root.findViewById<View>(R.id.btn_editor_send_up).performClick()
        assertEquals(listOf("markiert"), sent)
    }

    @Test
    fun `Gutter nummeriert logische Zeilen vor dem ersten Layout`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        val gutter = root.findViewById<TextView>(R.id.editor_gutter)
        et.setText("a\nb\nc")
        // Ohne Breite (Robolectric layoutet nicht) zählt die Logik logische Zeilen
        assertEquals("1\n2\n3", gutter.text.toString())
    }

    @Test
    fun `Highlight-Spans werden gesetzt und beim Leeren entfernt`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("# Kommentar")
        assertTrue(et.editableText.getSpans(0, et.length(), android.text.style.ForegroundColorSpan::class.java).isNotEmpty())
        et.setText("")
        assertTrue(et.editableText.getSpans(0, 0, android.text.style.ForegroundColorSpan::class.java).isEmpty())
    }

    @Test
    fun `zu grosse Datei wird nicht geladen - Editor bleibt unveraendert`() {
        // OOM-Schutz (v0.18): ohne Groessen-Gate wuerde die Datei komplett
        // gelesen und in den EditText gesetzt.
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("unveraendert")
        val big = java.io.File(app.cacheDir, "zu_gross.txt")
        big.writeText("x".repeat((EditorTextState.MAX_EDITOR_BYTES + 1).toInt()))
        try {
            panel.openFile(big)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Editor-Inhalt bleibt unangetastet", "unveraendert", et.text.toString())
        } finally {
            big.delete()
        }
    }

    @Test
    fun `kleine Datei wird geladen - Gegenprobe zum Groessen-Gate`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        val small = java.io.File(app.cacheDir, "klein.txt")
        small.writeText("hallo welt")
        try {
            panel.openFile(small)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("hallo welt", et.text.toString())
        } finally {
            small.delete()
        }
    }

    @Test
    fun `clearEditor leert das Eingabefeld synchron` () {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("hallo welt")
        panel.clearEditor()
        assertEquals("", et.text.toString())
    }

    @Test
    fun `openFile erhöht den Zähler offener Dateien` () {
        val root = inflateKeyboardRoot(app)
        val panel = object : EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper())) {
            @Volatile
            var openFilesCounter = 0
                get() = field
            override var openFiles: Int = 0
                set(value) {
                    field = value
                    openFilesCounter = value
                }
        }
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("eins")
        val small = java.io.File(app.cacheDir, "klein.txt")
        small.writeText("zwei")
        try {
            panel.openFile(small)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("zwei", et.text.toString())
            assertEquals(1, panel.openFilesCounter)
        } finally {
            small.delete()
        }
    }

    // ---------- v0.25: Toolbar (Save/Send/Copy/Reload/Clear), Picker, closeAll ----------

    @After
    fun resetSafTestHook() {
        SafAccess.resetForTests()
    }

    private fun toolbarButton(root: View, id: Int): Button {
        val b = root.findViewById<Button>(id)
        assertNotNull("Toolbar-Schaltfläche im Layout", b)
        return b!!
    }

    @Test
    fun `Save ohne Dokument schreibt atomar in die Default-Datei`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("persistiert")
        val target = java.io.File(app.getExternalFilesDir(null) ?: app.filesDir, "keytab_editor.txt")
        try {
            toolbarButton(root, R.id.btn_editor_save).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Inhalt landet in der Default-Datei", "persistiert", target.readText())
        } finally {
            target.delete()
        }
    }

    @Test
    fun `Send-up leitet Auswahl an die App und toasts bei leerem Editor`() {
        val sent = mutableListOf<String>()
        val root = inflateKeyboardRoot(app)
        val et = root.findViewById<EditText>(R.id.editor_input)

        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper())) { sent += it }
        toolbarButton(root, R.id.btn_editor_send_up).performClick()
        assertEquals("leerer Editor → nur Toast, kein Senden", 0, sent.size)

        et.setText("sende mich")
        toolbarButton(root, R.id.btn_editor_send_up).performClick()
        assertEquals(listOf("sende mich"), sent)
    }

    @Test
    fun `Copy packt den Editor-Inhalt ins Clipboard`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)

        toolbarButton(root, R.id.btn_editor_copy).performClick()
        assertEquals("leerer Editor → Hinweis statt Kopie",
            app.getString(R.string.editor_empty_nothing), ShadowToast.getTextOfLatestToast())

        et.setText("clip mich")
        toolbarButton(root, R.id.btn_editor_copy).performClick()
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("clip mich", cm.primaryClip?.getItemAt(0)?.text?.toString())
        assertEquals(app.getString(R.string.editor_copied), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `Reload meldet fehlende Default-Datei Clear leert das Feld`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        et.setText("alter stand")

        toolbarButton(root, R.id.btn_editor_reload).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("fehlende Datei wird als leer geladen und gemeldet",
            app.getString(R.string.editor_file_empty), ShadowToast.getTextOfLatestToast())
        assertEquals("", et.text.toString())

        et.setText("wieder was")
        toolbarButton(root, R.id.btn_editor_clear).performClick()
        assertEquals("", et.text.toString())
    }

    @Test
    fun `Load-Picker ohne SAF faellt ohne Fenster auf den Toast zurueck`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        toolbarButton(root, R.id.btn_editor_load).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("IME ohne Fenstertoken → Dialog nicht zeigbar",
            app.getString(R.string.dialog_unavailable), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `Load-Picker mit SAF-Zweig arbeitet den Baum-Pfad ab`() {
        val root = inflateKeyboardRoot(app)
        EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        try {
            SafAccess.override = true // Testhaken: Tree vorhanden, kein echter Provider nötig
            toolbarButton(root, R.id.btn_editor_load).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("SAF-Picker scheitert am fehlenden Fenster ebenso sanft",
                app.getString(R.string.dialog_unavailable), ShadowToast.getTextOfLatestToast())
        } finally {
            SafAccess.resetForTests()
        }
    }

    @Test
    fun `closeAllFiles resettet Zaehler Editor und Save-Ziel`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        val f = java.io.File(app.cacheDir, "close_test.txt")
        f.writeText("inhalt")
        try {
            panel.openFile(f)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, panel.openFiles)

            panel.closeAllFiles()
            assertEquals("Zaehler zurueck", 0, panel.openFiles)
            assertEquals("Editor geleert", "", et.text.toString())
        } finally {
            f.delete()
        }
    }

    @Test
    fun `openTarget laedt Pfade und verwirft unbedienbare content-URIs sanft`() {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        val f = java.io.File(app.cacheDir, "target_test.txt")
        f.writeText("pfad-ziel")
        try {
            panel.openTarget(f.absolutePath)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("pfad-ziel", et.text.toString())

            et.setText("bleibt")
            panel.openTarget("content://unbekannt.authority/tree/x")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Ohne Provider bleibt der alte Inhalt (Fehler wird gemeldet)",
                "bleibt", et.text.toString())
        } finally {
            f.delete()
        }
    }

    // ---------- Save/Reload/Plakette/Gutter (Branch-Deckung) ----------

    private fun editorFixture(): Triple<View, EditorPanel, EditText> {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor, Handler(Looper.getMainLooper()))
        val et = root.findViewById<EditText>(R.id.editor_input)
        return Triple(root, panel, et)
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `saveCurrent schreibt den Editor-Inhalt in die Default-Datei`() {
        val (_, panel, et) = editorFixture()
        et.setText("persistenz-test")
        panel.saveCurrent()
        idleMain()
        val f = File(app.getExternalFilesDir(null), "keytab_editor.txt")
        assertEquals("Inhalt muss in der Default-Datei landen",
            "persistenz-test", f.readText())
    }

    @Test
    fun `saveCurrent schreibt in die geladene Datei und Toast bestaetigt`() {
        val (_, panel, et) = editorFixture()
        val dir = File(app.filesDir, "epanel-save").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, "notiz.txt")
        f.writeText("alt")
        panel.openFile(f)
        idleMain()
        et.setText("neu")
        panel.saveCurrent()
        idleMain()
        assertEquals("neu", f.readText())
        assertTrue("Speichern muss bestaetigt werden",
            ShadowToast.getTextOfLatestToast().contains("notiz"))
    }

    @Test
    fun `openFile einer nicht existenten Datei leert den Editor und meldet Leeron`() {
        val (_, panel, et) = editorFixture()
        et.setText("alt")
        panel.openFile(File("/gibts/nirgends/x.txt"))
        idleMain()
        // readFile ist defensiv: nicht existente Datei -> "" (kein Crash, kein
        // haengender Inhalt), gemeldet wird der Leer-Zustand, nicht ein Fehler.
        assertEquals("defensiver Leerzustand statt Alttext", "", et.text.toString())
        assertTrue("Leerzustand wird per Toast gemeldet", ShadowToast.shownToastCount() > 0)
    }

    @Test
    fun `reloadCurrent stellt den Datei-Inhalt wieder her`() {
        val (_, panel, et) = editorFixture()
        val dir = File(app.filesDir, "epanel-reload").apply { deleteRecursively(); mkdirs() }
        val f = File(dir, "original.txt")
        f.writeText("original")
        panel.openFile(f)
        idleMain()
        et.setText("veraendert")
        panel.reloadCurrent()
        idleMain()
        assertEquals("original", et.text.toString())
    }

    @Test
    fun `Doppeltes Oeffnen zaehlt nur unterschiedliche Dateien`() {
        val (_, panel, et) = editorFixture()
        val dir = File(app.filesDir, "epanel-count").apply { deleteRecursively(); mkdirs() }
        val f1 = File(dir, "a.txt").apply { writeText("a") }
        val f2 = File(dir, "b.txt").apply { writeText("b") }
        panel.openFile(f1)
        idleMain()
        panel.openFile(f1) // Reload derselben Datei zaehlt nicht
        idleMain()
        assertEquals("Reload zaehlt nicht doppelt", 1, panel.openFiles)
        panel.openFile(f2)
        idleMain()
        assertEquals("zwei unterschiedliche Dateien", 2, panel.openFiles)
        panel.closeAllFiles()
        assertEquals("Alle schliessen resettet den Zaehler", 0, panel.openFiles)
        assertEquals("", et.text.toString())
    }

    @Test
    fun `Gutter nummeriert logische Zeilen auch ohne Feldbreite`() {
        val (root, _, et) = editorFixture()
        et.setText("zeile-a\nzeile-b\nzeile-c")
        idleMain()
        val gutter = root.findViewById<TextView>(R.id.editor_gutter)
        assertTrue("Gutter muss nach mehrzeiligem Text gefuellt sein",
            gutter.text.isNotBlank())
    }
}
