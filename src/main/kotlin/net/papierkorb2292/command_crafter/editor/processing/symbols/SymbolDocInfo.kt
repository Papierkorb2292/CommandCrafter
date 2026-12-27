package net.papierkorb2292.command_crafter.editor.processing.symbols

class SymbolDocInfo(
    var isDeclaredThroughExistenceOfFile: Boolean,
    var documentation: String? = null
) {
    fun copy(): SymbolDocInfo = SymbolDocInfo(isDeclaredThroughExistenceOfFile, documentation)
}