package com.piotv.keytab.ime

import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.Button
import com.piotv.keytab.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * SwipeManager (Android-bound): Prefs, Engine-Set, Passwort-Feld-Unterdrückung.
 * Robolectric für Button/Context.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeManagerTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs.of(ctx)

    @Before
    fun clear() { prefs.edit().clear().commit() }

    private fun button(letter: Char): Button = Button(ctx).apply {
        text = letter.toString()
        tag = "letter"
        measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
        layout(0, 0, 100, 100)
    }

    private fun manager(letters: String = "abc"): SwipeManager {
        val map = linkedMapOf<Button, Char>()
        for (c in letters) map[button(c)] = c
        return SwipeManager(prefs, map)
    }

    @Test
    fun `swipeEnabled ist default false`() {
        prefs.edit().clear().apply()
        assertFalse(manager().swipeEnabled())
    }

    @Test
    fun `swipeEnabled true wenn Pref gesetzt`() {
        prefs.edit().putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, true).apply()
        assertTrue(manager().swipeEnabled())
    }

    @Test
    fun `setEngine macht Engine fuer Scorer verfuegbar`() {
        val m = manager("abc")
        assertEquals(null, m.engine)
        val e = SuggestionEngine(listOf("haus" to 1000))
        m.setEngine(e)
        assertEquals(e, m.engine)
    }

    @Test
    fun `onSwipeRelease ohne Samples liefert leere Liste`() {
        prefs.edit().putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, true).apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        m.clearSwipeSamples()
        assertTrue(m.onSwipeRelease().isEmpty())
    }

    @Test
    fun `startSwipe ohne Swipe-Pref sammelt keine Samples`() {
        prefs.edit().clear().apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        assertFalse(m.hasSamples())
    }

    @Test
    fun `hasSamples ist false nach clearSwipeSamples`() {
        prefs.edit().putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, true).apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        m.clearSwipeSamples()
        assertFalse(m.hasSamples())
    }

    // ---------- Seeding / hasSwiped (Tap vs. Swipe) ----------

    @Test
    fun `seedFirstKey legt genau ein Sample an und zaehlt nicht als Swipe`() {
        prefs.edit().putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, true).apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        m.seedFirstKey('a', 10f, 10f)
        assertTrue("Seeding muss ein Sample anlegen (Ziel-Anzeige ab Taste 1)", m.hasSamples())
        assertFalse("ein reiner Tap (nur Seeding) ist kein Swipe", m.hasSwiped())
        m.seedFirstKey('a', 10f, 10f)
        assertFalse("doppeltes Seeding darf kein zweites Sample anlegen", m.hasSwiped())
    }

    @Test
    fun `seedFirstKey ohne Swipe-Pref legt kein Sample an`() {
        prefs.edit().clear().apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        m.seedFirstKey('a', 10f, 10f)
        assertFalse(m.hasSamples())
        assertFalse(m.hasSwiped())
    }

    @Test
    fun `hasSwiped ist false bei nur einem Sample`() {
        prefs.edit().putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, true).apply()
        val m = manager("abc")
        m.startSwipe(10f, 10f)
        m.seedFirstKey('a', 10f, 10f)
        assertTrue(m.hasSamples())
        assertFalse(m.hasSwiped())
    }

    // ---------- v0.25: Feldwechsel, Guards des Move/Release-Pfads, Auto-Commit ----------

    private fun enableSwipe() {
        prefs.edit().putBoolean(Prefs.KEY_SWIPE, true).commit()
    }

    private fun passwordInfo(): EditorInfo = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    @Test
    fun `swipeAllowedInField kombiniert Pref und Feldregel`() {
        prefs.edit().clear().commit()
        val m = manager("a")
        assertFalse("Pref aus → nie erlaubt", m.swipeAllowedInField())

        enableSwipe()
        assertTrue("Normales Feld mit Pref: erlaubt", m.swipeAllowedInField())

        m.editorInfo = passwordInfo()
        assertFalse("Passwortfeld bleibt ausgeschlossen (N17)", m.swipeAllowedInField())
    }

    @Test
    fun `setEditorInfo wechselt nur bei geaendertem Feld`() {
        val m = manager("a")
        val first = EditorInfo().apply { inputType = 7; imeOptions = 0 }
        m.editorInfo = first
        assertEquals(7, m.editorInfo?.inputType)

        // identische Info: keine Neuvermessung; null-Uebergaenge ebenfalls symmetrisch.
        m.editorInfo = first
        m.editorInfo = null
        assertNull(m.editorInfo)
        m.editorInfo = null

        val second = EditorInfo().apply { inputType = 9 }
        m.editorInfo = second
        assertEquals("Feldwechsel wird uebernommen", 9, m.editorInfo?.inputType)
    }

    @Test
    fun `startSwipe und Seeding unterdruecken im Passwortfeld`() {
        enableSwipe()
        val m = manager("a").apply { editorInfo = passwordInfo() }
        m.startSwipe(10f, 10f)
        assertFalse("Passwortfeld sammelt keine Samples", m.hasSamples())
        m.seedFirstKey('a', 10f, 10f)
        assertFalse(m.hasSamples())
        assertFalse(m.hasSwiped())
    }

    @Test
    fun `onSwipeMove waecht Start Distanz Tastentreffer und Tastenwechsel`() {
        enableSwipe()
        val m = manager("a") // ein Button, Zentrum (50,50) in Robolectric

        // Ohne startSwipe gibt es keinen Startpunkt → null, kein Sample.
        assertNull(m.onSwipeMove(50f, 50f))
        assertFalse(m.hasSamples())

        m.startSwipe(10f, 10f)
        // Unter der Mindeststrecke (SWIPE_THRESHOLD_DP = 12 × density 1): kein Sample.
        assertNull("unter der Mindeststrecke kein Zugangs-Sample", m.onSwipeMove(11f, 11f))
        assertFalse(m.hasSamples())

        // Deutlich ueber der Strecke, aber ausserhalb jeder Taste: null statt Buchstabe.
        assertNull("ausserhalb aller Tasten kein Treffer", m.onSwipeMove(1000f, 1000f))
        assertFalse(m.hasSwiped())

        // Seed + Bewegung auf dieselbe Taste: gleiches lastKeyCenter → kein neues Sample.
        m.seedFirstKey('a', 10f, 10f)
        assertTrue(m.hasSamples())
        assertNull("gleiche Taste zaehlt nicht als Tastenwechsel", m.onSwipeMove(50f, 50f))
        assertFalse("ein reiner Tap bleibt ein Tap", m.hasSwiped())
    }

    @Test
    fun `onSwipeRelease bleibt ohne Pref und ohne Samples leer`() {
        enableSwipe()
        val m = manager("a")
        m.startSwipe(10f, 10f)
        assertTrue(m.onSwipeRelease().isEmpty())

        m.startSwipe(10f, 10f)
        m.seedFirstKey('a', 10f, 10f)
        prefs.edit().putBoolean(Prefs.KEY_SWIPE, false).commit()
        assertTrue("ohne Swipe-Pref keine Kandidaten", m.onSwipeRelease().isEmpty())
    }

    @Test
    fun `autoCommitCandidate entscheidet nach Schwelle und Abstand`() {
        val m = manager("a")
        assertNull("keine Kandidaten → kein Auto-Commit", m.autoCommitCandidate(emptyList()))

        assertNull("Fallback-Score unter der Schwelle wird nicht committet",
            m.autoCommitCandidate(listOf(SwipeScorer.Candidate("route", 0.01))))

        assertEquals("eindeutiger starker Treffer wird committet",
            "haus", m.autoCommitCandidate(listOf(SwipeScorer.Candidate("haus", 10.0))))

        assertNull("knapper Vorsprung bleibt der Leiste ueberlassen",
            m.autoCommitCandidate(listOf(
                SwipeScorer.Candidate("haus", 10.0),
                SwipeScorer.Candidate("hans", 9.0))))

        assertEquals("klarer Vorsprung committet den besten Kandidaten",
            "haus", m.autoCommitCandidate(listOf(
                SwipeScorer.Candidate("haus", 10.0),
                SwipeScorer.Candidate("hans", 5.0))))
    }
}
