package net.papierkorb2292.command_crafter.editor.processing.symbols

import org.eclipse.lsp4j.Range

data class SymbolFileInfo(
    val fileExtension: String,
    val analyzeMode: SymbolAnalyzeMode,
    /**
     * The default text inserted into symbol files created through a code action meant to resolve missing symbol errors. If null, no code action will be offered for this symbol type.
     * Also sets the Range that is selected when opening the file (note that the range is zero-based)
     */
    val codeActionCreationText: Pair<String, Range>?,
)
