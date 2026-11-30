package com.piotv.keytab.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit-Tests für die SuggestionEngine (reine JVM, kein Android nötig).
 * Korpus-Datenquelle: FrequencyWords de_50k (CC-BY-SA-4.0) — hier nur Mini-Fixtures.
 */
class SuggestionEngineTest {

    private fun engine(): SuggestionEngine = SuggestionEngine(
        listOf(
            "ich" to 5890279, "das" to 3122198, "ist" to 3025610,
            "und" to 2900000, "die" to 2800000, "nicht" to 2100000,
            "dies" to 900000, "dieses" to 400000, "dieser" to 500000,
            "haus" to 200000, "hase" to 100000, "hand" to 300000,
            "wort" to 150000, "woche" to 120000
        )
    )

    // ---------- Autovervollständigung ----------

    @Test
    fun `prefix match schlaegt vollstaendiges Wort vor`() {
        val list = engine().suggest("die", null)
        assertTrue(list.any { it.word == "die" || it.word == "dies" })
    }

    @Test
    fun `exakt getipptes Wort wird nicht vorgeschlagen`() {
        val list = engine().suggest("das", null)
        assertFalse(list.any { it.word == "das" })
    }

    @Test
    fun `haeufigeres Wort hat Vorrang bei Prefix-Kollision`() {
        val list = engine().suggest("die", null, max = 3)
        // exaktes "die" wird gefiltert → bester Prefix-Kandidat ist "dies" (häufiger als dieser/dieses)
        assertEquals("dies", list.first().word)
    }

    @Test
    fun `mehrere Prefix-Kandidaten sortiert nach Frequenz`() {
        val list = engine().suggest("die", null, max = 3)
        assertTrue(list.size >= 2)
        assertTrue(list.any { it.word == "dies" })
    }

    @Test
    fun `Prefix-Vervollstaendigung findet Korpuswoerter unabhaengig von der Schreibweise`() {
        // Die Prefix-Suche laeuft ueber den Char-Index (byFirstChar), dessen
        // Schluessel case-insensitiv sind. Ohne das wuerde ein Korpuswort wie
        // "Haus" bei der Eingabe "hau" nie gefunden — vorher fiel das durch den
        // Voll-Scan ueber alle Basiswoerter nicht auf.
        val e = SuggestionEngine(
            listOf("Haus" to 500, "hause" to 400, "baum" to 300)
        )
        val words = e.suggest("hau", null, max = 3).map { it.word }
        assertTrue("Haus muss gefunden werden: $words", words.any { it.equals("Haus", ignoreCase = true) })
        assertTrue("baum darf nicht erscheinen: $words", words.none { it == "baum" })
    }

    // ---------- Next-Word-Prediction ----------

    @Test
    fun `leeres Wort mit prev=null liefert haeufigste Woerter`() {
        val list = engine().suggest("", null)
        assertEquals(3, list.size)
        assertEquals("ich", list.first().word)
    }

    @Test
    fun `gelerntes Bigramm dominiert Next-Word-Prediction`() {
        val e = engine()
        repeat(5) { e.learn("das", "haus") }
        val list = e.suggest("", "das")
        assertEquals("haus", list.first().word)
    }

    // ---------- Lernen / User-Dictionary ----------

    @Test
    fun `gelerntes Wort wird per Prefix vorgeschlagen und haueufiger`() {
        val e = engine()
        repeat(3) { e.learn(null, "xyzwort") }
        val list = e.suggest("xyz", null)
        assertTrue(list.any { it.word == "xyzwort" })
    }

    @Test
    fun `nicht lernbare Tokens werden ignoriert`() {
        val e = engine()
        e.learn(null, "x")
        e.learn(null, "123")
        e.learn(null, "http")
        assertFalse(e.knowsWord("123"))
    }

