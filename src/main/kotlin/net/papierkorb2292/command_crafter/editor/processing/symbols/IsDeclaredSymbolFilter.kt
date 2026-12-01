package net.papierkorb2292.command_crafter.editor.processing.symbols

/**
 * Filters for symbol with at least one declaration
 */
object IsDeclaredSymbolFilter : SymbolDeclarationFilter {
    override fun canUse(
        uri: String,
        location: SymbolLocationMap.SymbolLocation<SymbolDocInfo>,
    ): Boolean = true
}