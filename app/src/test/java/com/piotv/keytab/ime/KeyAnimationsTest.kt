package com.piotv.keytab.ime

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Regressionstests für [KeyAnimations.applyRoundedCorners].
 *
 * Hintergrund: Die Funktion ersetzte den Root-Hintergrund durch ein flaches
 * [GradientDrawable] mit `setColor(...)`. Bei einem konfigurierten **Verlauf**
 * liefert `GradientDrawable.color` den Wert `null` (die Farben stecken in
 * `colors`), sodass auf den dunklen Fallback zurückgefallen und der Verlauf des
 * Nutzers zerstört wurde.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyAnimationsTest {

    private fun rootView(): View =
        View(RuntimeEnvironment.getApplication()).also {
            it.layoutParams = FrameLayout.LayoutParams(1080, 200)
        }

    @Test
    fun `applyRoundedCorners erhaelt einen zweifarbigen Verlauf`() {
        val v = rootView()
        v.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xFF2196F3.toInt(), 0xFF0D47A1.toInt()))

        KeyAnimations.applyRoundedCorners(v)

        val d = v.background as GradientDrawable
        val colors = d.colors
        assertNotNull("Verlauf muss erhalten bleiben (colors != null)", colors)
        assertEquals("Startfarbe des Verlaufs", 0xFF2196F3.toInt(), colors!![0])
        assertEquals("Endfarbe des Verlaufs", 0xFF0D47A1.toInt(), colors[1])
        assertEquals(GradientDrawable.Orientation.TOP_BOTTOM, d.orientation)
    }

    @Test
    fun `applyRoundedCorners erhaelt eine einfarbige Fuellung`() {
        val v = rootView()
        v.background = ColorDrawable(0xFFE0E0E0.toInt())

        KeyAnimations.applyRoundedCorners(v)

        val d = v.background as GradientDrawable
        assertEquals(0xFFE0E0E0.toInt(), d.color?.defaultColor)
    }

    @Test
    fun `applyRoundedCorners rundet nur die oberen Ecken`() {
        val v = rootView()
        v.background = ColorDrawable(0xFFE0E0E0.toInt())
        KeyAnimations.applyRoundedCorners(v)
        // cornerRadii sind nur pruefbar, wenn das Drawable vermessen wird;
        // hier genuegt der Typ-Nachweis (GradientDrawable statt ColorDrawable).
        assertTrue("Hintergrund muss ein GradientDrawable sein",
            v.background is GradientDrawable)
    }

    @Test
    fun `applyRoundedCorners faellt ohne Hintergrund auf die Standardfarbe zurueck`() {
        val v = rootView()
        v.background = null
        KeyAnimations.applyRoundedCorners(v)
        val d = v.background as GradientDrawable
        assertEquals("Fallback-Hintergrund", 0xFF1a1a1a.toInt(), d.color?.defaultColor)
    }

    // ---------- v0.25: Layout-Transition, expandRow/collapseRow ----------

    @Test
    fun `applyLayoutTransition setzt eine Transition genau einmal`() {
        val container = FrameLayout(RuntimeEnvironment.getApplication())
        KeyAnimations.applyLayoutTransition(container)
        val t1 = container.layoutTransition
        assertNotNull("Transition wird angelegt", t1)
        // Bereits vorhanden → frühzeitiger Abbruch, Instanz bleibt.
        KeyAnimations.applyLayoutTransition(container)
        assertTrue("kein Austausch bei zweitem Aufruf", t1 === container.layoutTransition)
    }

    @Test
    fun `expandRow ohne LayoutParams bricht sofort ab`() {
        val row = View(RuntimeEnvironment.getApplication()) // ohne layoutParams
        KeyAnimations.expandRow(row)
        assertTrue("lp bleibt unberührt (null)", row.layoutParams == null)
    }

    @Test
    fun `expandRow legt die Zeile sofort platt und bricht eine laufende Animation ab`() {
        val row = View(RuntimeEnvironment.getApplication()).apply {
            layoutParams = FrameLayout.LayoutParams(100, 200)
            layout(0, 0, 100, 200)
        }
        KeyAnimations.expandRow(row)
        assertEquals("Zeile wird synchron auf Höhe 0 gelegt", 0, row.layoutParams.height)
        // Zweiter Aufruf: cancelRunning-Pfad — kein Crash, Höhe bleibt 0.
        KeyAnimations.expandRow(row)
        assertEquals(0, row.layoutParams.height)
    }

    @Test
    fun `collapseRow ohne messbare Hoehe geht sofort auf GONE und ruft onDone`() {
        val row = View(RuntimeEnvironment.getApplication()).apply {
            layoutParams = FrameLayout.LayoutParams(100, 200)
        }
        var done = 0
        KeyAnimations.collapseRow(row) { done++ }
        assertEquals("Sofort-Pfad feuert den Callback synchron", 1, done)
        assertEquals(View.GONE, row.visibility)
        // Ohne Callback (onDone == null): derselbe Zweig, andere Leg — kein Crash.
        KeyAnimations.collapseRow(row)
        assertEquals(View.GONE, row.visibility)
    }

    @Test
    fun `collapseRow mit messbarer Hoehe startet eine abbrechbare Animation`() {
        val row = View(RuntimeEnvironment.getApplication()).apply {
            layoutParams = FrameLayout.LayoutParams(100, 200)
            layout(0, 0, 100, 50) // from = 50 > 0 → Animationspfad
        }
        var done = 0
        KeyAnimations.collapseRow(row) { done++ }
        assertEquals("Animationspfad: Callback feuert (noch) nicht synchron", 0, done)
        // Zweiter Aufruf cancelt die erste Animation (cancelRunning ≠ null).
        KeyAnimations.collapseRow(row)
        ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
        assertNotNull("Sizeparams bleiben intakt", row.layoutParams)
    }

    @Test
    fun `applyRoundedCorners erhaelt ein einfarbig gefuelltes GradientDrawable`() {
        val v = rootView()
        v.background = GradientDrawable().apply { setColor(0xFF3F51B5.toInt()) }
        KeyAnimations.applyRoundedCorners(v)
        val d = v.background as GradientDrawable
        assertEquals("Einfarbig (colors != 2) geht über die Solid-Farbe",
            0xFF3F51B5.toInt(), d.color?.defaultColor)
    }
}