    @Test
    fun `Decay zaehlt Lernschnitte, nicht die Woerterbuchgroesse`() {
        val e = engine()
        // 25 verschiedene Wörter → userFreq.size == 25. Beim 25. Lernschnitt
        // greift der Decay einmal (korrekt). Danach darf das erneute Abschließen
        // eines bereits bekannten Worts KEINEN weiteren Decay auslösen.
        val words = (0 until 25).map { i -> "w" + ('a' + i) }
        words.forEach { e.learn(null, it) }
        val before = e.userFreq["wa"]!!
        e.learn(null, "wa")
        val after = e.userFreq["wa"]!!
        // Bug (vor v0.20): userFreq.size % 25 == 0 → decay lieferte (before+0.25)*0.98
        // ≈ before+0.236. Korrekt ist die volle Lernerhöhung +0.25 ohne Dämpfung.
        assertTrue(
            "bekanntes Wort abschließen darf keinen Decay auslösen (before=$before after=$after)",
            after > before + 0.24
        )
    }

    @Test
    fun `user-dictionary persistiert roundtrip`() {
        val e = engine()
        repeat(2) { e.learn("das", "haus") }
        repeat(3) { e.learn(null, "spezial") }
        val raw = e.serializeUserDict()
        val e2 = engine()
        e2.restoreUserDict(raw)
        assertTrue(e2.knowsWord("spezial"))
        assertTrue(e2.suggest("", "das").first().word == "haus")
    }

    /**
     * Bigramme (Next-Word-Prediction) müssen den Roundtrip durch die Persistenz
     * überstehen. Der Bigramm-Schlüssel ist `"prev word"` — er enthält ein
     * Leerzeichen, **kein** SEP_FIELD (`\u0002`); beim Zerlegen der Zeile darf
     * also nichts verworfen werden. Der Test prüft die gelernten Gewichte direkt
     * (nicht die Vorschlagsrangfolge), damit er nicht von Score-Konstanten abhängt.
     */
    @Test
    fun `Bigramme ueberleben den Roundtrip durch Serialisierung`() {
        val e = engine()
        repeat(3) { e.learn("das", "haus") }
        repeat(2) { e.learn(null, "spezial") }
        val raw = e.serializeUserDict()
        val e2 = engine()
        e2.restoreUserDict(raw)
        assertEquals("Wortgewicht erhalten", e.userFreq["spezial"], e2.userFreq["spezial"])
        assertEquals("Bigramm-Gewicht erhalten", e.bigrams["das haus"], e2.bigrams["das haus"])
        assertTrue("Bigramm muss im restaurierten Wörterbuch liegen", e2.bigrams.containsKey("das haus"))
    }

    // ---------- Fuzzy-Korrektur ----------

    @Test
    fun `tippfehler wird per Damerau-Levenshtein korrigiert`() {
        assertEquals(1, SuggestionEngine.editDistance("hais", "haus"))
        assertEquals(1, SuggestionEngine.editDistance("ahus", "haus")) // Transposition
        assertEquals(0, SuggestionEngine.editDistance("haus", "haus"))
    }

    @Test
    fun `fuzzy vorschlag bei vertipptem langen wort`() {
        val list = engine().suggest("woche", null, max = 3) // exakt → gefiltert
        // "woche" selbst exakt getippt: Korrektur darf "woche" nicht liefern
        assertFalse(list.any { it.word == "woche" })
    }

    // ---------- Case-Matching ----------

    // ---------- Case-Matching ----------

    @Test
    fun `grossschreibung wird uebertragen`() {
        val e = engine()
        assertEquals("Haus", e.matchCase("haus", "H"))
        assertEquals("haus", e.matchCase("haus", "h"))
        assertEquals("Haus", e.matchCase("haus", ""))
    }

    // ---------- Performance (Main-Thread-Budget) ----------

