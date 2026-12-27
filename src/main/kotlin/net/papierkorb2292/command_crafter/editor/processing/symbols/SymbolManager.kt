package net.papierkorb2292.command_crafter.editor.processing.symbols

class SymbolManager : ImmutableSymbolAccess {
    private val symbolRegistries: MutableMap<SymbolType<*>, SymbolRegistry<*>> = mutableMapOf()

    private fun <TKey> getRegistry(symbolType: SymbolType<TKey>): SymbolRegistry<TKey> {
        @Suppress("UNCHECKED_CAST")
        return symbolRegistries.getOrPut(symbolType) { SymbolRegistry<TKey>() } as SymbolRegistry<TKey>
    }

    @Synchronized
    fun <TKey> modifyRegistry(symbolType: SymbolType<TKey>, modifier: (SymbolRegistry<TKey>) -> Unit) {
        modifier(getRegistry(symbolType))
    }

    @Synchronized
    override fun <TKey> getKeys(type: SymbolType<TKey>, filter: SymbolLocationFilter?): List<TKey> =
        getRegistry(type).getKeys(filter).toList()

    @Synchronized
    override fun <TKey, TResult> querySymbol(type: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter?, default: TResult, query: (ImmutableSymbol) -> TResult): TResult =
        getRegistry(type).getSymbolOrNull(key, filter)?.let { query(it) } ?: default

    /**
     * Adds all files that declare or reference a symbol to [dirtySet]
     */
    @Synchronized
    fun <TKey> markRelatedFilesDirty(type: SymbolType<TKey>, key: TKey, dirtySet: MutableSet<String>, filter: SymbolLocationFilter?) {
        // Don't pass filter here, since we have to check it afterward anyway
        val symbol = getRegistry(type).getSymbolOrNull(key, null) ?: return
        if(filter == null) {
            dirtySet += symbol.declarations.workspaceLocations.keys
            dirtySet += symbol.references.workspaceLocations.keys
            return
        }
        dirtySet += symbol.declarations.workspaceLocations.filter { (uri, locations) ->
            locations.any { location -> filter.canUseDeclaration(uri, location) }
        }.keys
        dirtySet += symbol.references.workspaceLocations.filter { (uri, locations) ->
            locations.any { location -> filter.canUseReference(uri, location) }
        }.keys
    }

    @Synchronized
    fun bind(uri: String, visitable: SymbolLocationVisitable, dirtySet: MutableSet<String>? = null) {
        visitable.visitSymbols(object : SymbolLocationVisitable.SymbolLocationVisitor {
            override fun <TKey, TKindInfo> acceptSymbolLocation(
                type: SymbolType<TKey>,
                symbolKey: TKey,
                kind: SymbolKind<TKindInfo>,
                location: SymbolLocationMap.SymbolLocation<TKindInfo>,
            ) {
                getRegistry(type)
                    .getOrCreateSymbol(symbolKey)
                    .getSymbolLocations(kind)
                    .workspaceLocations
                    .getOrPut(uri) { mutableListOf() }
                    .add(location)

                if(dirtySet != null)
                    markRelatedFilesDirty(type, symbolKey, dirtySet, null)
            }
        })
    }

    @Synchronized
    fun unbind(uri: String, visitable: SymbolLocationVisitable, dirtySet: MutableSet<String>? = null) {
        visitable.visitSymbols(object : SymbolLocationVisitable.SymbolLocationVisitor {
            override fun <TKey, TKindInfo> acceptSymbolLocation(
                type: SymbolType<TKey>,
                symbolKey: TKey,
                kind: SymbolKind<TKindInfo>,
                location: SymbolLocationMap.SymbolLocation<TKindInfo>,
            ) {
                val registry = getRegistry(type)
                val symbol = registry.getSymbolOrNull(symbolKey) ?: return
                symbol.getSymbolLocations(kind)
                    .workspaceLocations
                    .remove(uri)
                registry.tryRemoveEmptySymbol(symbolKey)

                if(dirtySet != null)
                    markRelatedFilesDirty(type, symbolKey, dirtySet, null)
            }
        })
    }
}