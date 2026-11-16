package com.piotv.keytab.ime

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.DocumentsContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Fake-Documents-Provider für SAF-Tests (v0.25): beantwortet query()-Aufrufe
 * mit MatrixCursor-Zeilen. Offene Streams laufen über den ShadowContentResolver
 * (registerInputStream/registerOutputStream), damit readText/writeText ohne
 * echte ParcelFileDescriptors deterministisch bleiben.
 *
 * Kind-Zeilen (children-URI) und Dokument-Zeilen (document-URI) werden getrennt
 * gepflegt; die Werte-Maps tragen die vollen DocumentsContract-Spaltennamen.
 */
internal class FakeDocsProvider : ContentProvider() {

    /** Zeilen der Children-Abfrage: Map DocumentsContract-Spalte -> Wert. */
    val childRows = mutableListOf<Map<String, Any?>>()

    /** Einzelne Dokument-Zeile (null = leeres Ergebnis). */
    var docRow: Map<String, Any?>? = null

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val proj = projection ?: return null
        val rows = if (uri.encodedPath?.contains("children") == true) {
            childRows
        } else {
            if (docRow != null) listOf(docRow!!) else emptyList()
        }
        val cursor = MatrixCursor(proj)
        for (row in rows) {
            cursor.addRow(Array(proj.size) { row[proj[it]] ?: "" })
        }
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun getType(uri: Uri): String? = null
}

/**
 * SafFiles (v0.25): Testen der SAF-Geschäftslogik — Kind-Listing mit Sortierung,
 * treeId-Fallback, isDir, sizeOf/displayName, readText/writeText über den
 * ShadowContentResolver und findChild. Robolectric-ContentProvider statt
 * echtem Dokumenten-Provider: geprüft wird die Abfrage-/Verarbeitungslogik.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SafFilesTest {

    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var provider: FakeDocsProvider
    private val tree = Uri.parse("content://keytab.fakedocs/tree/primary%3Atest")

    private fun row(
        id: String, name: String, mime: String,
        size: Long = 0L, modified: Long = 0L
    ): Map<String, Any?> = mapOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID to id,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME to name,
        DocumentsContract.Document.COLUMN_MIME_TYPE to mime,
        DocumentsContract.Document.COLUMN_SIZE to size,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED to modified
    )

    @Before
    fun setUp() {
        provider = FakeDocsProvider()
        ContentProviderController.of(provider).create("keytab.fakedocs")
    }

    @Test
    fun `treeId dekodiert die Baum-ID und faellt auf primary zurueck`() {
        assertEquals("primary:test", SafFiles.treeId(tree))
        assertEquals("primary:test", SafFiles.rootDocId(tree))
        assertEquals("Ungueltige Tree-Pfade fallen auf primary zurueck",
            "primary", SafFiles.treeId(Uri.parse("content://keytab.fakedocs/tree")))
    }

    @Test
    fun `label unterscheidet Ordner und Datei`() {
        assertEquals("📁 Downloads/",
            SafFiles.label(SafEntry(name = "Downloads", isDir = true,
                size = 0, lastModified = 0, docId = "d", docUri = tree, realPath = null)))
        assertEquals("📄 notes.txt",
            SafFiles.label(SafEntry(name = "notes.txt", isDir = false,
                size = 0, lastModified = 0, docId = "f", docUri = tree, realPath = null)))
    }

    @Test
    fun `listChildren sortiert Ordner zuerst und ignoriert Fehlzugriffe`() {
        provider.childRows += listOf(
            row("primary:test/zz.txt", "zz.txt", "text/plain", 5, 1),
            row("primary:test/orange", "orange", DocumentsContract.Document.MIME_TYPE_DIR),
            row("primary:test/ba.txt", "ba.txt", "text/plain", 2, 2)
        )
        val entries = SafFiles.listChildren(app, tree, "primary:test")!!
        assertEquals("Ordner zuerst, dann Name aufsteigend",
            listOf("orange", "ba.txt", "zz.txt"), entries.map { it.name })
        assertTrue("MIME_TYPE_DIR wird als Verzeichnis erkannt", entries.first().isDir)
        assertTrue("docUri wird je Kind gebaut (DocumentsContract-Form)",
            entries.last().docUri.toString().contains("/document/"))

        // Unbekannte Authority: query liefert null → listChildren null (defensiv).
        val unknown = Uri.parse("content://nirgendwo.enterprise/tree/x")
        assertNull("kein Provider → kein Listing",
            SafFiles.listChildren(app, unknown, "x"))
    }

    @Test
    fun `isDir true nur fuer Verzeichnis-MIME und False bei Fehlern`() {
        provider.docRow = row("d1", "ordner", DocumentsContract.Document.MIME_TYPE_DIR)
        assertTrue(SafFiles.isDir(app, DocumentsContract.buildDocumentUriUsingTree(tree, "d1"), "d1"))

        provider.docRow = row("f1", "x.txt", "text/plain")
        assertFalse(SafFiles.isDir(app, DocumentsContract.buildDocumentUriUsingTree(tree, "f1"), "f1"))

        provider.docRow = null // leeres Ergebnis
        assertFalse(SafFiles.isDir(app, DocumentsContract.buildDocumentUriUsingTree(tree, "nix"), "nix"))
    }

    @Test
    fun `sizeOf und displayName lesen die Projektion aus`() {
        provider.docRow = row("f2", "gr.txt", "text/plain", size = 42, modified = 7)
        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, "f2")
        assertEquals(42L, SafFiles.sizeOf(app, docUri))
        assertEquals("gr.txt", SafFiles.displayName(app, docUri))

        provider.docRow = null // Cursor ohne Zeile
        assertEquals(-1L, SafFiles.sizeOf(app, docUri))
        assertNull(SafFiles.displayName(app, docUri))
    }

    @Test
    fun `readText liest den registrierten Stream oder wirft`() {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, "s1")
        shadowOf(app.contentResolver)
            .registerInputStream(docUri, ByteArrayInputStream("KeyTab-Inhalt".toByteArray()))
        assertEquals("KeyTab-Inhalt", SafFiles.readText(app, docUri))

        val fehlt = DocumentsContract.buildDocumentUriUsingTree(tree, "ohne_stream")
        assertThrows(IOException::class.java) { SafFiles.readText(app, fehlt) }
    }

    @Test
    fun `writeText schreibt in den registrierten Stream oder meldet false`() {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, "w1")
        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(docUri, out)
        assertTrue(SafFiles.writeText(app, docUri, "neuer Text"))
        assertEquals("neuer Text", out.toString(Charsets.UTF_8.name()))

        val fehlt = DocumentsContract.buildDocumentUriUsingTree(tree, "ohne_ausgang")
        assertFalse("fehlender Stream wird als false gemeldet, nicht als Crash",
            SafFiles.writeText(app, fehlt, "x"))
    }

    @Test
    fun `findChild findet den Namen und vermisst ihn sauber`() {
        provider.childRows += listOf(
            row("primary:test/a.txt", "a.txt", "text/plain"),
            row("primary:test/b.md", "b.md", "text/markdown")
        )
        assertEquals("primary:test/b.md",
            SafFiles.findChild(app, tree, "primary:test", "b.md"))
        assertNull(SafFiles.findChild(app, tree, "primary:test", "fehlt.txt"))

        // Unbekannte Authority: null statt Crash.
        assertNull(SafFiles.findChild(app,
            Uri.parse("content://nirgendwo.enterprise/tree/x"), "x", "a"))
    }
}