    /** Synthetischer ~6.000-Wörter-Korpus (Größe wie die Asset-Frequenzlisten). */
    private fun bigEngine(): SuggestionEngine = SuggestionEngine(
        (0 until 6000).map { i ->
            buildString {
                append(('a' + (i % 26)))
                append(('a' + ((i / 26) % 26)))
                append(('a' + ((i / 676) % 26)))
                append("bdfghjklmnprs"[i % 13])
                append("eioau"[i % 5])
            } to (100000 - i)
        }
    )

    @Test
    fun `vorschlaege bleiben bei grossen korpussen schnell`() {
        val e = bigEngine()
        e.suggest("habcd", null) // Warm-up: lazy Char-Index aufbauen
        val start = System.nanoTime()
        repeat(50) { run ->
            // "habcd".."habch" ist nie Korpuswort (Position 4 = 'c') → voller Fuzzy-Pfad
            e.suggest("habc" + ('d' + (run % 5)), null)
        }
        val avgMs = (System.nanoTime() - start) / 1_000_000.0 / 50.0
        // Main-Thread-Budget: ein Tastendruck darf die Tastatur nicht blockieren
        assertTrue("suggest zu langsam: %.2f ms/Call".format(avgMs), avgMs < 50.0)
    }

    // ---------- Snippet-Leiste am Satzanfang ----------

    @Test
    fun `sentenceStart bei leerem feld`() {
        assertTrue(SuggestionEngine.sentenceStart("", ""))
    }

    @Test
    fun `sentenceStart nach satzende-punkt`() {
        assertTrue(SuggestionEngine.sentenceStart("Hallo. ", ""))
    }

    @Test
    fun `sentenceStart nach ausrufezeichen- und fragezeichen`() {
        assertTrue(SuggestionEngine.sentenceStart("Hey! ", ""))
        assertTrue(SuggestionEngine.sentenceStart("Na? ", ""))
    }

    @Test
    fun `sentenceStart nach newline`() {
        assertTrue(SuggestionEngine.sentenceStart("Hallo.\n", ""))
    }

    @Test
    fun `kein sentenceStart in der mitte des satzes`() {
        assertFalse(SuggestionEngine.sentenceStart("Hallo Welt ", ""))
    }

    @Test
    fun `laufendes wort hebt sentenceStart auf`() {
        assertFalse(SuggestionEngine.sentenceStart("Hallo Welt ", "ha"))
    }

    @Test
    fun `recentSnippets parst history in reihenfolge`() {
        val raw = "git status\u0000ls -la\u0000cd"
        assertEquals(listOf("git status", "ls -la", "cd"), SuggestionEngine.recentSnippets(raw))
    }

    @Test
    fun `recentSnippets ignoriert leere eintraege und dedupliziert`() {
        val raw = "git status\u0000\u0000ls -la\u0000git status\u0000  "
        assertEquals(listOf("git status", "ls -la"), SuggestionEngine.recentSnippets(raw))
    }

    @Test
    fun `recentSnippets begrenzt auf max drei`() {
        assertEquals(3, SuggestionEngine.recentSnippets("a\u0000b\u0000c\u0000d\u0000e").size)
    }

    @Test
    fun `recordRecent prependet neuen eintrag`() {
        assertEquals(
            "git status\u0000ls -la\u0000cd",
            SuggestionEngine.recordRecent("ls -la\u0000cd", "git status")
        )
    }

    @Test
    fun `recordRecent bewegt doppelten an den anfang`() {
        assertEquals(
            "ls -la\u0000git status",
            SuggestionEngine.recordRecent("git status\u0000ls -la", "ls -la")
        )
    }

    @Test
    fun `recordRecent begrenzt auf max drei und rundelt mit recentSnippets`() {
        var r = SuggestionEngine.recordRecent("", "a")
        r = SuggestionEngine.recordRecent(r, "b")
        r = SuggestionEngine.recordRecent(r, "c")
        r = SuggestionEngine.recordRecent(r, "d")
        assertEquals(listOf("d", "c", "b"), SuggestionEngine.recentSnippets(r))
    }

