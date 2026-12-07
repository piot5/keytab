package com.piotv.keytab.ime

import android.content.Context
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import com.piotv.keytab.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * KeyboardViewFactory (v0.25): vollständiger View-Aufbau über die schmale
 * [KeyboardViewFactory.Deps]-Schnittstelle — der Service bleibt draußen.
 * Deckt Themed-Context, Config-Defaults (fehlende Datei), Theme-Applikation,
 * Panel-Instanzen, Router und Clipping-Abschaltung ab.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeyboardViewFactoryTest {

    private val app: Context get() = RuntimeEnvironment.getApplication()

    private class FakeDeps(val ctx: Context) : KeyboardViewFactory.Deps {
        var dark = false
        val commits = mutableListOf<String>()
        val appCommits = mutableListOf<String>()
        val keys = mutableListOf<Int>()
        var selects = 0
        var connection: android.view.inputmethod.InputConnection? = null
        var persAllowed = true
        override val imeContext: Context get() = ctx
        override fun isDarkMode() = dark
        override fun configFile(): java.io.File =
            java.io.File(ctx.cacheDir, "fehlt_keytab_config.txt")
        override fun commitText(text: String) { commits += text }
        override fun commitToApp(text: String) { appCommits += text }
        var hideKeyboardCalls = 0
        override fun hideKeyboard() { hideKeyboardCalls++ }
        var inputShown = false
        override val isInputViewShown: Boolean get() = inputShown
        override fun isPersonalizedProcessingAllowed() = persAllowed
        override fun currentInputConnection() = connection
        override fun sendKeyEvents(keyCode: Int) { keys += keyCode }
        override fun selectEditor() { selects++ }
        override val ioExecutor: java.util.concurrent.Executor =
            java.util.concurrent.Executor { it.run() }
        override val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
        override val coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined)
        override val suggestionViews: Array<TextView?> = arrayOfNulls(3)
        override val baseLetters: MutableMap<Button, Char> = mutableMapOf()
    }

    @Before
    fun wipePrefs() {
        com.piotv.keytab.Prefs.of(app).edit().clear().commit()
    }

    @Test
    fun `create baut das komplette Keyboard im Light-Modus auf`() {
        val result = KeyboardViewFactory(FakeDeps(app)).create()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        assertNotNull(result.root)
        assertEquals("Light-Modus zeigt die Sonne",
            ThemeController.SUN_SYMBOL,
            result.root.findViewById<Button>(R.id.key_theme)?.text.toString())
        assertEquals(InputKind.APP, result.router.kind)
        assertNotNull(result.fileManagerPanel)
        assertNotNull(result.editorPanel)
        assertNotNull(result.clipboardPanel)
        assertNotNull(result.snippetPanel)
        assertNotNull(result.predictionManager)
        assertNotNull(result.keyScaler)
        assertNotNull(result.language)
        assertNotNull("Config-Defaults landen im Scale-Logic", KeyScaleLogic.params)
        assertTrue("Rounded-Corners wrappen den Root-Hintergrund",
            result.root.background is android.graphics.drawable.GradientDrawable)
        val panel = result.root.findViewById<ViewGroup>(R.id.kb_panel)
        assertNotNull("kb_panel existiert", panel)
        assertNotNull("Panel-Container traegt die Layout-Transition", panel.layoutTransition)
        val rootGroup = result.root as? ViewGroup
        assertTrue("Clipping am Root abgeschaltet (Skalierung ueber das Raster)",
            rootGroup?.clipChildren == false && rootGroup?.clipToPadding == false)
    }

    @Test
    fun `create im Dark-Modus zeigt den Mond`() {
        val deps = FakeDeps(app).apply { dark = true }
        val result = KeyboardViewFactory(deps).create()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(ThemeController.MOON_SYMBOL,
            result.root.findViewById<Button>(R.id.key_theme)?.text.toString())
        assertTrue(deps.isDarkMode())
    }

    @Test
    fun `Clipboard Auto-Capture ist in sensiblem Feld gesperrt und danach wieder erlaubt`() {
        java.io.File(app.filesDir, "clipboard_history.txt").delete()
        val cm = app.getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText("test", "normaler Clip"))
        val deps = FakeDeps(app).apply {
            inputShown = true
            persAllowed = false
        }
        val result = KeyboardViewFactory(deps).create()

        result.clipboardPanel.onSelected()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue("Passwort-/No-Learning-Feld liest die Zwischenablage nicht ein",
            result.clipboardPanel.entries().isEmpty())

        deps.persAllowed = true
        result.clipboardPanel.onSelected()
        assertEquals("Normales Feld behaelt die Clipboard-Funktion",
            listOf("normaler Clip"), result.clipboardPanel.entries())
    }
}
