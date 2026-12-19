package net.papierkorb2292.command_crafter.editor.processing.symbols

import net.papierkorb2292.command_crafter.editor.processing.DiagnosticDataAdapter
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import org.eclipse.lsp4j.Diagnostic

interface ImmutableSymbolAccess {
    /**
     * Returns a copied list to avoid race conditions.
     */
    fun <TKey> getKeys(type: SymbolType<TKey>, filter: SymbolLocationFilter? = null): List<TKey>

    /**
     * The query callback is synced to avoid race conditions. The symbol's state must only be used inside the callback.
     */
    fun <TKey, TResult> querySymbol(type: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter?, default: TResult, query: (ImmutableSymbol) -> TResult): TResult

    object Dummy : ImmutableSymbolAccess {
        override fun <TKey> getKeys(type: SymbolType<TKey>, filter: SymbolLocationFilter?): List<TKey> = emptyList()
        override fun <TKey, TResult> querySymbol(type: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter?, default: TResult, query: (ImmutableSymbol) -> TResult): TResult = default
    }
}

fun <TKey, TResult> ImmutableSymbolAccess.querySymbol(type: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter?, query: (ImmutableSymbol) -> TResult): TResult? =
    querySymbol(type, key, filter, null, query)

fun <TKey> ImmutableSymbolAccess.symbolExists(type: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter? = null): Boolean =
    querySymbol(type, key, filter, false) { true }

fun ImmutableSymbolAccess.markUnknownSymbols(
    analyzingResult: AnalyzingResult,
): List<Diagnostic> {
    val diagnostics = mutableListOf<Diagnostic>()
    for(symbolNode in analyzingResult.symbolNodes) {
        if(symbolNode.kind != SymbolKind.Reference)
            continue
        if(symbolNode.symbolExists(this, IsDeclaredSymbolFilter)) {
            // Symbol exists and has declarations
            continue
        }
        if(symbolNode.errorInfo == null)
            continue
        diagnostics += Diagnostic().apply {
            range = symbolNode.locationInfo.range
            val errorInfo = symbolNode.errorInfo
            message = errorInfo.message.string
            severity = errorInfo.severity

            symbolNode.addMissingSymbolInfoToDiagnostic(DiagnosticDataAdapter(this))
        }
    }
    return diagnostics
}