    @Test
    fun `recordRecent ignoriert leerzeichen`() {
        assertEquals("ls -la", SuggestionEngine.recordRecent("ls -la", "  "))
    }

    // ---------- Lern-Grenzen, Persistenz und Fuzzy-Kanten (Branch-Deckung) ----------

    private val sepEntry = "\u0001"
    private val sepField = "\u0002"

    private companion object {
        const val ALPHABET = 26
    }

    /** Buchstaben-only, unterscheidbarer Wortname (Ziffern waeren nicht learnable). */
    private fun word(i: Int, prefix: String = "w"): String {
        var n = i
        val s = StringBuilder(prefix)
        while (n > 0) {
            s.append('a' + n % ALPHABET)
            n /= ALPHABET
        }
        return s.toString()
    }

    /** Gewicht `word` aus dem serialisierten User-Dictionary (0.0 wenn fehlend). */
    private fun learnedWeight(e: SuggestionEngine, word: String): Double =
        e.serializeUserDict().split(sepEntry)
            .firstOrNull { it.startsWith("$word$sepField") }
            ?.split(sepField)?.getOrNull(1)?.toDoubleOrNull() ?: 0.0

    @Test
    fun `learn stoesst jenseits von 500 Woertern das schwaechste ab`() {
        val e = engine()
        // w1 nur einmal lernen (schwachstes Gewicht), den Rest je zweimal und
        // das 501. dreimal — dann ist eindeutig w1 der Kandidat fuer die Eviction.
        e.learn(null, word(1))
        for (i in 2..500) repeat(2) { e.learn(null, word(i)) }
        repeat(3) { e.learn(null, word(501)) }
        assertFalse("schwaechstes Wort muss rausgeflogen sein", e.knowsWord(word(1)))
        assertTrue("neuestes Wort muss drin sein", e.knowsWord(word(501)))
    }

    @Test
    fun `learn stoesst jenseits von 2000 Bigrammen ab`() {
        val e = engine()
        for (i in 1..2001) e.learn(word(i, "p"), word(i, "q"))
        // Struktur: 500 User-Woerter, 1 leerer Trenner, danach die Bigramme.
        // Nach der Eviction muessen genau 2000 Bigramm-Eintraege uebrig sein.
        val parts = e.serializeUserDict().split(sepEntry)
        assertEquals("Trenner hinter den User-Woertern", 500, parts.indexOf(""))
        assertEquals("User-Woerter plus Bigramme (Eviction aktiv)",
            500 + 2000, parts.count { it.isNotEmpty() })
    }

    @Test
    fun `nicht lernbares prev erzeugt kein Bigramm`() {
        val e = engine()
        e.learn("123", "wort")
        val parts = e.serializeUserDict().split(sepEntry)
        assertEquals("nur das gelernte Wort, kein Bigramm-Eintrag",
            1, parts.count { it.isNotEmpty() })
        assertTrue(parts.any { it.startsWith("wort$sepField") })
        assertFalse("Zahlenwort darf nicht als Bigramm-Paar landen",
            parts.any { it.contains("123") })
    }

    @Test
    fun `Decay senkt das Gewicht nach 25 Lernschnitten`() {
        val e = engine()
        repeat(3) { e.learn(null, "haus") }
        val before = learnedWeight(e, "haus")
        assertTrue("Gewicht muss gelernt sein", before > 0.0)
        for (i in 1..25) e.learn(null, word(i))
        val after = learnedWeight(e, "haus")
        assertTrue("Decay muss das Gewicht senken ($before -> $after)", after < before)
    }

    @Test
    fun `Next-Word-Prediction setzt Bigramm-Treffer an die Spitze`() {
        val e = engine()
        repeat(3) { e.learn("ich", "bin") }
        assertEquals("bin", e.suggest("", "ich").first().word)
    }

