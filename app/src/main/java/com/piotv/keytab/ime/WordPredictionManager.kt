package com.piotv.keytab.ime

import android.content.Context
import android.os.Handler
import android.view.View
import android.widget.TextView
import com.piotv.keytab.MainActivity
import com.piotv.keytab.R
import com.piotv.keytab.ime.KeyboardLanguage
import com.piotv.keytab.ime.Languages
import java.util.concurrent.Executor

/** Anzahl gelesener Zeichen vor dem Cursor für den Wort-/Satz-Kontext. */
private const val CONTEXT_CHARS = 16

/**
 * Modul für Wortvorhersage.
 *
 * Kapselt: SuggestionEngine-Laden (async, sprachabhängig), getippten Text-State,
 * Vorschlag-Ausgabe in der Leiste und Lernen abgeschlossener Wörter.
 * Eingabe-Operationen (Einfügen/Löschen) delegiert der Service via [inputOps].
 */
class WordPredictionManager(
    private val context: Context,
    private val ioExecutor: Executor,
    private val mainHandler: Handler,
    private val suggestionViews: Array<TextView?>,
    private val inputOps: InputOperations,
    /**
     * Darf die Eingabe dieses Feldes personalisiert verarbeitet werden (Lernen,
     * Vorschläge, Autokorrektur)? Default `true` (bisheriges Verhalten);
     * der Service verdrahtet hier
     * [TrailLogic.isPersonalizedProcessingAllowed] mit dem aktuellen
     * EditorInfo – Passwort-Felder und `IME_FLAG_NO_PERSONALIZED_LEARNING`
     * sind damit auch für diese drei Pfade Tabu.
     */
    private val personalizedProcessingAllowed: () -> Boolean = { true }
) {
    /** Eingabe-Operationen, die der Service bereitstellt (kontextabhängig: App/Editor). */
    interface InputOperations {
        fun deleteBefore(count: Int)
        /** Löscht via KEYCODE_DEL-Key-Events (Fallback für Felder ohne deleteSurroundingText). */
        fun deleteBeforeKeys(count: Int)
        /** Liest bis zu [count] Zeichen vor dem Cursor (für die Vorher-Prüfung). */
        fun textBefore(count: Int): String
        fun insert(text: String)
        fun commitToApp(text: String)
    }

    /**
     * Die geladene Engine.
     *
     * `@Volatile` (N6): sie wird im I/O-Thread geschrieben (`loadEngine`) und
     * auf dem Main-Thread gelesen (`onStartInputView`, `setEngine`-Pfade).
     * Ohne Volatile war die Sichtbarkeit nur ueber den `mainHandler.post`-Pfad
     * garantiert — ein direkter Lesezugriff konnte eine veraltete Engine sehen.
     */
    @Volatile
    var engine: SuggestionEngine? = null
        private set
    private var engineLanguage: String? = null

    /**
     * Laufende Nummer des letzten Ladeauftrags. Ein verspätet zurückkommender
     * Ladevorgang (schneller Sprachwechsel: A angefragt, B angefragt, A fertig)
     * darf die Engine von B nicht überschreiben — sonst stünde die Engine einer
     * anderen Sprache unter dem neuen [engineLanguage] und die Vorschläge wären
     * in der falschen Sprache. `@Volatile`, weil der Wert vom Main-Thread
     * geschrieben und im I/O-Thread gelesen wird.
     */
    @Volatile
    private var engineRequestId = 0

        var currentTypedWord = ""
        private set
    private var prevTypedWord: String? = null
    var currentSuggestions: List<SuggestionEngine.Suggestion> = emptyList()
        private set

    /** Text vor dem Cursor (für externe Module wie SuggestionController). */
    fun textBeforeForSuggestions(count: Int): String = inputOps.textBefore(count)

    /**
     * Aktuelle Feld-Freigabe (Lernen/Vorschläge/Autokorrektur) —
     * `false` in Passwort-Feldern und bei `IME_FLAG_NO_PERSONALIZED_LEARNING`.
     * Für Module, die selbst rendern (z. B. der Emoji-Katalog in
     * [SuggestionController]).
     */
    fun isFieldProcessingAllowed(): Boolean = personalizedProcessingAllowed()

    /** Lädt die Engine für die aktive Sprache (async). Bei Sprachwechsel: Reload. */
    fun loadEngine(language: KeyboardLanguage, forceReload: Boolean = false) {
        if (engine != null && !forceReload && language.code == engineLanguage) return
        engine = null
        engineLanguage = language.code
        val requestId = ++engineRequestId
        ioExecutor.execute {
            val loaded = WordCorpusLoader.load(context, context.assets, language)
            // Veraltete Antwort verwerfen (siehe [engineRequestId]).
            //
            // N6: Pruefen **und** Setzen unter demselben Lock — sonst konnte
            // `releaseEngine()` (Main) zwischen der Pruefung und dem Setzen
            // laufen und die gerade freigegebene Engine doch noch gesetzt
            // werden (TOCTOU).
            synchronized(engineLock) {
                if (requestId != engineRequestId) return@execute
                engine = loaded
            }
            mainHandler.post {
                if (requestId == engineRequestId) onEngineReady?.invoke()
            }
        }
    }

    /** Lock fuer [engine]: schuetzt das Paar „Request pruefen / Engine setzen\". */
    private val engineLock = Any()

    private var onEngineReady: (() -> Unit)? = null
    fun setOnEngineReady(callback: (() -> Unit)?) { onEngineReady = callback }

    /**
     * Gibt die geladene Engine frei (Speicherdruck, Tastatur versteckt). Der
     * nächste [loadEngine]-Aufruf lädt sie neu; das gelernte Wörterbuch liegt in
     * den Prefs und geht nicht verloren. Laufende Ladevorgänge werden verworfen.
     */
    fun releaseEngine() {
        // N6: Unter demselben Lock wie das Setzen — so kann eine
        // freigegebene Engine nicht doch noch gesetzt werden.
        synchronized(engineLock) {
            engine = null
            engineLanguage = null
            engineRequestId++
        }
    }

            /** Berechnet Vorschläge und aktualisiert die Leiste. */
    fun updateSuggestions(bar: View?, enabled: Boolean) {
        if (bar == null) return
        if (!enabled) { bar.visibility = View.GONE; return }
        // Harte Sicherheitsregel (dieselbe wie beim Trail): in Passwort-Feldern
        // bzw. bei IME_FLAG_NO_PERSONALIZED_LEARNING werden keine Vorschläge
        // gerendert — und keine Reste des vorherigen Feldes stehen gelassen.
        if (!personalizedProcessingAllowed()) {
            currentSuggestions = emptyList()
            clearSuggestionViews()
            bar.visibility = View.GONE
            return
        }
        val contextBefore = inputOps.textBefore(CONTEXT_CHARS)
        // Snippet-Leiste: nur ausblasen, wenn **kein** Wort getippt wird
        // (sentenceStart ist strenger: typedWord != null → false).
        if (SuggestionEngine.sentenceStart(contextBefore, currentTypedWord)) {
            val snips = SuggestionEngine.recentSnippets(
                com.piotv.keytab.Prefs.of(context)
                    .getString(com.piotv.keytab.Prefs.KEY_RECENT_SNIPPETS, null)
            )
            if (snips.isNotEmpty()) {
                renderSnippetBar(snips)
                return
            }
        }
        // Satz-Struktur-Berücksichtigung für Wortvorschläge: auch während des
        // Tippens (isSentenceStartContext entfernt das getippte Wort aus dem
        // Kontext) — am Satzanfang werden Satzanfangs­wörter bevorzugt und
        // Vorschläge großgeschrieben.
        val atSentenceStart = SuggestionEngine.isSentenceStartContext(
            contextBefore, currentTypedWord)
        val eng = engine
        val list = if (eng == null) emptyList() else {
            try { eng.suggest(currentTypedWord, prevTypedWord, sentenceStart = atSentenceStart) }
            catch (_: Exception) { emptyList() }
        }
        if (list.isEmpty()) {
            currentSuggestions = emptyList()
            clearSuggestionViews()
            bar.visibility = View.VISIBLE
            return
        }
        for (i in 0..2) {
            val tv = suggestionViews[i] ?: continue
            val sug = list.getOrNull(i)
            if (sug == null) {
                tv.visibility = View.INVISIBLE; tv.tag = null
                tv.setTag(SuggestionEngine.SNIPPET_TAG, null)
                tv.setTag(SuggestionEngine.EMOJI_TAG, null)
            } else {
                tv.visibility = View.VISIBLE
                tv.text = (eng?.matchCase(sug.word, currentTypedWord, sentenceStart = atSentenceStart)).orEmpty()
                tv.tag = sug.word
                // K1: Chip-Tags komplett räumen. Nur SNIPPET_TAG zu leeren ließ beim
                // Wechsel vom Emoji-Katalog zurück zu Wort-Vorschlägen den alten
                // EMOJI_TAG stehen — ein Chip-Tap fügte dann das Emoji statt des
                // angezeigten Worts ein (onChipClick: EMOJI hat Vorrang).
                tv.setTag(SuggestionEngine.SNIPPET_TAG, null)
                tv.setTag(SuggestionEngine.EMOJI_TAG, null)
            }
        }
        currentSuggestions = list
        bar.visibility = View.VISIBLE
    }

    /** Leert die drei Vorschlags-Slots (Text/Tags konsistent zum leeren Zustand). */
    private fun clearSuggestionViews() {
        for (i in 0..2) {
            suggestionViews[i]?.apply {
                visibility = View.INVISIBLE
                tag = null
                setTag(SuggestionEngine.SNIPPET_TAG, null)
                setTag(SuggestionEngine.EMOJI_TAG, null)
            }
        }
    }

    /**
     * Rendert bis zu 3 zuletzt eingefügte Snippets als wählbare Chips in die
     * Vorschlags-Leiste (ersetzt Wortvorschläge am Satzanfang). Der Klick-Listener
     * wird in [SuggestionController.setup] über [SuggestionEngine.SNIPPET_TAG] auf
     * Snippet‑Commit umgeleitet — kein Wort‑Lern‑Overhead, kein Trailing‑Space.
     */
    private fun renderSnippetBar(snippets: List<String>) {
        for (i in 0..2) {
            val tv = suggestionViews[i] ?: continue
            val snip = snippets.getOrNull(i)
            if (snip == null) {
                tv.visibility = View.INVISIBLE
                tv.tag = null
                tv.setTag(SuggestionEngine.SNIPPET_TAG, null)
                tv.setTag(SuggestionEngine.EMOJI_TAG, null)
            } else {
                tv.text = snip
                tv.tag = null                          // Snippet: Kennzeichnung via SNIPPET_TAG
                tv.setTag(SuggestionEngine.SNIPPET_TAG, snip)
                // K1: EMOJI_TAG auch beim Snippet-Chip räumen — ein Rest-Tag
                // würde den Chip-Tap als Emoji-Commit routen statt als Snippet.
                tv.setTag(SuggestionEngine.EMOJI_TAG, null)
                tv.visibility = View.VISIBLE
            }
        }
        currentSuggestions = emptyList()               // Key-Skalierung nicht an Top-3 knüpfen
    }

    /**
     * Setzt einen Vorschlag ein (Editor/App via inputOps).
     *
     * **Bugfix Verdopplung/Zerstörung:** Die Ersetzung wird über
     * [SuggestionReplaceLogic] entschieden und das Löschen **verifiziert**.
     * Früher wurde der Vorschlag angehängt statt ersetzt, wenn der Vergleich
     * „steht das getippte Wort vor dem Cursor?“ nur scheinbar fehlschlug
     * (Unicode-Normalisierung/abweichende Feld-Repräsentation) → der Text
     * verdoppelte sich. Jetzt gilt: „anhängen ohne löschen“ nur, wenn der
     * gelesene Kontext exakt `typed.length` Zeichen lang **und** ein anderes
     * Wort ist; und es wird **nie eingefügt, wenn das Löschen nicht
     * nachweislich geklappt hat**.
     */
            fun applySuggestion(word: String) {
        val typed = currentTypedWord
        val atSentenceStart = SuggestionEngine.isSentenceStartContext(
            inputOps.textBefore(CONTEXT_CHARS), typed)
        val fullWord = engine?.matchCase(word, typed, sentenceStart = atSentenceStart) ?: word
        // Etwas weiter lesen als das Wort lang ist (NFC/NFD-Längen, siehe
        // SuggestionReplaceLogic.CONTEXT_PAD).
        val context = inputOps.textBefore(typed.length + SuggestionReplaceLogic.CONTEXT_PAD)
        when (SuggestionReplaceLogic.action(typed, context)) {
            SuggestionReplaceLogic.Action.INSERT_PLAIN ->
                inputOps.insert("$fullWord ")
            SuggestionReplaceLogic.Action.INSERT_WITH_SEPARATOR -> {
                val sep = if (context.isNotEmpty() && context.last().isLetter()) " " else ""
                inputOps.insert("$sep$fullWord ")
            }
            SuggestionReplaceLogic.Action.REPLACE_TYPED -> {
                // Lösch-Menge = Roh-Länge im Feld (nicht typed.length!), sonst
                // blieben bei NFD-Umlauten Zeichen stehen („verdoppelt“).
                val rawLen = SuggestionReplaceLogic.rawWordLength(context, typed)
                    ?: typed.length
                // Löschen zuerst VERIFIZIEREN; ohne nachweisliches Löschen NICHT
                // einfügen, sonst verdoppelt sich der Text.
                if (!replaceTypedWord(typed, context, rawLen)) return
                inputOps.insert("$fullWord ")
            }
        }
        // Kein Lernen/Persistieren in Passwort-/sensiblen Feldern (harte Regel);
        // der Bigramm-Kontext wird dort ebenfalls geleert (kein Kontext-Leak).
        learnWord(prevTypedWord, fullWord)
        currentTypedWord = ""
    }

    /**
     * Löscht das getippte Wort vor dem Cursor — mit Verifikation.
     *
     * @param context der vor dem Löschen gelesene Kontext (für die Verifikation)
     * @param count Roh-Anzahl zu löschender Zeichen (siehe `rawWordLength`)
     * @return true, wenn das Wort danach nicht mehr dasteht; false, wenn es nicht
     *   entfernt werden konnte (der Aufrufer fügt dann bewusst NICHT ein).
     */
    private fun replaceTypedWord(typed: String, context: String, count: Int): Boolean {
        if (count <= 0) return true
        if (context.isEmpty()) {
            // Kein lesbarer Kontext (z. B. Termux/WebView): der bewährte
            // Key-Event-Weg ist dort zuverlässiger als deleteSurroundingText.
            inputOps.deleteBeforeKeys(count)
            return true
        }
        val width = context.length.coerceAtLeast(count)
        inputOps.deleteBefore(count)
        // Kontext unverändert → deleteSurroundingText hat nicht gewirkt.
        if (SuggestionReplaceLogic.deleteWorked(context, inputOps.textBefore(width))) return true
        inputOps.deleteBeforeKeys(count)
        return !SuggestionReplaceLogic.endsWith(inputOps.textBefore(width), typed)
    }

    /**
     * Emoji aus dem Vorschlags-Leisten-Katalog einfügen (v0.11): bewusst KEIN
     * Wort-Lernen und keine Autokorrektur — Emojis gehören nicht ins User-
     * Dictionary. Einfügen via [inputOps.insert] (App/Editor-Routing,
     * wie bei den Wortvorschlägen) ohne Trailing-Space; danach Buffer-Reset,
     * damit Engine-State und Feld nicht desynchronisieren.
     */
    fun commitEmoji(emoji: String) {
        inputOps.insert(emoji)
        reset()
    }

    /** Zeichen hinzufügen/entfernen (Rückgabewert: Vorschläge neu berechnen?). */
    fun onCharacter(text: String) {
        currentTypedWord += text[0]
    }

    fun deleteLast() {
        currentTypedWord = currentTypedWord.dropLast(1).takeIf { it.isNotEmpty() }.orEmpty()
    }

    /** Verwirft saemtlichen feldspezifischen Text-, Lern- und Anzeigezustand. */
    fun reset() {
        currentTypedWord = ""
        prevTypedWord = null
        currentSuggestions = emptyList()
        clearSuggestionViews()
    }

    /** Wort abgeschlossen (Space/Punkt/Enter): lernen + State reset. */
    fun onWordCompleted() {
        if (currentTypedWord.isEmpty()) return
        learnWord(prevTypedWord, currentTypedWord)
        currentTypedWord = ""
    }

    /**
     * Wort übernehmen: lernen, Bigramm-Kontext setzen, persistieren — **nur**
     * wenn das Feld personalisierte Verarbeitung erlaubt (Passwort-Felder und
     * `IME_FLAG_NO_PERSONALIZED_LEARNING` ausgenommen — dieselbe harte Regel wie
     * [TrailLogic.isPersonalizedProcessingAllowed]). Ohne Freigabe wird nichts
     * gelernt und der Kontext geleert, damit kein Wort aus dem Feld in die
     * nächste Vorhersage leckt.
     */
    private fun learnWord(prev: String?, word: String) {
        if (!personalizedProcessingAllowed()) {
            prevTypedWord = null
            return
        }
        engine?.learn(prev, word)
        prevTypedWord = word.lowercase()
        persistUserDict()
    }

    private fun persistUserDict() {
        val eng = engine ?: return
        // N3: Das Serialisieren (bis 500 Woerter + 2000 Bigramme, String-Aufbau)
        // lief auf dem Aufruf-Thread = Main — bei **jedem** abgeschlossenen
        // Wort. Das kostete beim Tippen spuerbar Frames. Jetzt passiert die
        // komplette Aufbereitung im I/O-Executor; auf dem Main-Thread bleibt
        // nur das (billige) Weitergreifen des Auftrags.
        ioExecutor.execute {
            val raw = eng.serializeUserDict()
            WordCorpusLoader.saveUserDict(context, raw)
        }
    }
}
