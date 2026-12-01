package net.papierkorb2292.command_crafter.editor.processing

import com.google.gson.JsonObject
import net.minecraft.resources.Identifier
import net.papierkorb2292.command_crafter.editor.processing.symbols.SymbolType
import org.eclipse.lsp4j.Diagnostic

/**
 * Util to read or write a diagnostic's data as a JsonObject.
 */
class DiagnosticDataAdapter(
    diagnostic: Diagnostic
) {
    companion object {
        val MISSING_SYMBOL_INFO_KEY = "missingSymbol"
        val SYMBOL_TYPE_KEY = "type"
        val PACK_CONTENT_FILE_TYPE_NAME = "PackContentFileType"
        val PACK_CONTENT_FILE_TYPE_INFO = "packContentFileType"
        val SYMBOL_KEY_KEY = "key"
    }

    init {
        if(diagnostic.data !is JsonObject)
            diagnostic.data = JsonObject()
    }

    private val raw: JsonObject = diagnostic.data as JsonObject

    fun <TKey> addMissingSymbolInfo(type: SymbolType<TKey>, key: TKey) {
        raw.add(MISSING_SYMBOL_INFO_KEY, JsonObject().apply {
            if(type is PackContentFileType) {
                addProperty(SYMBOL_TYPE_KEY, PACK_CONTENT_FILE_TYPE_NAME)
                addProperty(PACK_CONTENT_FILE_TYPE_INFO, type.contentTypePath)
                addProperty(SYMBOL_KEY_KEY, key.toString()) // key is an Identifier here
            }
        })
    }

    fun getMissingSymbolInfo(): MissingSymbolInfo<*>? {
        val missingSymbolInfo = raw.getAsJsonObject(MISSING_SYMBOL_INFO_KEY) ?: return null
        val typeName = missingSymbolInfo.get(SYMBOL_TYPE_KEY)?.asString ?: return null
        if(typeName == PACK_CONTENT_FILE_TYPE_NAME) {
            val contentTypePath = missingSymbolInfo.get(PACK_CONTENT_FILE_TYPE_INFO)?.asString ?: return null
            val packContentType = PackContentFileType.types[contentTypePath] ?: return null
            val keyString = missingSymbolInfo.get(SYMBOL_KEY_KEY)?.asString ?: return null
            val key = Identifier.tryParse(keyString) ?: return null
            return MissingSymbolInfo(packContentType, key)
        }
        return null
    }

    data class MissingSymbolInfo<TKey>(
        val type: SymbolType<TKey>,
        val key: TKey
    )
}