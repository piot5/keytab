package com.piotv.keytab.ime

import android.view.inputmethod.InputConnection

/**
 * Text-Eingabe-Orchestrierung (Phase 6):
 * kapselt die Logik, die zuvor inline in [KeyTabImeService] lag:
 * - [commit]       – Text an aktives Ziel (Vorhersage-Buchführung)
 * - [commitToApp]  – direktes Einfügen ins App-Feld (Clipboard/Editor-Load)
 * - [deleteLastWord] – Wortlöschung + Vorhersage-Reset
 * Reine Delegation, keine View-Abhängigkeit → Verhalten unverändert.
 */
class TextCommitController(private val host: Host) {

    /** Vom Service bereitgestellte Abhängigkeiten (schmale Schnittstelle). */
    interface Host {
        fun haptic()
        val inputRouter: InputRouter?
        val predictionManager: WordPredictionManager?
        fun consumeSingleShift()
        fun updateSuggestions()
    }

    fun commit(text: String) {
        host.haptic()
        host.inputRouter?.insert(text)
        // Wortvorhersage-Buchführung: Buchstaben sammeln, Abschluss lernen
        val pm = host.predictionManager
        if (pm != null) {
            when {
                // G5: leerer Commit (defensiv, z. B. Taste ohne Hauptbuchstaben)
                // ändert die Buchführung nicht — der alte letzte Zweig griff sonst
                // mit text[0] auf einen leeren String zu (StringIndexOutOfBounds).
                text.isEmpty() -> Unit
                text.length == 1 && text[0].isLetter() -> {
                    // Passwort-/No-Learning-Felder: Zeichen zwar ins Zielfeld
                    // schreiben, aber niemals in den Wortpuffer uebernehmen.
                    // reset() verwirft zusaetzlich Reste eines vorherigen Feldes.
                    if (pm.isFieldProcessingAllowed()) pm.onCharacter(text) else pm.reset()
                }
                text == " " || text == "." || text == "\n" -> pm.onWordCompleted()
                pm.currentTypedWord.isNotEmpty() && !text[0].isLetter() -> pm.onWordCompleted()
            }
        }
        host.consumeSingleShift()
        host.updateSuggestions()
    }

    /**
     * Clipboard-Einfügen IMMER direkt ins Zielfeld (InputConnection) – der Editor
     * (Notes-Tab) fängt die Eingabe nicht ab. Nur der Editor-Load befüllt den Editor.
     */
    fun commitToApp(text: String, connection: InputConnection?) {
        host.haptic()
        runCatching { connection?.commitText(text, 1) }
        host.consumeSingleShift()
    }

    fun deleteLastWord() {
        host.haptic()
        host.inputRouter?.deleteWord()
        host.predictionManager?.reset()
        host.updateSuggestions()
    }
}
