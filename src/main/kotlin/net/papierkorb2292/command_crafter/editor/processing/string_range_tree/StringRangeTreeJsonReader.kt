package net.papierkorb2292.command_crafter.editor.processing.string_range_tree

import com.google.gson.*
import com.google.gson.internal.LazilyParsedNumber
import com.google.gson.internal.Streams
import com.google.gson.stream.JsonWriter
import com.mojang.brigadier.context.StringRange
import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import net.papierkorb2292.command_crafter.editor.VSCodeCommandLibrary
import net.papierkorb2292.command_crafter.editor.processing.StreamCompletionItemProvider
import net.papierkorb2292.command_crafter.editor.processing.codecmod.ExtraDecoderBehavior
import net.papierkorb2292.command_crafter.editor.processing.helper.createCursorMapperForEscapedCharacters
import net.papierkorb2292.command_crafter.editor.processing.helper.filterCompletionTrigger
import net.papierkorb2292.command_crafter.helper.memoizeLast
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader
import net.papierkorb2292.command_crafter.parser.FileMappingInfo
import net.papierkorb2292.command_crafter.string_range_gson.JsonReader
import net.papierkorb2292.command_crafter.string_range_gson.JsonToken
import net.papierkorb2292.command_crafter.string_range_gson.Strictness
import org.eclipse.lsp4j.CompletionItemKind
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.io.StringWriter
import java.util.*
import kotlin.math.max

class StringRangeTreeJsonReader(private val jsonReaderProvider: () -> JsonReader) {

    constructor(stringReader: Reader): this({ JsonReader(stringReader) })

    @Throws(IOException::class)
    private fun tryBeginNesting(`in`: JsonReader, peeked: JsonToken): JsonElement? {
        return when(peeked) {
            JsonToken.BEGIN_ARRAY -> {
                `in`.beginArray()
                JsonArray()
            }

            JsonToken.BEGIN_OBJECT -> {
                `in`.beginObject()
                JsonObject()
            }

            else -> null
        }
    }

    /** Reads a [JsonElement] which cannot have any nested elements  */
    @Throws(IOException::class)
    private fun readTerminal(`in`: JsonReader, peeked: JsonToken): JsonElement {
        return when(peeked) {
            JsonToken.STRING -> JsonPrimitive(`in`.nextString())
            JsonToken.NUMBER -> {
                val number = `in`.nextString()
                JsonPrimitive(LazilyParsedNumber(number))
            }

            JsonToken.BOOLEAN -> JsonPrimitive(`in`.nextBoolean())
            JsonToken.NULL -> {
                `in`.nextNull()
                @Suppress("DEPRECATION")
                JsonNull() // Not using JsonNull.INSTANCE, because StringRangeTree requires each node to be a unique instance
            }

            // When read(JsonReader) is called with JsonReader in invalid state
            else -> throw IllegalStateException("Unexpected token: $peeked")
        }
    }

    /** Reads a [JsonElement] which cannot have any nested elements and that is the only
     * node in the input reader such that this method can immediately build a StringRangeTree
     * for it.*/
    @Throws(IOException::class)
    private fun readOnlyTerminal(`in`: JsonReader, peeked: JsonToken, startPos: Int, builder: StringRangeTree.Builder<JsonElement>): StringRangeTree<JsonElement> {
        val terminal = readTerminal(`in`, peeked)
        builder.addNode(terminal, StringRange(startPos, `in`.absolutePos), 0)
        return builder.build(terminal)
    }

