package com.piotv.keytab

import androidx.appcompat.app.AppCompatDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * ThemeSettingsActivity (v0.25): Start der Theme-Einstellungs-Seite und die
 * Dark/Light-Weitergabe an den AppCompat-Night-Mode. Die Seiten-Sektionen
 * (Background/Top/Gradient/Color/Trail/Preview) entstehen im onCreate —
 * insgesamt deckt der Start ihre Konstruktoren mit ab.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeSettingsActivityTest {

    private fun start(): ThemeSettingsActivity =
        Robolectric.buildActivity(ThemeSettingsActivity::class.java).setup().get()

    private fun prefs() = com.piotv.keytab.Prefs.of(
        RuntimeEnvironment.getApplication())

    @Test
    fun `Start ohne Override folgt dem System-Theme und baut alle Sektionen`() {
        prefs().edit().remove(com.piotv.keytab.ime.ThemePrefs.KEY_DARK).commit()
        val activity = start()
        assertNotNull("Content-View ist gesetzt", activity.findViewById(android.R.id.content))
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.getDefaultNightMode())
    }

    @Test
    fun `Dark-Override schaltet den Night-Mode an`() {
        prefs().edit().putBoolean(com.piotv.keytab.ime.ThemePrefs.KEY_DARK, true).commit()
        start()
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.getDefaultNightMode())
    }

    @Test
    fun `Light-Override schaltet den Night-Mode aus`() {
        prefs().edit().putBoolean(com.piotv.keytab.ime.ThemePrefs.KEY_DARK, false).commit()
        start()
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.getDefaultNightMode())
    }
}
