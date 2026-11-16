package com.piotv.keytab.ime

import android.view.inputmethod.InputConnection
import android.widget.EditText
import com.piotv.keytab.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * InputTargets (v0.25): AppInputTarget (InputConnection per Aufzeichnungs-Proxy,
 * Muster aus TextCommitControllerTest) und EditorInputTarget (echter EditorPanel,
 * Fixture wie EditorPanelTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InputTargetsTest {

    private val app get() = RuntimeEnvironment.getApplication()

    private class FakeIcLog {
        val ops = mutableListOf<String>()
        var beforeCursor: CharSequence? = null
    }

    private fun fakeConnection(log: FakeIcLog): InputConnection =
        Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, m, a ->
            when (m.name) {
                "commitText" -> { log.ops += "commit:${a?.get(0)}"; true }
                "deleteSurroundingText" -> { log.ops += "del:${a?.get(0)}"; true }
                "getTextBeforeCursor" -> { log.ops += "before:${a?.get(0)}"; log.beforeCursor }
                else -> when (m.returnType.name) {
                    "boolean" -> false
                    "int" -> 0
                    "long" -> 0L
                    else -> null
                }
            }
        } as InputConnection

    @Test
    fun `AppInputTarget insert committet und verschluckt fehlende Connection`() {
        val log = FakeIcLog()
        AppInputTarget({ fakeConnection(log) }, {}).insert("abc")
        assertEquals(listOf("commit:abc"), log.ops)
        // connection() == null → runCatching lässt den Aufruf geräuschlos entfallen.
        AppInputTarget({ null }, {}).insert("x")
        assertTrue(log.ops == listOf("commit:abc"))
    }

    @Test
    fun `AppInputTarget deleteBefore nur bei positiver Zahl`() {
        val log = FakeIcLog()
        val target = AppInputTarget({ fakeConnection(log) }, {})
        target.deleteBefore(3)
        target.deleteBefore(0)
        target.deleteBefore(-1)
        assertEquals("nur count > 0 erreicht die Connection", listOf("del:3"), log.ops)
    }

    @Test
    fun `AppInputTarget deleteBeforeKeys schneidet negative Zaehler ab`() {
        val keys = mutableListOf<Int>()
        val target = AppInputTarget({ null }, { keys += it })
        target.deleteBeforeKeys(2)
        target.deleteBeforeKeys(-5)
        assertEquals(listOf(
            android.view.KeyEvent.KEYCODE_DEL, android.view.KeyEvent.KEYCODE_DEL), keys)
    }

    @Test
    fun `AppInputTarget deleteWord ohne Connection und mit leerem Feld`() {
        val log = FakeIcLog()
        log.beforeCursor = "ein test "
        AppInputTarget({ fakeConnection(log) }, {}).deleteWord()
        assertEquals(1, log.ops.count { it.startsWith("del:") })
        // Keine Connection → nichts zu holen, kein Crash.
        AppInputTarget({ null }, {}).deleteWord()
        val empty = FakeIcLog() // getTextBeforeCursor liefert leeren Text
        AppInputTarget({ fakeConnection(empty) }, {}).deleteWord()
        assertEquals("Feldtext lesen (200-Zeichen-Kontext), dann genau ein Zeichen gelöscht",
            listOf("before:200", "del:1"), empty.ops)
    }

    @Test
    fun `AppInputTarget textBefore ohne Connection ist leerer String`() {
        assertEquals("", AppInputTarget({ null }, {}).textBefore(10))
        val log = FakeIcLog()
        log.beforeCursor = "abc"
        assertEquals("abc", AppInputTarget({ fakeConnection(log) }, {}).textBefore(3))
        val nullText = FakeIcLog()
        assertEquals("", AppInputTarget({ fakeConnection(nullText) }, {}).textBefore(3))
    }

    @Test
    fun `AppInputTarget onEnter und onTab schicken Keycodes statt Text`() {
        val keys = mutableListOf<Int>()
        val target = AppInputTarget({ null }, { keys += it })
        target.onEnter()
        target.onTab()
        assertEquals(listOf(
            android.view.KeyEvent.KEYCODE_ENTER,
            android.view.KeyEvent.KEYCODE_TAB), keys)
    }

    // ---------- EditorInputTarget ----------

    private fun panelWithEditor(): Triple<android.view.View, EditorPanel, EditText> {
        val root = inflateKeyboardRoot(app)
        val panel = EditorPanel(app, root, directExecutor,
            android.os.Handler(android.os.Looper.getMainLooper()))
        return Triple(root, panel, root.findViewById(R.id.editor_input))
    }

    @Test
    fun `EditorInputTarget insert liefert an den Editor`() {
        val (_, panel, et) = panelWithEditor()
        val target = EditorInputTarget(panel)
        target.insert("hello")
        target.onEnter()
        target.onTab()
        assertEquals("hello\n\t", et.text.toString())
    }

    @Test
    fun `EditorInputTarget loescht Zeichen und Wort ueber das Panel`() {
        val (_, panel, et) = panelWithEditor()
        val target = EditorInputTarget(panel)
        et.setText("ein wort")
        et.setSelection(8)
        target.deleteBackspace()
        assertEquals("ein wor", et.text.toString())
        target.deleteWord()
        assertEquals("ein ", et.text.toString())
    }

    @Test
    fun `EditorInputTarget deleteBefore loescht Bereich und klemmt am Textanfang`() {
        val (_, panel, et) = panelWithEditor()
        val target = EditorInputTarget(panel)
        et.setText("abcdefgh")
        et.setSelection(8)
        target.deleteBefore(2)
        assertEquals("abcdef", et.text.toString())
        target.deleteBefore(100)
        assertEquals("", et.text.toString())
        et.setText("xy")
        et.setSelection(1)
        target.deleteBefore(0)
        assertEquals("count 0 loescht nichts", "xy", et.text.toString())
    }

    @Test
    fun `EditorInputTarget textBefore liest Kontext vor dem Cursor`() {
        val (_, panel, et) = panelWithEditor()
        val target = EditorInputTarget(panel)
        et.setText("abcdefgh")
        et.setSelection(4)
        assertEquals("cd", target.textBefore(2))
        assertEquals("abcd", target.textBefore(10))
        assertEquals("", target.textBefore(0))
        et.setText("")
        assertEquals("leerer Editor → leerer Kontext", "", target.textBefore(3))
    }

    @Test
    fun `EditorInputTarget deleteBeforeKeys wirkt wie deleteBefore`() {
        val (_, panel, et) = panelWithEditor()
        val target = EditorInputTarget(panel)
        et.setText("abc")
        et.setSelection(3)
        target.deleteBeforeKeys(1)
        assertEquals("ab", et.text.toString())
    }
}