    fun read(strictness: Strictness = Strictness.STRICT, allowMalformed: Boolean = false): StringRangeTree<JsonElement> {
        val `in` = jsonReaderProvider()
        `in`.strictness = strictness
        val builder = StringRangeTree.Builder<JsonElement>()

        var current: JsonElement
        val startAbsolutePos = `in`.absolutePos
        var nestedStartPos: Int
        var nestedAllowedStartPos: Int
        var peeked: JsonToken
        try {
            peeked = `in`.peek()

            nestedStartPos = startAbsolutePos
            nestedAllowedStartPos = 0

            current = tryBeginNesting(`in`, peeked)
                ?: return readOnlyTerminal(`in`, peeked, startAbsolutePos, builder)
        } catch(e: Throwable) {
            if(!allowMalformed || e !is IOException && e !is IllegalStateException) {
                throw e
            }
            @Suppress("DEPRECATION")
            current = JsonNull()
            builder.addNode(current, StringRange(startAbsolutePos, `in`.absolutePos), startAbsolutePos)
            return builder.build(current)
        }

        builder.addNodeOrder(current)
        if(current is JsonArray)
            builder.addTypeHint(current, StringRangeTree.NodeTypeHint.LIST)

        val stack: Deque<ReaderStackEntry> = ArrayDeque()

        try {
            while(true) {
                while(true) {
                    try {
                        if(!`in`.hasNext()) {
                            if(current is JsonArray && current.size() == 0 || current is JsonObject && current.size() == 0) {
                                builder.addRangeBetweenInternalNodeEntries(current, StringRange(`in`.absoluteEntryEndPos, max(`in`.absoluteValueStartPos, `in`.absoluteEntryEndPos)))
                            }
                            break
                        }
                    } catch(e: Throwable) {
                        if(!allowMalformed || e !is IOException && e !is IllegalStateException) {
                            throw e
                        }
                        `in`.pos = max(`in`.pos - 1, 0) // There probably was a nextNonWhitespace call, which could've skipped ',' or ';' or '}'
                        val entryEnd = `in`.absoluteEntryEndPos
                        `in`.skipEntry()
                        if(`in`.peek() == JsonToken.END_DOCUMENT)
                            continue
                        val rangeEnd =
                            if(`in`.peek() == JsonToken.END_ARRAY || `in`.peek() == JsonToken.END_OBJECT) `in`.absolutePos - 1
                            else `in`.absolutePos
                        builder.addRangeBetweenInternalNodeEntries(current, StringRange(entryEnd, rangeEnd))
                        continue
                    }
                    builder.addRangeBetweenInternalNodeEntries(current, StringRange(`in`.absoluteEntryEndPos, `in`.absoluteValueStartPos))

                    var name: String? = null
                    // Name is only used for JSON object members
                    if(current is JsonObject) {
                        name = `in`.nextName()
                        builder.addMapKeyRange(current, JsonPrimitive(name), StringRange(`in`.absoluteValueStartPos, `in`.absolutePos))
                    }

                    var isNesting: Boolean
                    var value: JsonElement?

                    var valueStartPos: Int = -1
                    var valueEndPos: Int
                    try {
                        peeked = `in`.peek()
                        valueStartPos = `in`.absoluteValueStartPos
                        value = tryBeginNesting(`in`, peeked)
                        isNesting = value != null

                        if(value == null) {
                            value = readTerminal(`in`, peeked)
                        }

                        valueEndPos = `in`.absolutePos
                    } catch(e: Throwable) {
                        if(!allowMalformed || e !is IOException && e !is IllegalStateException) {
                            throw e
                        }
                        @Suppress("DEPRECATION")
                        value = JsonNull()
                        builder.addPlaceholderNode(value)
                        isNesting = false
                        `in`.pos = max(`in`.pos - 1, 0) // There probably was a nextNonWhitespace call, which could've skipped ',' or ';' or '}' or ']'

                        if(valueStartPos == -1) {
                            // Placeholders for completely missing values should be placed right at the end of the entry
                            valueStartPos = `in`.absolutePos
                            `in`.skipEntry()
                            if(`in`.absolutePos > valueStartPos)
                                valueStartPos = `in`.absolutePos - 1
                            valueEndPos = valueStartPos
                        } else {
                            valueEndPos = `in`.absolutePos
                            `in`.skipEntry()
                            if(`in`.absolutePos > valueEndPos)
                                valueEndPos = `in`.absolutePos - 1
                        }
                    }

                    builder.addChild(current, value)
                    if(current is JsonArray) {
                        current.add(value)
                    } else {
                        (current as JsonObject).add(name, value)
                    }

                    if(isNesting) {
                        stack.addLast(ReaderStackEntry(current, nestedStartPos, nestedAllowedStartPos))
                        nestedStartPos = `in`.absoluteValueStartPos
                        nestedAllowedStartPos = `in`.absoluteValueStartPosBeforeWhitespace
                        current = value!!
                        builder.addNodeOrder(current)
                        if(current is JsonArray)
                            builder.addTypeHint(current, StringRangeTree.NodeTypeHint.LIST)
                    } else {
                        // There could have been an error thrown between assigning the two, which would cause the latter to be ahead of the former
                        builder.addNode(value!!, StringRange(valueStartPos, valueEndPos), `in`.absoluteValueStartPosBeforeWhitespace)
                    }
                }

                // End current element
                if(current is JsonArray) {
                    `in`.endArray()
                } else {
                    `in`.endObject()
                }
                builder.addNode(current, StringRange(nestedStartPos, `in`.absolutePos), nestedAllowedStartPos)

                if(stack.isEmpty()) {
                    return builder.build(current)
                } else {
                    // Continue with enclosing element
                    stack.removeLast().apply {
                        current = element
                        nestedStartPos = startPos
                        nestedAllowedStartPos = allowedStartPos
                    }
                }
            }
        } catch(e: Throwable) {
            if(!allowMalformed || e !is IOException && e !is IllegalStateException) {
                throw e
            }
            for(entry in stack)
                builder.addNode(entry.element, StringRange(entry.startPos, `in`.absolutePos), entry.allowedStartPos)
            builder.addNode(current, StringRange(nestedStartPos, `in`.absolutePos), nestedAllowedStartPos)
            return builder.build(stack.peekFirst()?.element ?: current)
        }
    }

