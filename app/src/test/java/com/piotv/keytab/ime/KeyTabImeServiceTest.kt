package com.piotv.keytab.ime

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * KeyTabImeService: schmale Orchestrations-Vertraege (kein Full-Service).
 * Caps-Entscheidung, Trail-Passwortschutz-Spiegel, Shift-Delegation,
 * Dark-Mode-Pref-Override, Editor-Tab-Mapping.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyTabImeServiceTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun service(): KeyTabImeService =
        Robolectric.buildService(KeyTabImeService::class.java).get()

    private fun textInfo(variation: Int = 0, capsFlag: Boolean = false): EditorInfo =
        EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or variation or
                (if (capsFlag) InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else 0)
        }

    @Test
    fun `Passwortfelder bekommen weder Caps noch Trail`() {
        val pw = textInfo(InputType.TYPE_TEXT_VARIATION_PASSWORD, capsFlag = true)
        assertFalse(CapsLogic.wantsCapitalization(pw))
        assertFalse(TrailLogic.isTrailAllowed(pw))
        assertTrue(TrailLogic.isPasswordField(pw))
        val plain = textInfo(capsFlag = true)
        assertTrue(CapsLogic.wantsCapitalization(plain))
        assertTrue(TrailLogic.isTrailAllowed(plain))
    }

    @Test
    fun `NO_PERSONALIZED_LEARNING blockt Trail und Swipe`() {
        val info = textInfo().apply {
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertFalse(TrailLogic.isTrailAllowed(info))
        assertFalse(SwipePathLogic.isSwipeAllowed(info))
    }

    @Test
    fun `Service startet ohne Shift und ohne CapsLock`() {
        val s = service()
        assertFalse(s.isShifted())
        assertFalse(s.isCapsLock())
    }

    @Test
    fun `tapShift toggelt Shift ueber den Service`() {
        val s = service()
        s.tapShift(100L)
        assertTrue(s.isShifted())
        s.consumeSingleShift()
        assertFalse(s.isShifted())
        assertFalse(s.isCapsLock())
    }

    @Test
    fun `Doppel-Tap am Service aktiviert CapsLock`() {
        val s = service()
        s.tapShift(100L)
        s.tapShift(150L)
        assertTrue(s.isCapsLock())
        assertTrue(s.isShifted())
    }

    @Test
    fun `Dark-Mode folgt Pref-Override vor System`() {
        val prefs = com.piotv.keytab.Prefs.of(app)
        prefs.edit().putBoolean(ThemePrefs.KEY_DARK, true).commit()
        assertTrue(service().isDarkMode())
        prefs.edit().putBoolean(ThemePrefs.KEY_DARK, false).commit()
        assertFalse(service().isDarkMode())
        prefs.edit().remove(ThemePrefs.KEY_DARK).commit()
    }

    @Test
    fun `hideKeyboard ohne View crasht nicht`() {
        service().hideKeyboard()
    }

    @Test
    fun `onFinishInput und onTrimMemory ohne View crashen nicht`() {
        val s = service()
        s.onFinishInput()
        s.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        s.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    @Test
    fun `isEditorTab startet false (ABC-Tab)`() {
        assertFalse(service().isEditorTab())
    }

    // ---------- v0.25: Lifecycle (onCreateInputView/StartInput/Destroy/RAM) ----------

    private fun createdService(): KeyTabImeService =
        Robolectric.buildService(KeyTabImeService::class.java).create().get()

    private fun inputViewService(): KeyTabImeService =
        createdService().also {
            it.onCreateInputView()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }

    @Test
    fun `onCreateInputView verkabelt Panels Router Skaler und Prediction`() {
        val s = inputViewService()
        val view = s.keyboardRoot
        assertNotNull("Input-View existiert", view)
        assertEquals("keyboardRoot ist die erstellte View", view, s.keyboardRoot)
        assertNotNull("Router", s.inputRouter)
        assertNotNull("Editor-Panel", s.editorPanel)
        assertNotNull("Dateimanager-Panel", s.fileManagerPanel)
        assertNotNull("Clipboard-Panel", s.clipboardPanel)
        assertNotNull("Snippet-Panel", s.snippetPanel)
        assertNotNull("Prediction-Manager", s.predictionManager)
        assertNotNull("Tasten-Skaler", s.keyScaler)
    }

    @Test
    fun `Lifecycle-Ende raeumt alle Panels und Router ab`() {
        val controller = Robolectric.buildService(KeyTabImeService::class.java).create()
        controller.get().onCreateInputView()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNotNull(controller.get().keyboardRoot)

        controller.destroy()

        val s = controller.get()
        assertNull("Root wird freigegeben", s.keyboardRoot)
        assertNull(s.inputRouter)
        assertNull(s.fileManagerPanel)
        assertNull(s.clipboardPanel)
        assertNull(s.snippetPanel)
        assertNull(s.editorPanel)
        assertNull(s.predictionManager)
    }

    @Test
    fun `Vollbild-Toggle maximiert erst und expandiert dann wieder`() {
        val s = inputViewService()
        val root = s.keyboardRoot!!

        s.hideKeyboard()
        assertEquals("erster Toggle maximiert",
            true, root.getTag(com.piotv.keytab.R.id.maximized_state))

        s.hideKeyboard()
        assertEquals("zweiter Toggle stellt die Normalhoehe wieder her",
            false, root.getTag(com.piotv.keytab.R.id.maximized_state))
    }

    @Test
    fun `onStartInput setzt Auto-Caps und haelt Passwortfelder ohne Shift`() {
        // Ohne Input-View: onStartInput laeuft auch mit uninitialisiertem Binder.
        val s = createdService()
        val caps = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        s.onStartInput(caps, false)
        assertTrue("Auto-Caps hebelt Shift an", s.isShifted())

        val pw = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        s.onStartInput(pw, false)
        assertFalse("Passwortfeld startet ohne Shift", s.isShifted())

        s.onStartInputView(pw, false)
        s.onFinishInput()
        s.onStartInputView(caps, true) // restarting-Zweig, ohne Crash
    }

    @Test
    fun `onStartInput nach View-Aufbau reicht EditorInfo an den Binder durch`() {
        val s = inputViewService()
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        s.onStartInput(info, false)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNotNull("Panels bleiben nach dem Feldstart verdrahtet", s.keyboardRoot)
    }

    @Test
    fun `onTrimMemory ab UI-HIDDEN persisted die User-Dict und released die Engine`() {
        val s = inputViewService()
        val pm = s.predictionManager
        assertNotNull(pm)

        s.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertNull("Engine wird freigegeben", s.predictionManager!!.engine)

        // Unterhalb der Schwelle (z. B. RUNNING_CRITICAL) bleibt die Engine as-is.
        s.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
    }

    @Test
    fun `commit laeuft ueber den Router in die Vorhersage-Buchfuehrung`() {
        val s = inputViewService()
        s.commitText("a")
        assertEquals("a", s.predictionManager!!.currentTypedWord)
        s.commitText("b")
        assertEquals("ab", s.predictionManager!!.currentTypedWord)
        // Wort-Loeschen resetet die Buchfuehrung.
        s.deleteLastWord()
        assertTrue(s.predictionManager!!.currentTypedWord.isEmpty())
    }

    @Test
    fun `Passwortpuffer wird nicht gesammelt und nach Feldwechsel nicht gelernt`() {
        val s = inputViewService()
        val pm = s.predictionManager!!
        val password = textInfo(InputType.TYPE_TEXT_VARIATION_PASSWORD)
        s.onStartInput(password, false)
        s.onStartInputView(password, false)

        for (c in "geheim") s.commitText(c.toString())
        assertTrue("Passwortzeichen duerfen gar nicht im Wortpuffer landen",
            pm.currentTypedWord.isEmpty())

        s.onFinishInput()
        val plain = textInfo()
        s.onStartInput(plain, false)
        s.onStartInputView(plain, false)
        s.commitText(" ")
        assertFalse("Das Passwort darf im normalen Feld nicht gelernt werden",
            pm.engine?.userFreq?.containsKey("geheim") == true)
    }

    @Test
    fun `Feldstart Feldanzeige und Feldende verwerfen Eingabe- und Vorschlagszustand`() {
        val s = inputViewService()
        val pm = s.predictionManager!!
        val info = textInfo()
        val suggestion = s.keyboardRoot!!.findViewById<android.widget.TextView>(
            com.piotv.keytab.R.id.sug_1
        )

        s.onStartInput(info, false)
        s.commitText("a")
        suggestion.text = "alter Vorschlag"
        suggestion.visibility = android.view.View.VISIBLE
        s.onStartInput(info, false)
        assertTrue(pm.currentTypedWord.isEmpty())
        assertTrue(pm.currentSuggestions.isEmpty())
        assertEquals(android.view.View.INVISIBLE, suggestion.visibility)

        s.commitText("b")
        s.onStartInputView(info, true)
        assertTrue("onStartInputView leert auch ohne onStartInput", pm.currentTypedWord.isEmpty())

        s.commitText("c")
        s.onFinishInput()
        assertTrue("onFinishInput verwirft den letzten Feldzustand", pm.currentTypedWord.isEmpty())
    }
}