    @Test
    fun `Satzanfang-Prediction ignoriert den Bigramm-Kontext`() {
        val withBigram = engine()
        repeat(3) { withBigram.learn("ich", "bin") }
        val withoutBigram = engine()
        repeat(3) { withoutBigram.learn(null, "bin") }
        // Ohne Satzstart dominiert das Bigramm "ich bin" die Reihenfolge.
        assertEquals("bin", withBigram.suggest("", "ich").first().word)
        // Mit Satzstart wird der Bigramm-Pfad uebergangen: Die Reihenfolge
        // muss identisch mit einer Engine sein, die nur das User-Wort kennt.
        assertEquals(
            withoutBigram.suggest("", "ich", sentenceStart = true).map { it.word },
            withBigram.suggest("", "ich", sentenceStart = true).map { it.word })
        assertTrue(withBigram.suggest("", null, sentenceStart = true).isNotEmpty())
    }

    @Test
    fun `Vorschlag mit prev beruecksichtigt Bigramm-Bonus`() {
        val e = engine()
        repeat(3) { e.learn("ich", "bin") }
        // completeWord-Pfad mit prev != null (Bigramm-Bonus in consider()).
        assertTrue(e.suggest("b", "ich").any { it.word == "bin" })
        assertTrue(e.suggest("di", "das").isNotEmpty())
    }

    @Test
    fun `User-Woerter-Prefix wird fuer Vorschlaege genutzt`() {
        val e = engine()
        repeat(3) { e.learn(null, "biber") }
        assertTrue(e.suggest("bi", null).any { it.word == "biber" })
    }

    @Test
    fun `Fuzzy-Korrektur bis Distanz 2 ab sechs Buchstaben`() {
        val e = engine()
        assertTrue("Distanz 2 (len>=6) muss 'haus' finden",
            e.suggest("hausxy", null).any { it.word == "haus" })
        assertTrue("Distanz 1 (len 4-5) muss ebenfalls greifen",
            e.suggest("haux", null).any { it.word == "haus" })
    }

    @Test
    fun `Fuzzy ueberspringt Kandidaten mit zu grosser Laengendifferenz`() {
        val e = engine()
        e.learn(null, "dxyzefgh") // Laengendifferenz 4 > maxDist
        val s = e.suggest("dxyz", null, max = 10)
        assertTrue("User-Prefix-Match bleibt trotzdem erhalten",
            s.any { it.word == "dxyzefgh" })
        assertFalse("kein Fuzzy-Treffer mit Distanz > maxDist",
            s.any { it.word == "dies" })
    }

    @Test
    fun `Fuzzy-Pool deckt unbekannte Erst- und Zweitbuchstaben und Nutzerwoerter`() {
        val e = engine()
        e.learn(null, "zzbein")
        // 'x'/'y' kommen im Basis-Korpus nicht vor -> Index-Lookups laufen
        // ins Leere, der User-Scan bleibt als Kandidatenquelle uebrig.
        assertTrue(e.suggest("xyzt", null).isEmpty())
        assertTrue("User-Woerter liefern den Pool trotz unbekanntem Index",
            e.suggest("zzbe", null).any { it.word == "zzbein" })
    }

    @Test
    fun `restoreUserDict toleriert kaputte Eintraege`() {
        val e = engine()
        val raw = "haus${sepField}2.50$sepEntry" +      // ok
            "notshort$sepEntry" +                        // kein SEP_FIELD -> parts!=2 -> null
            "p${sepField}keinezahl$sepEntry" +          // keine Zahl -> toDoubleOrNull null
            sepEntry +                                   // Abschnittswechsel zu Bigrammen
            "gold${sepField}1.00"
        e.restoreUserDict(raw)
        val ser = e.serializeUserDict()
        assertTrue("gueltiger User-Eintrag bleibt", ser.contains("haus$sepField"))
        assertTrue("gueltiges Bigramm bleibt", ser.contains("gold$sepField"))
        assertFalse("kaputtes Feld muss fallen", ser.contains("notshort"))
        assertFalse("keine Zahl keine Daten", ser.contains("keinezahl"))
    }
}