    private data class ReaderStackEntry(val element: JsonElement, val startPos: Int, val allowedStartPos: Int)

    class StringRangeTreeSuggestionResolver(private val readerProvider: () -> Reader) : StringRangeTree.SuggestionResolver<JsonElement> {

        constructor(directiveReader: DirectiveStringReader<*>): this({ directiveReader.copy().asReader() })
        constructor(inputString: String): this({ StringReader(inputString) })

        // For now this simple formatting style is enough. Maybe add formatting options to `Suggestion` later if needed
        private val formattingStyle = FormattingStyle.COMPACT.withSpaceAfterSeparators(true)

        private val keyEndParser = { suggestionRange: StringRange ->
            val inputReader = readerProvider()
            inputReader.skip(suggestionRange.end.toLong())
            val jsonReader = JsonReader(inputReader)
            jsonReader.strictness = Strictness.LENIENT
            jsonReader.stack[0] = 3 // EMPTY_OBJECT
            try {
                jsonReader.nextName()
                try {
                    // Skip ':'
                    val c = jsonReader.nextNonWhitespace(true)
                    if(c == ':'.code) {
                        // Skip whitespace after ':'
                        jsonReader.nextNonWhitespace(true)
                    }
                    jsonReader.pos--
                } catch(ignored: Exception) { }
            } catch(e: Exception) {
                jsonReader.pos--
            }
            suggestionRange.end + max(jsonReader.absolutePos, 0)
        }.memoizeLast()

