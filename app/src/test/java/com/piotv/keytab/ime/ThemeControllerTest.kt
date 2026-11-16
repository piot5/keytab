package com.piotv.keytab.ime

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.widget.Button
import com.piotv.keytab.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * ThemeController (v0.25): Mond/Sonne-Taste. Tippen = Dark/Light-Toggle,
 * Long-Press = Theme-Einstellungen. Robolectric: Touch-Events per
 * dispatchTouchEvent, der verzögerte Long-Press über
 * runUiThreadTasksIncludingDelayedTasks().
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeControllerTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private class FakeThemeHost(val ctx: Context) : ThemeHost {
        var rebuilds = 0
        val setViews = mutableListOf<android.view.View>()
        var haptics = 0
        override val context: Context get() = ctx
        override fun hideKeyboard() = Unit
        /** Spiegelt den zentralen Pref — wie der echte Service-Host. */
        override fun isDarkMode(): Boolean =
            Prefs.of(ctx).getBoolean(ThemePrefs.KEY_DARK, false)
        override fun rebuildInputView(): android.view.View {
            rebuilds++
            return inflateKeyboardRoot(ctx)
        }
        override fun setInputView(view: android.view.View) { setViews += view }
        override val keyboardRoot: android.view.View? = null
        override val longPressHandler = android.os.Handler(Looper.getMainLooper())
        override val letterPopup: LetterPopup =
            LetterPopup(Robolectric.buildService(KeyTabImeService::class.java).get())
        override fun haptic() { haptics++ }
    }

    private lateinit var host: FakeThemeHost
    private lateinit var controller: ThemeController
    private lateinit var btn: Button

    private fun darkPref(): Boolean =
        Prefs.of(app).getBoolean(ThemePrefs.KEY_DARK, false)

    @Before fun setUp() {
        Prefs.of(app).edit().remove(ThemePrefs.KEY_DARK).commit()
        host = FakeThemeHost(app)
        controller = ThemeController(host)
        btn = Button(app)
        controller.setupButton(btn)
    }

    @After fun tearDown() {
        Prefs.of(app).edit().remove(ThemePrefs.KEY_DARK).commit()
    }

    private fun touch(action: Int): Boolean {
        val e = MotionEvent.obtain(0, 0, action, 10f, 10f, 0)
        val r = btn.dispatchTouchEvent(e)
        e.recycle()
        return r
    }

    @Test
    fun `Tap toggelt Dark-Mode baut View neu auf und wechselt das Icon`() {
        assertFalse(darkPref())
        assertTrue(touch(MotionEvent.ACTION_DOWN))
        assertTrue(touch(MotionEvent.ACTION_UP))

        assertTrue("Toggle schreibt den Pref um", darkPref())
        assertEquals("Input-View wird genau einmal neu aufgebaut", 1, host.rebuilds)
        assertEquals(1, host.setViews.size)
        assertTrue("Icon wandert auf den NEUEN Zustand (Dark = Mond)",
            host.setViews.single()
                .findViewById<Button>(com.piotv.keytab.R.id.key_theme)?.text
                == ThemeController.MOON_SYMBOL)
        assertTrue(host.haptics >= 1)
    }

    @Test
    fun `Long-Press oeffnet Theme-Einstellungen ohne Toggle`() {
        touch(MotionEvent.ACTION_DOWN)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        touch(MotionEvent.ACTION_UP)

        assertFalse("Long-Press darf den Dark-Mode-Pref nicht umschalten", darkPref())
        assertEquals(0, host.rebuilds)
        assertTrue("Haptik feuert beim Long-Press", host.haptics >= 1)
    }

    @Test
    fun `ACTION_CANCEL bricht den Long-Press ohne Toggle ab`() {
        touch(MotionEvent.ACTION_DOWN)
        touch(MotionEvent.ACTION_CANCEL)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertFalse(darkPref())
        assertEquals(0, host.rebuilds)
        assertFalse("Press-Zustand wird freigegeben", btn.isPressed)
    }

    @Test
    fun `Unbekannte Aktionen haben keine Nebenwirkungen`() {
        // RETURN-Vertraeger ist hier nicht eindeutig (Button.onTouchEvent kann
        // true liefern) — entscheidend ist, dass kein Toggle/Rebuild passiert.
        touch(MotionEvent.ACTION_MOVE)
        assertFalse("MOVE schaltet den Dark-Mode nicht um", darkPref())
        assertEquals(0, host.rebuilds)
        assertTrue(host.setViews.isEmpty())
    }

    @Test
    fun `updateIcon spiegelt Dark- und Light-Modus und toleriert null`() {
        val root = inflateKeyboardRoot(app)
        val themeBtn = root.findViewById<Button>(com.piotv.keytab.R.id.key_theme)

        Prefs.of(app).edit().putBoolean(ThemePrefs.KEY_DARK, true).commit()
        controller.updateIcon(root)
        assertEquals(ThemeController.MOON_SYMBOL, themeBtn?.text.toString())

        Prefs.of(app).edit().putBoolean(ThemePrefs.KEY_DARK, false).commit()
        controller.updateIcon(root)
        assertEquals(ThemeController.SUN_SYMBOL, themeBtn?.text.toString())

        // Kein Root (vor erstem Aufbau / nach Release): kein Crash.
        controller.updateIcon(null)
        assertTrue(themeBtn != null)
    }
}
