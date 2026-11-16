package com.piotv.keytab.ime

import android.widget.Button
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * SwipeKeyGeometry (v0.25): Koordinaten-Helfer der Swipe-Eingabe.
 * Robolectric liefert für nicht angehängte Buttons getLocationInWindow = {0,0}
 * und density = 1.0 — genau die Bedingungen, unter denen die reine
 * Geometrie deterministisch prüfbar ist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SwipeKeyGeometryTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun button(letter: Char): Button = Button(ctx).apply {
        text = letter.toString()
        tag = "letter"
        measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
        layout(0, 0, 100, 100)
    }

    @Test
    fun `centersFor berechnet Fenster-Zentren und setzt Kleinbuchstaben`() {
        val map = linkedMapOf(button('A') to 'A', button('b') to 'b')
        val centers = SwipeKeyGeometry.centersFor(map)
        assertEquals(2, centers.size)
        // getLocationInWindow = {0,0} → Zentrum = Breite/2 bzw. Höhe/2.
        assertEquals(50f, centers[0].x, 0.001f)
        assertEquals(50f, centers[0].y, 0.001f)
        assertTrue("Buchstaben werden lowercase geführt",
            centers.all { it.letter.isLowerCase() })
    }

    @Test
    fun `charAt liefert Buchstabe im Zentrum und null ausserhalb`() {
        val map = linkedMapOf(button('a') to 'a')
        assertEquals('a', SwipeKeyGeometry.charAt(50f, 50f, map))
        assertNull("zwischen/ausserhalb der Tasten liegt kein Buchstabe",
            SwipeKeyGeometry.charAt(1000f, 1000f, map))
    }

    @Test
    fun `baseDip faellt ohne Button auf 1f zurueck`() {
        assertEquals("leere Map → Fallback-Density 1f",
            1f, SwipeKeyGeometry.baseDip(emptyMap()), 0.001f)
        assertEquals("Button-Context liefert reale Density (Robolectric: 1f)",
            1f, SwipeKeyGeometry.baseDip(linkedMapOf(button('a') to 'a')), 0.001f)
    }

    @Test
    fun `minSwipeDistPx ist Schwelle in dp × Density`() {
        // Density 1f (Robolectric) in beiden Betriebsarten — entscheidend sind
        // die Codepfade: Fallback-Dip ohne Button, echte Density mit Button.
        val expected = SwipePathLogic.SWIPE_THRESHOLD_DP * 1f
        assertEquals(expected, SwipeKeyGeometry.minSwipeDistPx(emptyMap()), 0.001f)
        assertEquals(expected,
            SwipeKeyGeometry.minSwipeDistPx(linkedMapOf(button('a') to 'a')), 0.001f)
    }
}
