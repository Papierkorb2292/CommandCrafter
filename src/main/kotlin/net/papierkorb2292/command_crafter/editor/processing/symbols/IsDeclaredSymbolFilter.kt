package net.papierkorb2292.command_crafter.editor.processing.symbols

/**
 * Filters for symbol with at least one declaration
 */
object IsDeclaredSymbolFilter : SymbolLocationFilter {
    override fun canUseDeclaration(
        uri: String,
        location: SymbolLocationMap.SymbolLocation<SymbolDocInfo>,
    ): Boolean = true

    override fun canUseReference(
        uri: String,
        location: SymbolLocationMap.SymbolLocation<Nothing?>,
    ): Boolean = false
}