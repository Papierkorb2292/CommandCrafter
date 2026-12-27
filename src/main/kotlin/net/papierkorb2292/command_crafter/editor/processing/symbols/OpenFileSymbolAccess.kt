package net.papierkorb2292.command_crafter.editor.processing.symbols

import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import net.papierkorb2292.command_crafter.editor.processing.helper.ActualSyntaxNode
import org.eclipse.lsp4j.Hover
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.*
import java.util.concurrent.CompletableFuture
import kotlin.jvm.optionals.getOrNull

class OpenFileSymbolAccess(
    private val uri: String,
    private val environmentSymbols: ImmutableSymbolAccess,
    val fileSymbols: SymbolManager = SymbolManager()
) : ImmutableSymbolAccess {


    override fun <TKey> getKeys(type: SymbolType<TKey>, filter: SymbolLocationFilter?): List<TKey> =
        // We can assume that fileSymbols only contains symbols from the current file, so we don't need to filter them by file path
        fileSymbols.getKeys(type, filter) + environmentSymbols.getKeys(type, OutsideFileLocationFilter(uri, filter))

    override fun <TKey, TResult> querySymbol(
        type: SymbolType<TKey>,
        key: TKey,
        filter: SymbolLocationFilter?,
        default: TResult,
        query: (ImmutableSymbol) -> TResult
    ): TResult {
        // Result is wrapped in an Optional to distinguish between missing symbols or the query returning null
        val outsideFileFilter = OutsideFileLocationFilter(uri, filter)
        val optional = fileSymbols.querySymbol(type, key, filter) { fileSymbol ->
            environmentSymbols.querySymbol(type, key, outsideFileFilter) { environmentSymbol ->
                Optional.ofNullable(query(CombinedSymbol(fileSymbol, environmentSymbol)))
            } ?: Optional.ofNullable(query(fileSymbol))
        } ?: environmentSymbols.querySymbol(type, key, outsideFileFilter) { environmentSymbol ->
            Optional.ofNullable(query(environmentSymbol))
        } ?: Optional.ofNullable(default)
        @Suppress("UNCHECKED_CAST") // The only case where optional is empty is when the query returned null or the default is null, in which case TResult is nullable
        return optional.getOrNull() as TResult
    }

    class CombinedSymbol(
        private val fileSymbol: ImmutableSymbol,
        private val environmentSymbol: ImmutableSymbol,
    ) : ImmutableSymbol {
        override fun getDefinition(originSelectionRange: Range?): CompletableFuture<ActualSyntaxNode.Definition> =
            fileSymbol.getDefinition(originSelectionRange).thenCombine(environmentSymbol.getDefinition(originSelectionRange)) { fileDef, envDef ->
                // Combine the two definitions into one
                if(!fileDef.isTargetAbsolute || !envDef.isTargetAbsolute)
                    throw IllegalStateException("Symbol definition was expected to be absolute")
                val combinedLocations = mutableListOf<LocationLink>()
                combinedLocations.addAll(fileDef.location.right ?: throw IllegalStateException("Symbol definition was expected to consist of LocationLinks"))
                combinedLocations.addAll(envDef.location.right ?: throw IllegalStateException("Symbol definition was expected to consist of LocationLinks"))
                ActualSyntaxNode.Definition(Either.forRight(combinedLocations), true)
            }

        override fun getHover(languageServer: MinecraftLanguageServer): CompletableFuture<Hover>? =
            fileSymbol.getHover(languageServer) ?: environmentSymbol.getHover(languageServer)

        override fun getAnyWorkspaceDocInfo(uri: String): SymbolDocInfo? =
            fileSymbol.getAnyWorkspaceDocInfo(uri) ?: environmentSymbol.getAnyWorkspaceDocInfo(uri)
    }

    class OutsideFileLocationFilter(
        private val filePath: String,
        private val delegate: SymbolLocationFilter?,
    ) : SymbolLocationFilter {
        override fun canUseDeclaration(uri: String, location: SymbolLocationMap.SymbolLocation<SymbolDocInfo>): Boolean {
            // Always allow declarations through the existence of a file, which is required for recursive references, since the file's local symbols won't
            // include the symbol that is declared through the file's existence. It is only declared in the environment symbols but the uri matches
            return location.extraInfo.isDeclaredThroughExistenceOfFile
                    || filePath != uri && (delegate == null || delegate.canUseDeclaration(uri, location))
        }

        override fun canUseReference(
            uri: String,
            location: SymbolLocationMap.SymbolLocation<Nothing?>,
        ): Boolean {
            return filePath != uri && (delegate == null || delegate.canUseReference(uri, location))
        }
    }
}