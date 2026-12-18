package net.papierkorb2292.command_crafter.editor.processing.symbols

interface SymbolLocationFilter {
    fun canUseDeclaration(uri: String, location: SymbolLocationMap.SymbolLocation<SymbolDocInfo>): Boolean
    fun canUseReference(uri: String, location: SymbolLocationMap.SymbolLocation<Nothing?>): Boolean
}