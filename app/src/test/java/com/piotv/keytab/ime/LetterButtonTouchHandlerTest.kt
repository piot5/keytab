package com.piotv.keytab.ime

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * LetterButtonTouchHandler (v0.25): direkte Prüfung der Touch-Zweige — Tap,
 * leerer Hauptbuchstabe (G5), CANCEL-Aufräum, unbekannte Aktionen,
 * Long-Press (Drag-Popup-Pfad und Auto-Select im Swipe-Modus).
 * Fake-Hosts wie in KeyboardBinderTest; Touch läuft über dispatchTouchEvent,
 * der Long-Press-Timer über runUiThreadTasksIncludingDelayedTasks().
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LetterButtonTouchHandlerTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private class FakeHost(val ctx: Context) : KeyboardInputHost {
        val commits = mutableListOf<String>()
        val letters = mutableMapOf<Button, Char>()
        override val context: Context get() = ctx
        override fun hideKeyboard() = Unit
        override val letterPopup: LetterPopup =
            LetterPopup(Robolectric.buildService(KeyTabImeService::class.java).get())
        override val longPressHandler = android.os.Handler(Looper.getMainLooper())
        var router: InputRouter? = null
        override val inputRouter get() = router
        var pm: WordPredictionManager? = null
        override val predictionManager get() = pm
        override val baseLetters get() = letters
        var root: View? = null
        override val keyboardRoot get() = root
        var haptics = 0
        override fun haptic() { haptics++ }
        override fun commitText(text: String) { commits += text }
        override fun deleteLastWord() = Unit
        override fun openSettings() = Unit
        override fun isShifted() = false
        override fun isCapsLock() = false
        override fun consumeSingleShift() = Unit
        override fun tapShift(now: Long) = ShiftController.ShiftState(false, false)
        override fun applyLetterCase(root: View?) = Unit
        override fun updateShiftVisual(root: View?) = Unit
        override val letterExtras: Map<Char, List<String>> = emptyMap()
    }

    private class FakeSuggHost(val ctx: Context) : SuggestionHost {
        override val context: Context get() = ctx
        override fun hideKeyboard() = Unit
        override val predictionManager: WordPredictionManager? = null
        override val keyScaler: DynamicKeyScaler? = null
        override val baseLetters = mutableMapOf<Button, Char>()
        override val keyboardRoot: View? = null
        override fun isDarkMode() = false
        override fun haptic() = Unit
        override fun isShifted() = false
        override fun isCapsLock() = false
        override fun isEditorTab() = false
        override fun consumeSingleShift() = Unit
    }

    private lateinit var host: FakeHost
    private lateinit var btn: Button
    private var taps = 0
    private var autoSelects = 0
    private var extras = 0
    private var traces = 0
    private var tapLetter = "a"

    private fun prefs() = app.getSharedPreferences(
        com.piotv.keytab.Prefs.FILE, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        prefs().edit().clear().commit()
        host = FakeHost(app)
        btn = Button(app).apply {
            tag = "letter"
            measure(android.view.View.MeasureSpec.UNSPECIFIED,
                android.view.View.MeasureSpec.UNSPECIFIED)
            layout(0, 0, 100, 100)
        }
        host.letters[btn] = 'a'
    }

    /** Handler mit Recording-Handlers bauen und an [btn] hängen. */
    private fun attachHandler(swipeManager: SwipeManager?) {
        prefs().edit()
            .putBoolean(com.piotv.keytab.Prefs.KEY_SWIPE, swipeManager != null)
            .putBoolean(ThemePrefs.KEY_TRAIL, true)
            .commit()
        LetterButtonTouchHandler(
            host, 400L,
            SuggestionController(FakeSuggHost(app)),
            TrailManager(prefs(), emptyMap()),
            swipeManager,
            LetterButtonTouchHandler.Handlers(
                onTapLetter = { taps++; tapLetter },
                onAutoSelectExtra = { autoSelects++ },
                onShowLetterExtras = { extras++ },
                onTraceTrail = { traces++ }
            )
        ).attach(btn)
    }

    private fun touch(action: Int): Boolean {
        val e = MotionEvent.obtain(0, 0, action, 10f, 10f, 0)
        val r = btn.dispatchTouchEvent(e)
        e.recycle()
        shadowOf(Looper.getMainLooper()).idle()
        return r
    }

    @Test
    fun `Tap committet den Hauptbuchstaben und markiert den Trail`() {
        attachHandler(null)
        assertTrue(touch(MotionEvent.ACTION_DOWN))
        assertTrue(touch(MotionEvent.ACTION_UP))

        assertEquals(listOf("a"), host.commits)
        assertEquals("Trail-Markierung nach dem Tap", 1, traces)
        assertEquals(1, taps)
    }

    @Test
    fun `Leerer Hauptbuchstabe committet nichts (G5-Defense)`() {
        tapLetter = ""
        attachHandler(null)
        touch(MotionEvent.ACTION_DOWN)
        assertTrue(touch(MotionEvent.ACTION_UP))

        assertTrue("kein Commit, kein Crash, kein Trail",
            host.commits.isEmpty() && traces == 0)
    }

    @Test
    fun `ACTION_CANCEL raeumt ohne Commit ab`() {
        attachHandler(null)
        touch(MotionEvent.ACTION_DOWN)
        assertTrue(touch(MotionEvent.ACTION_CANCEL))
        assertTrue(host.commits.isEmpty())
        assertFalse(btn.isPressed)
        // Noch ein CANCEL ohne vorheriges DOWN: null-safe Aufräumwege.
        assertTrue(touch(MotionEvent.ACTION_CANCEL))
    }

    @Test
    fun `Unbekannte Aktionen loesen weder Commit noch Trail aus`() {
        attachHandler(null)
        // ACTION_HOVER_MOVE ist kein Touch-Vertrag: der Controller-Zweig laeuft
        // (else), darf aber keinerlei Seiteneffekte anstossen.
        touch(MotionEvent.ACTION_HOVER_MOVE)
        assertTrue("kein Commit und keine Trail-Markierung",
            host.commits.isEmpty() && traces == 0 && extras == 0 && autoSelects == 0)
    }

    @Test
    fun `Long-Press ohne Swipe oeffnet Drag-Popup-Callback statt zu committen`() {
        attachHandler(null)
        touch(MotionEvent.ACTION_DOWN)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals("Popup-Pfad feuert onShowLetterExtras", 1, extras)
        assertEquals(0, autoSelects)

        // MOVE nach ausgeloestem Long-Press: Popup-Highlight-Pfad (kein Commit).
        assertTrue(touch(MotionEvent.ACTION_MOVE))
        touch(MotionEvent.ACTION_UP)
        assertTrue("Drag-Auswahl ohne markierte Zelle committet nichts",
            host.commits.isEmpty())
    }

    @Test
    fun `Long-Press im Swipe-Modus auto-selektiert das erste Extra`() {
        val map = linkedMapOf<Button, Char>()
        map[btn] = 'a'
        val swipeManager = SwipeManager(prefs(), map)
        attachHandler(swipeManager)
        touch(MotionEvent.ACTION_DOWN)
        assertTrue("Seeding legt das erste Routen-Sample an", swipeManager.hasSamples())
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertEquals("Swipe-Modus: Auto-Select statt Popup", 1, autoSelects)
        assertEquals(0, extras)
        assertFalse("Auto-Select raeumt die Samples ab", swipeManager.hasSamples())
        touch(MotionEvent.ACTION_UP)
        assertTrue("Auto-Selected-Release committet nicht doppelt", host.commits.isEmpty())
    }

    /** Touch-Event mit eigenen Koordinaten (fuer Swipe-Bewegungen ueber Tasten hinweg). */
    private fun touchAt(action: Int, x: Float, y: Float): Boolean {
        val e = MotionEvent.obtain(0, 0, action, x, y, 0)
        val r = btn.dispatchTouchEvent(e)
        e.recycle()
        shadowOf(Looper.getMainLooper()).idle()
        return r
    }

    @Test
    fun `Swipe ueber eine zweite Taste aktiviert den Swipe-Release-Pfad`() {
        // Robolectric liefert getLocationInWindow fuer nicht angehaengte Views
        // konstant (0,0) — die Zentren lauten deshalb loc(0,0) + Breite/2:
        // A=(50,50) bei 100px Breite, B=(100,50) bei 200px Breite.
        btn.layout(0, 0, 100, 100)
        val btn2 = Button(app).apply { layout(0, 0, 200, 100) }
        val map = linkedMapOf<Button, Char>()
        map[btn] = 'a'
        map[btn2] = 'b'
        val swipeManager = SwipeManager(prefs(), map)
        attachHandler(swipeManager)

        touchAt(MotionEvent.ACTION_DOWN, 10f, 10f)         // Seed: 'a' @ (10,10)
        touchAt(MotionEvent.ACTION_MOVE, 100f, 50f)        // exakt B-Zentrum -> 'b'
        assertTrue("echter Tastenwechsel muss ein zweites Sample anlegen",
            swipeManager.hasSwiped())
        touchAt(MotionEvent.ACTION_UP, 100f, 50f)

        // Route "ab" ohne Engine -> Route selbst als Kandidat (Score minimal)
        // -> KEIN Auto-Commit, Kandidaten-Leiste (Fake-Host ohne Root: Return),
        // und KEIN Tap-Fallback: kein Buchstabe doppelt.
        assertEquals("kein Tap-Fallback bei Swipe-Kandidaten", 0, taps)
        assertTrue("kein Commit im Kandidaten-Pfad", host.commits.isEmpty())
        assertEquals("kein Auto-Select waehrend des Wischens", 0, autoSelects)
    }

    @Test
    fun `Bewegung innerhalb derselben Taste bleibt ein Tap`() {
        btn.layout(0, 0, 100, 100)
        val map = linkedMapOf<Button, Char>()
        map[btn] = 'a'
        val swipeManager = SwipeManager(prefs(), map)
        attachHandler(swipeManager)

        touchAt(MotionEvent.ACTION_DOWN, 10f, 10f)
        // 56px Bewegung (> Schwellwert) landet aber auf A selbst -> kein
        // Tastenwechsel -> hasSwiped()==false -> UP bleibt beim Tap.
        touchAt(MotionEvent.ACTION_MOVE, 50f, 45f)
        assertFalse("gleiche Taste ist kein Swipe", swipeManager.hasSwiped())
        touchAt(MotionEvent.ACTION_UP, 50f, 45f)

        assertEquals("Tap wird normal committet", listOf("a"), host.commits)
        assertEquals(1, taps)
        assertTrue("Samples sind nach dem UP aufgeraeumt", !swipeManager.hasSamples())
    }

    @Test
    fun `CANCEL im Swipe-Modus raeumt Samples und deaktiviert Swipe`() {
        btn.layout(0, 0, 100, 100)
        val map = linkedMapOf<Button, Char>()
        map[btn] = 'a'
        val swipeManager = SwipeManager(prefs(), map)
        attachHandler(swipeManager)
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_CANCEL)
        assertTrue("CANCEL muss die Samples verwerfen", !swipeManager.hasSamples())
        // Nach CANCEL ist die Geste beendet: kein Commit, kein Tap-Zaehler.
        assertTrue("kein Commit nach CANCEL", host.commits.isEmpty())
        assertEquals(0, taps)
    }
}