        override fun resolveNodeSuggestion(
            suggestionProviders: Collection<ExtraDecoderBehavior.PossibleValue.Provider<JsonElement>>,
            tree: StringRangeTree<JsonElement>,
            node: JsonElement,
            suggestionRange: StringRange,
            mappingInfo: FileMappingInfo,
        ): StringRangeTree.ResolvedSuggestion {
            val replaceEnd = tree.ranges[node]!!.end
            return StringRangeTree.ResolvedSuggestion(
                replaceEnd,
                StreamCompletionItemProvider(
                    suggestionRange.end,
                    { replaceEnd },
                    mappingInfo,
                    CompletionItemKind.Value
                ) {
                    suggestionProviders.stream().flatMap { it.getValue() }.distinct().map { suggestion ->
                        val stringWriter = StringWriter()
                        val jsonWriter = JsonWriter(stringWriter)
                        jsonWriter.formattingStyle = formattingStyle
                        Streams.write(suggestion.element, jsonWriter)
                        val baseString = stringWriter.toString()
                        StreamCompletionItemProvider.Completion(baseString, completionModifier = { completion ->
                            if(suggestion.element is JsonObject && suggestion.element.isEmpty || suggestion.element is JsonArray && suggestion.element.isEmpty) {
                                // Must be done with a command instead of additionalTextEdit, because the latter would cause problems when the cursor is at the end of a line
                                // (and additionalTextEdit isn't meant to be used for completions at the cursor position)
                                completion.command = VSCodeCommandLibrary.moveCursorIntoNodeLeft
                            }
                            suggestion.completionModifier?.invoke(completion)
                        })
                    }
                }.filterCompletionTrigger(MinecraftLanguageServer.jsonCompletionTriggerCharacters)
            )
        }

        override fun resolveMapKeySuggestion(
            suggestionProviders: Collection<ExtraDecoderBehavior.PossibleValue.Provider<JsonElement>>,
            tree: StringRangeTree<JsonElement>,
            map: JsonElement,
            suggestionRange: StringRange,
            mappingInfo: FileMappingInfo,
        ): StringRangeTree.ResolvedSuggestion {
            val replaceEnd = keyEndParser(suggestionRange)
            return StringRangeTree.ResolvedSuggestion(
                replaceEnd,
                StreamCompletionItemProvider(
                    suggestionRange.end,
                    { replaceEnd },
                    mappingInfo,
                    CompletionItemKind.Property
                ) {
                    val existingKeys = tree.mapKeyRanges.getOrElse(map, ::emptyList).asSequence()
                        .filter { it.second.start != suggestionRange.end } // Allow suggesting the key that the cursor is at
                        .map { it.first }
                        .toSet()
                    suggestionProviders.stream().flatMap { it.getValue() }.distinct()
                        .filter { it.element !in existingKeys }
                        .map { suggestion ->
                            val element = suggestion.element
                            val key = if(element.isJsonPrimitive) element.asString else element.toString()
                            val escapedKey = JsonPrimitive(key).toString()
                            StreamCompletionItemProvider.Completion("$escapedKey:", key, suggestion.completionModifier)
                        }
                }.filterCompletionTrigger(MinecraftLanguageServer.jsonCompletionTriggerCharacters)
            )
        }
    }

    class StringContentGetter(val tree: StringRangeTree<JsonElement>, val input: String): StringContent.StringContentGetter<JsonElement> {
        companion object {
            fun getStringContent(node: JsonElement, input: String, range: StringRange): StringContent? {
                if(node !is JsonPrimitive || !node.isString)
                    return null
                val firstChar = input[range.start]
                val isQuoted = firstChar == '"' || firstChar == '\''
                val sourceString =
                    if(isQuoted)
                    // If the string is missing content and end quotes, end-1 will be before start+1
                        if(range.end - 1 > range.start)
                            input.substring(range.start + 1, range.end - 1)
                        else
                            input.substring(range.start + 1, range.end)
                    else
                        input.substring(range.start, range.end)
                return StringContent(
                    node.asString,
                    createCursorMapperForEscapedCharacters(sourceString, range.start + 1),
                    if(isQuoted) StringEscaper.escapeForQuotes(firstChar.toString()) else StringEscaper.Identity
                )
            }
        }

        override fun getStringContent(node: JsonElement): StringContent? =
            getStringContent(node, input, tree.ranges[node]!!)
    }
}