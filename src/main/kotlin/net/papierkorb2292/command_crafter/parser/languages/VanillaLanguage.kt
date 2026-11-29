package net.papierkorb2292.command_crafter.parser.languages

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.ImmutableStringReader
import com.mojang.brigadier.ParseResults
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.context.*
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import com.mojang.datafixers.util.Either
import com.mojang.serialization.Codec
import com.mojang.serialization.Decoder
import com.mojang.serialization.JsonOps
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.ParseBox
import net.minecraft.commands.ParseContext
import net.minecraft.commands.arguments.SerializableArgument
import net.minecraft.commands.arguments.item.FunctionArgument
import net.minecraft.commands.execution.tasks.BuildContexts
import net.minecraft.commands.functions.CommandParser
import net.minecraft.commands.functions.FunctionBuilder
import net.minecraft.commands.functions.MacroFunction
import net.minecraft.commands.functions.StringTemplate
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.*
import net.minecraft.core.registries.Registries
import net.minecraft.nbt.EndTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.nbt.TagParser
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.tags.TagEntry
import net.minecraft.tags.TagKey
import net.minecraft.util.StringRepresentable
import net.minecraft.util.StringUtil
import net.minecraft.util.Util
import net.minecraft.util.parsing.packrat.ParseState
import net.minecraft.util.parsing.packrat.Rule
import net.minecraft.util.parsing.packrat.Suggestion
import net.minecraft.util.parsing.packrat.commands.CommandParserState
import net.papierkorb2292.command_crafter.CommandCrafter
import net.papierkorb2292.command_crafter.editor.debugger.helper.plus
import net.papierkorb2292.command_crafter.editor.debugger.helper.withExtension
import net.papierkorb2292.command_crafter.editor.debugger.server.breakpoints.BreakpointCondition
import net.papierkorb2292.command_crafter.editor.debugger.server.breakpoints.BreakpointConditionParser
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.FunctionDebugInformation
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.FunctionElementDebugInformation
import net.papierkorb2292.command_crafter.editor.debugger.server.functions.tags.FunctionTagDebugHandler
import net.papierkorb2292.command_crafter.editor.processing.*
import net.papierkorb2292.command_crafter.editor.processing.command_arguments.CommandArgumentAnalyzerService
import net.papierkorb2292.command_crafter.editor.processing.command_arguments.ResourceOrIdArgumentAnalyzer
import net.papierkorb2292.command_crafter.editor.processing.helper.*
import net.papierkorb2292.command_crafter.editor.processing.partial_id_autocomplete.CompletionItemsPartialIdGenerator
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.*
import net.papierkorb2292.command_crafter.helper.*
import net.papierkorb2292.command_crafter.mixin.editor.CommandBoxAccessor
import net.papierkorb2292.command_crafter.mixin.parser.ParseBoxResultAccessor
import net.papierkorb2292.command_crafter.parser.*
import net.papierkorb2292.command_crafter.parser.helper.*
import net.papierkorb2292.command_crafter.parser.number_provider.TermNumberProvider
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.Position
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.stream.Collectors
import kotlin.math.max
import kotlin.math.min
import net.papierkorb2292.command_crafter.mixin.editor.debugger.FunctionBuilderAccessor as FunctionBuilderAccessor_Debug
import net.papierkorb2292.command_crafter.mixin.parser.FunctionBuilderAccessor as FunctionBuilderAccessor_Parser
import org.eclipse.lsp4j.jsonrpc.messages.Either as JsonRPCEither

data class VanillaLanguage(val easyNewLine: Boolean = false, val inlineResources: Boolean = false, val noBuildCheck: Boolean = false) : Language {
    init {
        if(noBuildCheck && (easyNewLine || inlineResources)) {
            throw IllegalArgumentException("Vanilla language can't enable easyNewLine or inlineResources if noBuildCheck is used")
        }
    }

    override fun parseToVanilla(
        reader: DirectiveStringReader<RawZipResourceCreator>,
        resource: RawResource,
    ) {
        if(noBuildCheck) {
            while(skipToNextCommandNoBuildCheck(reader)) {
                resource.content += Either.left(reader.readLine() + '\n')
            }
            return
        }
        while(skipToNextCommand(reader)) {
            if (LanguageManager.readDocComment(reader) != null)
                continue
            throwIfSlashPrefix(reader, reader.currentLine)
            if(reader.canRead() && reader.peek() == '$') {
                val macro = readMacro(reader, easyNewLine)
                //For validation
                FunctionBuilderAccessor_Parser.init<CommandSourceStack>().addMacro(
                    macro, reader.currentLine
                )

                resource.content += Either.left("$${macro}\n")
            } else {
                if(!easyNewLine)
                    reader.convertInputToEscapedMultiline()

                // Override the parser to get the parse results through a mixin without it being unwrapped. The normal error handling wouldn't work with the new syntax
                // Also lets us use the same ParseContext to stringify the command
                reader.resourceCreator.parserProvider.create(reader.resourceCreator.functionId).use { parser -> parser.parseWithCallbackOverride(reader) { parseBox, context ->
                    @Suppress("UNCHECKED_CAST") // This cast also happens in ParseBox.Result.unpack
                    val parsed = parseCommand(reader, parseBox, context) as ParseResults<CommandSourceStack>
                    reader.disableEscapedMultiline()
                    val string = parsed.reader.string
                    val contextChain = ContextChain.tryFlatten(parsed.context.build(string))
                    if(contextChain.isEmpty) {
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().createWithContext(parsed.reader)
                    }
                    CommandBoxAccessor.callRunWithParseContext({
                        writeCommand(parsed, resource, reader)
                    }, context)
                } }
            }
            if(reader.canRead(0) && reader.peek(-1) != '\n') {
                reader.checkEndLanguage()
                return
            }
        }
    }

    override fun analyze(
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
        result: AnalyzingResult,
    ) {
        fun advanceToParseResults(parseResults: ParseResults<*>, reader: DirectiveStringReader<*>) {
            parseResults.reader.run {
                if(this is DirectiveStringReader<*>) {
                    reader.copyFrom(this)
                    if(this !== reader)
                        toCompleted()
                }
            }
        }

        var previousTextWasCommand = false
        while(skipToNextCommandAndAnalyze(reader, result, !easyNewLine || !previousTextWasCommand)) {
            if(reader.resourceCreator.shouldStop())
                return
            if(LanguageManager.readAndAnalyzeDocComment(reader, result) != null) {
                previousTextWasCommand = false
                continue
            }
            previousTextWasCommand = true
            try {
                if (reader.canRead() && reader.peek() == '/') {
                    if (reader.canRead(2) && reader.peek(1) == '/') {
                        throw DOUBLE_SLASH_EXCEPTION.createWithContext(reader)
                    }
                    val position = AnalyzingResult.getPositionFromCursor(reader.absoluteCursor, reader.fileMappingInfo)
                    result.diagnostics += Diagnostic(
                        Range(position, position.advance()),
                        "Unknown or invalid command on line \"${position.line + 1}\" (Do not use a preceding forwards slash.)"
                    )
                    reader.skip()
                }
                if(reader.canRead() && reader.peek() == '$') {
                    readAndAnalyzeMacroWithCache(reader)
                    continue
                }
                //Let command start at cursor 0, so completions don't overlap with suggestRootNode
                reader.cutReadChars()

                if(!easyNewLine)
                    reader.convertInputToEscapedMultiline()
                val parseResults = reader.resourceCreator.commandTree.suggestionBox.parse(reader, reader.resourceCreator.source)
                    .parseResults()
                advanceToParseResults(parseResults, reader)
                if(!easyNewLine) {
                    // Add back trimmed chars so suggestions are placed correctly
                    reader.disableTrimmingFromEscapedMultiline()
                }
                CommandBoxAccessor.callRunWithParseContext({
                    analyzeParsedCommand(parseResults, result, reader, NodeAnalyzingExecutor.Immediate)
                }, reader.resourceCreator.source)
                // Skip any spaces from disableTrimmingFromEscapedMultiline so they aren't interpreted as trailing data
                reader.skipSpaces()

                val exception = parseResults.exceptions.entries.maxByOrNull { it.value.cursor }
                if(exception != null)
                    throw exception.value
                if(easyNewLine) {
                    if (parseResults.context.range.isEmpty) {
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()
                            .createWithContext(parseResults.reader)
                    }
                } else if (reader.canRead() && reader.peek() != '\n' && !reader.scopeStack.element().closure.endsClosure(reader)) {
                    if(parseResults.context.range.isEmpty)
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()
                            .createWithContext(parseResults.reader)
                    throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument()
                        .createWithContext(parseResults.reader)
                }
                val string = parseResults.reader.string
                val contextChain = ContextChain.tryFlatten(parseResults.context.build(string))
                if(contextChain.isEmpty) {
                    throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand().createWithContext(parseResults.reader)
                }

                if(easyNewLine) {
                    if(!reader.canRead() || reader.scopeStack.element().closure.endsClosure(reader)) {
                        // Analyze last whitespace and then loop should end
                        continue
                    }
                    if (reader.peek() != '\n') {
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().createWithContext(reader)
                    } else reader.skip()
                } else {
                    reader.disableEscapedMultiline()
                    if(!reader.canRead() || reader.scopeStack.element().closure.endsClosure(reader)) {
                        // Analyze last whitespace and then loop should end
                        continue
                    }
                    reader.skip()
                }
            } catch(e: Exception) {
                val exceptionCursor = if (e is CursorAwareException && e.`command_crafter$getCursor`() != -1) {
                    val cursor = e.`command_crafter$getCursor`()
                    reader.cursor = max(reader.cursor, cursor)
                    cursor
                } else {
                    reader.cursor
                }
                reader.disableEscapedMultiline()
                val startPosition =
                    AnalyzingResult.getPositionFromCursor(reader.cursorMapper.mapToSource(reader.readSkippingChars + exceptionCursor), reader.fileMappingInfo)
                result.diagnostics += Diagnostic(
                    Range(
                        startPosition,
                        Position(startPosition.line, reader.lines[startPosition.line].length)
                    ),
                    e.message ?: e.toString(),
                    DiagnosticSeverity.Error,
                    null
                )

                while (true) {
                    if(!reader.canRead()) {
                        reader.checkEndLanguage()
                        return
                    }
                    if (reader.read() == '\n')
                        break
                }
            }
        }
    }

    private fun readAndAnalyzeMacroWithCache(
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
    ) {
        val parser = if(easyNewLine) TopLevelMacroParser.EASY_NEW_LINE else TopLevelMacroParser.VANILLA
        val macro = parser.parse(reader)

        // Get only the relevant lines for caching
        val relevantLines = AnalyzingResult.getLinesBetweenCursors(macro.absoluteRange.start, macro.absoluteRange.end, reader.fileMappingInfo)
        val input = AnalyzingResourceCreator.MacroInput(relevantLines, listOf(parser),
            isTemplate = true,
            hasTemplatePrefix = true,
            addMissingVariablesError = true,
            illegalChatCharactersSeverity = null,
        )
        analyzeMacroString(
            input,
            macro,
            IntList.intListOf(macro.absoluteRange.start),
            StringEscaper.Identity,
            null, // There is no cache, since this macro is new (modifications of existing macros are detected by AnalyzingResourceCreator)
            reader,
        )
    }

    override fun parseToCommands(
        reader: DirectiveStringReader<ParsedResourceCreator>,
        builder: FunctionBuilder<CommandSourceStack>,
    ): FunctionDebugInformation {
        val elementBreakpointParsers = mutableListOf<FunctionElementDebugInformation.FunctionElementProcessor>()
        while(skipToNextCommand(reader)) {
            if (LanguageManager.readDocComment(reader) != null)
                continue
            throwIfSlashPrefix(reader, reader.currentLine)
            if(reader.canRead() && reader.peek() == '$') {
                val startCursor = reader.absoluteCursor
                val startSkippedCharacters = reader.skippedChars
                builder.addMacro(
                    readMacro(reader, easyNewLine),
                    reader.currentLine,
                )
                val endCursorWithoutNewLine = reader.absoluteCursor - if(reader.canRead(0) && reader.peek(-1) == '\n') 1 else 0
                val macroLines = (builder as FunctionBuilderAccessor_Debug).macroEntries
                @Suppress("UNCHECKED_CAST")
                elementBreakpointParsers += FunctionElementDebugInformation.MacroElementProcessor(
                    macroLines.size - 1,
                    StringRange.between(startCursor, endCursorWithoutNewLine),
                    macroLines.last() as MacroFunction.MacroEntry<CommandSourceStack>,
                    reader.cursorMapper,
                    startSkippedCharacters
                )
                if(reader.canRead(0) && reader.peek(-1) != '\n')
                    break
                continue
            }
            if(!easyNewLine)
                reader.convertInputToEscapedMultiline()
            reader.resourceCreator.parserProvider.create(reader.resourceCreator.functionId).use { parser -> parser.parseWithCallbackOverride(reader) { parseBox, context ->
                @Suppress("UNCHECKED_CAST") // This cast also happens in ParseBox.Result.unpack
                val parsed = parseCommand(reader, parseBox, context) as ParseResults<CommandSourceStack>
                if(!easyNewLine) {
                    reader.disableEscapedMultiline()
                    reader.skipWhitespace()
                }
                val string = parsed.reader.string
                val contextChain = ContextChain.tryFlatten(parsed.context.build(string)).orElseThrow {
                    CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()
                        .createWithContext(parsed.reader)
                }
                elementBreakpointParsers += FunctionElementDebugInformation.CommandContextElementProcessor(contextChain.topContext)
                builder.addCommand(BuildContexts.Unbound(string, contextChain))
            } }
            if(reader.canRead(0) && reader.peek(-1) != '\n') {
                reader.checkEndLanguage() // Make sure to check if the scope ends here. Otherwise, LanguageManager will call the same language a second time
                break
            }
        }
        return reader.resourceCreator.run {
            @Suppress("UNCHECKED_CAST")
            FunctionElementDebugInformation(
                elementBreakpointParsers,
                reader,
                VanillaBreakpointConditionParser,
                functionId.withExtension(".mcfunction")
            ).also { debugInformation ->
                originResourceInfoSetEventStack.peek().invoke {
                    debugInformation.functionId = it.id
                    debugInformation.setFunctionStringRange(it.range)
                }
            }
        }
    }

    private fun parseCommand(reader: DirectiveStringReader<*>, parseBox: ParseBox, parseContext: ParseContext): ParseResults<ParseContext> {
        try {
            val parseResults = (parseBox.parse(reader, parseContext) as ParseBoxResultAccessor).parseResults
            val exceptions = parseResults.exceptions
            if (exceptions.isNotEmpty()) {
                throw exceptions.values.first()
            }
            parseResults.reader.run {
                if (this is DirectiveStringReader<*>) {
                    reader.copyFrom(this)
                    toCompleted()
                }
            }
            if(easyNewLine) {
                if (parseResults.context.range.isEmpty) {
                    throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownCommand()
                        .createWithContext(parseResults.reader)
                }
                reader.skipSpaces()
                if (reader.canRead() && reader.peek() != '\n') {
                    if (!reader.scopeStack.element().closure.endsClosure(reader))
                        throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().createWithContext(reader)
                } else reader.skip()
            } else {
                if (parseResults.reader.canRead()) {
                    throw Commands.getParseException(parseResults)!!
                }
            }
            return parseResults
        } catch (commandSyntaxException: CommandSyntaxException) {
            throw IllegalArgumentException("Whilst parsing command on line ${reader.currentLine}: ${commandSyntaxException.message}")
        }
    }

    private fun throwIfSlashPrefix(reader: StringReader, line: Int) {
        if (reader.peek() == '/') {
            reader.skip()
            require(reader.peek() != '/') { "Unknown or invalid command on line $line (if you intended to make a comment, use '#' not '//')" }
            val string2: String = reader.readUnquotedString()
            throw IllegalArgumentException("Unknown or invalid command on line $line (did you mean '$string2'? Do not use a preceding forwards slash.)")
        }
    }

    private fun skipToNextCommandNoBuildCheck(reader: DirectiveStringReader<*>): Boolean {
        @Suppress("ControlFlowWithEmptyBody")
        while(reader.endStatement(false) && reader.canRead() && reader.currentLanguage == this) { }
        return reader.canRead() && reader.currentLanguage == this
    }

    private fun skipToNextCommand(reader: DirectiveStringReader<*>): Boolean {
        do {
            reader.cutReadChars()
            reader.saveIndentation()
            while(reader.canRead() && reader.peek() == '\n') {
                reader.skip()
                reader.saveIndentation()
            }
        } while(reader.endStatement() && reader.canRead() && reader.currentLanguage == this)
        return reader.canRead() && reader.currentLanguage == this
    }

    private fun skipToNextCommandAndAnalyze(reader: DirectiveStringReader<AnalyzingResourceCreator>, result: AnalyzingResult, ignorePrevIndent: Boolean): Boolean {
        if(reader.cursor != 0 && reader.peek(-1) != '\n') {
            if(!reader.canRead()) {
                reader.checkEndLanguage()
                return false
            }
            reader.readLine()
        }
        var readDirective = false
        val prevCommandIndent = reader.currentIndentation
        while(true) {
            reader.cutReadChars()
            reader.saveIndentation()
            val whitespaceEnd = reader.cursor
            // Reset cursor such that endStatementAndAnalyze can add correct completions and doesn't cut away the whitespace
            reader.cursor = 0
            val suggestEnd = if(readDirective || ignorePrevIndent) whitespaceEnd else min(whitespaceEnd, prevCommandIndent)
            suggestRootNode(
                reader,
                StringRange(0, suggestEnd),
                result
            )
            val readNewDirective = reader.endStatementAndAnalyze(result, false)
            readDirective = readNewDirective || readDirective
            // Skip whitespace again if endStatement didn't read anything
            reader.cursor = max(reader.cursor, whitespaceEnd)
            if(!reader.canRead() || reader.currentLanguage != this)
                return false
            if(readNewDirective)
                // '\n' is already skipped
                continue
            if(reader.peek() != '\n')
                return true
            reader.skip()
        }
    }

    // Should be called while a ParseContext is present
    fun writeCommand(result: ParseResults<CommandSourceStack>, resource: RawResource, reader: DirectiveStringReader<RawZipResourceCreator>) {
        var contextBuilder = result.context
        var context = contextBuilder.build(result.reader.string)
        var addLeadingSpace = false
        val stringBuilder = StringBuilder()
        while(contextBuilder != null && context != null) {
            for (parsedNode in contextBuilder.nodes) {
                if (addLeadingSpace) {
                    stringBuilder.append(' ')
                } else {
                    addLeadingSpace = true
                }
                val node = parsedNode.node
                if (node is StringifiableCommandNode) {
                    for(part in node.`command_crafter$stringifyNode`(
                        context,
                        parsedNode.range,
                        DirectiveStringReader(
                            FileMappingInfo(listOf(StringifiableCommandNode.stringifyNodeFromStringRange(context, parsedNode.range))),
                            reader.resourceCreator
                        ).apply {
                            val scope = reader.scopeStack.peek()
                            scopeStack.addFirst(scope)
                            currentLanguage = scope.language
                        }
                    )) {
                        part.ifLeft {
                            stringBuilder.append(it)
                        }.ifRight {
                            resource.content += Either.left(stringBuilder.toString())
                            stringBuilder.clear()
                            resource.content += Either.right(it)
                        }
                    }
                } else {
                    stringBuilder.append(StringifiableCommandNode.stringifyNodeFromStringRange(context, parsedNode.range))
                }
            }
            contextBuilder = contextBuilder.child
            context = context.child
        }
        resource.content += Either.left(stringBuilder.append('\n').toString())
    }

    fun <S> getAnalyzingParsedRootNode(rootNode: CommandNode<S>, completionStart: Int): ParsedCommandNode<S> {
        // Subtract 1 from position, because one character will be skipped between nodes such that the actual next node starts at completionStart
        return ParsedCommandNode(rootNode, StringRange.at(completionStart - 1))
    }

    fun suggestRootNode(reader: DirectiveStringReader<AnalyzingResourceCreator>, range: StringRange, analyzingResult: AnalyzingResult) {
        reader.directiveManager.suggestDirectives(range, analyzingResult)
        val dispatcher = reader.resourceCreator.commandTree.dispatcher
        val parsedRootNode = getAnalyzingParsedRootNode(dispatcher.root, range.start)
        addNodeSuggestions(
            parsedRootNode,
            analyzingResult,
            // Use max value as start, such that the completion start is always at the cursor instead of the start of the range (addNodeSuggestions uses `min` to get the completion start)
            StringRange(Integer.MAX_VALUE, range.end),
            reader.copy().apply {
                // The string must be empty, so no matter where in the range completions are requested, the literals will be suggested
                string = ""
            },
            CommandContextBuilder(
                dispatcher,
                reader.resourceCreator.source,
                parsedRootNode.node,
                parsedRootNode.range.start
            ),
            false,
            completionsChannel = AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL
        )
    }

    fun analyzeParsedCommand(
        result: ParseResults<SuggestionContext>,
        analyzingResult: AnalyzingResult,
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
        analyzingExecutor: NodeAnalyzingExecutor,
        firstContextSkipNodesAmount: Int = 0,
    ): CommandAnalyzingFootprint {
        var skipNodesAmount = firstContextSkipNodesAmount
        var contextBuilder = result.context
        var parentNode = getAnalyzingParsedRootNode(contextBuilder.rootNode, contextBuilder.range.start)
        val footprint = CommandAnalyzingFootprint(0, null)
        while(contextBuilder != null) {
            for(parsedNode in contextBuilder.nodes) {
                if(skipNodesAmount == 0) {
                    analyzeCommandNode(
                        parsedNode,
                        parentNode,
                        contextBuilder,
                        analyzingResult,
                        reader,
                        analyzingExecutor,
                        footprint
                    )
                } else {
                    --skipNodesAmount
                }
                parentNode = parsedNode
            }
            contextBuilder = contextBuilder.child
        }
        tryAnalyzeNextNode(
            analyzingResult,
            buildParentNodeForNextNodeAttempt(parentNode, reader.resourceCreator.commandTree.dispatcher),
            result.context.lastChild,
            reader,
            analyzingExecutor,
            footprint
        )
        return footprint
    }

    // Add root suggestions at the start of new lines for easyNewLine commands,
    // since at the start of the line there wouldn't be enough indentation to continue the previous command, so a new command can start there
    private fun addRootSuggestionsForImprovedCommandGap(
        gapRange: StringRange,
        analyzingResult: AnalyzingResult,
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
    ) {
        if(!isReaderEasyNextLine(reader))
            // There can't be any improved command gaps
            return
        val gapReader = reader.copy()
        gapReader.cursor = gapRange.start
        while(gapReader.canRead() && gapReader.peek() != '\n')
            gapReader.skip()
        gapReader.skip() // Skip \n
        if(gapReader.cursor > gapRange.end) {
            // The gap doesn't span multiple lines
            return
        }
        do {
            val lineStart = gapReader.cursor
            while(gapReader.canRead() && gapReader.peek() != '\n')
                gapReader.skip()
            gapReader.skip() // Skip \n
            val lineEnd = gapReader.cursor
            val indentEnd = min(lineEnd, lineStart + gapReader.currentIndentation)
            suggestRootNode(gapReader, StringRange(lineStart, indentEnd), analyzingResult)
        } while(gapReader.cursor <= gapRange.end)
    }

    fun analyzeCommandNode(
        parsedNode: ParsedCommandNode<SuggestionContext>,
        parentNode: ParsedCommandNode<SuggestionContext>,
        contextBuilder: CommandContextBuilder<SuggestionContext>,
        analyzingResult: AnalyzingResult,
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
        analyzingExecutor: NodeAnalyzingExecutor,
        footprint: CommandAnalyzingFootprint? = null,
        skipAnalyzedChars: Boolean = false,
    ) {
        val initialReadCharacters = reader.readCharacters
        val initialSkippedChars = reader.skippedChars
        val commandInput = reader.string
        val context = contextBuilder.build(commandInput)
        val node = parsedNode.node
        val rootSuggestionsResult = analyzingResult.copyInput()
        addRootSuggestionsForImprovedCommandGap(
            StringRange(max(parentNode.range.end, 0), parsedNode.range.start),
            rootSuggestionsResult,
            reader,
        )
        // Modify the mapping info of the original reader, not just the analyzeReader, because the original mapping info is still used in the AnalyzingResult
        reader.readCharacters = (parsedNode as CursorOffsetContainer).`command_crafter$getReadCharacters`()
        reader.skippedChars = (parsedNode as CursorOffsetContainer).`command_crafter$getSkippedChars`()
        val analyzeReader = reader.copy()
        analyzeReader.cursor = parsedNode.range.start
        try {
            val nodeAnalyzingResult = analyzingResult.copyInput()
            val serializable = if(node is ArgumentCommandNode<*, *>) SerializableArgument.unwrapOrThrow(node.type) else null
            val hasCustomCompletions = serializable != null && CommandArgumentAnalyzerService.getAnalyzerForType(serializable.javaClass)!!.hasCustomCompletions(context, node.name)
            // Skip analyzing when generating serverside suggestions, because everything but the vanilla
            // suggestions has already been done by the client and shouldn't be done twice. Custom completions
            // have to be added so suggestions inside inline functions are added.
            if(reader.resourceCreator.suggestionRequestInfo?.isServersideSuggestionRequest != true || hasCustomCompletions) {
                val range = StringRange(
                    parsedNode.range.start,
                    Math.clamp(parsedNode.range.end.toLong(), parsedNode.range.start, context.input.length)
                )
                try {
                    if(node is LiteralCommandNode<*>) {
                        nodeAnalyzingResult.semanticTokens.addMultiline(
                            range,
                            if((node as RedirectTargetChildAware).`command_crafter$isRedirectTargetChild`()) TokenType.MACRO else TokenType.KEYWORD,
                            0
                        )
                    } else if(node is ArgumentCommandNode<*, *>) {
                        val analyzer = CommandArgumentAnalyzerService.getAnalyzerForType(serializable!!.javaClass)!!
                        analyzer.analyze(
                            context,
                            SerializableArgument.castOrThrow((node as ArgumentCommandNode<*, *>).type),
                            range,
                            node.name,
                            analyzeReader,
                            analyzingExecutor,
                            nodeAnalyzingResult
                        )
                    }
                } catch(e: Exception) {
                    CommandCrafter.LOGGER.debug("Error while analyzing command node ${node.name}", e)
                }
            }
            if(skipAnalyzedChars) {
                // Choose maximum because the analyzer might not have an implementation that reads anything
                reader.cursor = max(reader.cursor, analyzeReader.cursor)
                reader.furthestAccessedCursor = max(reader.furthestAccessedCursor, analyzeReader.furthestAccessedCursor)
            }
            footprint?.semanticTokenCount += nodeAnalyzingResult.semanticTokens.multilineTokenCount

            analyzingExecutor.submit {
                analyzingResult.combineWithActual(nodeAnalyzingResult)
                if(hasCustomCompletions)
                    analyzingResult.combineWithPotential(nodeAnalyzingResult, "_customSuggestions")

                addNodeSuggestions(
                    parentNode,
                    analyzingResult,
                    if(skipAnalyzedChars) StringRange(parsedNode.range.start, max(parsedNode.range.end, reader.cursor)) else parsedNode.range, // Range could have increased if easyNewLine read following lines,
                    analyzeReader,
                    contextBuilder,
                    !easyNewLine,
                    if(!hasCustomCompletions) nodeAnalyzingResult else null,
                    rootSuggestionsResult
                )
            }
        } finally {
            reader.readCharacters = initialReadCharacters
            reader.skippedChars = initialSkippedChars
        }
    }


    private fun addNodeSuggestions(
        parentNode: ParsedCommandNode<SuggestionContext>,
        analyzingResult: AnalyzingResult,
        parsedNodeRange: StringRange,
        completionReader: DirectiveStringReader<AnalyzingResourceCreator>,
        contextBuilder: CommandContextBuilder<SuggestionContext>,
        clampInCursorMapperGaps: Boolean,
        additionalCompletions: AnalyzingResult? = null,
        rootCompletions: AnalyzingResult? = null,
        completionsChannel: String = AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL,
    ) {
        val completionParentNode = parentNode.node.resolveRedirect()
        analyzingResult.addContinuouslyMappedPotentialSyntaxNode(
            completionsChannel,
            StringRange(
                parentNode.range.end + 1,
                parsedNodeRange.end
            ),
            object : PotentialSyntaxNode {
                override fun getCompletions(
                    cursor: Int,
                    context: CompletionContext?
                ): CompletableFuture<List<CompletionItem>> {
                    val rootCompletions = rootCompletions?.getCompletions(cursor, context)
                    if(rootCompletions != null)
                        return rootCompletions

                    val lineNumber = AnalyzingResult.getPositionFromCursor(cursor, completionReader.fileMappingInfo).line
                    val targetCursor = completionReader.cursorMapper.mapToTarget(cursor, clampInCursorMapperGaps)
                    val endCursor = targetCursor - completionReader.readSkippingChars
                    val truncatedInput = completionReader.string
                        .substring(0, min(endCursor, completionReader.string.length))
                    // The string is extended to a length that covers the cursor (only happens for root suggestions, otherwise the cursor is already contained),
                    // so the suggestions are at the correct location
                    val extendedTruncatedInput = " ".repeat(max(endCursor - truncatedInput.length, 0)) + truncatedInput
                    val truncatedInputLowerCase = extendedTruncatedInput.lowercase(Locale.ROOT)
                    val fullInput = completionReader.copy().apply { this.cursor = endCursor }
                    val suggestionInfo = ScopedValue
                        .where(SUGGESTIONS_FULL_INPUT, fullInput)
                        .where(ResourceOrIdArgumentAnalyzer.shouldSkipResourceOrIdSuggestions, true)
                        .where(SKIP_SUGGESTION_SORT_AND_DISTINCT, true)
                        .call<_, Nothing> {
                        completionParentNode.children.map { child ->
                            try {
                                val analyzer = if(child is ArgumentCommandNode<*, *>) CommandArgumentAnalyzerService.getAnalyzerForType(child.type::class.java) else null
                                child.listSuggestions(
                                    contextBuilder.build(extendedTruncatedInput),
                                    SuggestionsBuilder(
                                        extendedTruncatedInput, truncatedInputLowerCase,
                                        min(parsedNodeRange.start, extendedTruncatedInput.length)

                                    )
                                ) to analyzer
                            } catch(e: Exception) {
                                CommandCrafter.LOGGER.debug(
                                    "Error while getting suggestions for command node ${child.name}",
                                    e
                                )
                                Suggestions.empty() to null
                            }
                        }
                    }
                    val suggestionFutures = suggestionInfo.map { it.first }.toTypedArray()
                    val combinedFuture = CompletableFuture.allOf(*suggestionFutures).exceptionallyCompose {
                        CompletableFuture.failedFuture(it)
                    }
                    val commandCompletionsFuture = combinedFuture.thenApplyAsync({
                        val completionItems = suggestionInfo.flatMap { (future, analyzer) ->
                            val suggestionList = future.get().list
                            suggestionList.map { suggestion ->
                                suggestion.toCompletionItem(completionReader, lineNumber, cursor)
                                    .also { analyzer?.modifyVanillaCompletion(it) }
                            }
                        }.distinct() + suggestionFutures.flatMap {
                            (it.get() as CompletionItemsContainer).`command_crafter$getCompletionItems`()
                                ?: emptyList()
                        }
                        if(!completionReader.resourceCreator.isRemoteAnalyzing) {
                            // Partial Completions are added only on the side with the language server, so they aren't added twice
                            CompletionItemsPartialIdGenerator.addPartialIdsToCompletionItems(
                                completionItems,
                                completionReader.string.substring(
                                    min(
                                        parsedNodeRange.start,
                                        completionReader.string.length
                                    )
                                )
                            )
                        } else completionItems
                    }, completionReader.resourceCreator.fileResultProcessing)
                    if(additionalCompletions == null)
                        return commandCompletionsFuture
                    val additionalCompletionsProvider = additionalCompletions.getCompletions(cursor, context)
                        ?: return commandCompletionsFuture
                    return commandCompletionsFuture.thenCombine(additionalCompletionsProvider) { commandCompletions, additionalCompletions ->
                        commandCompletions + additionalCompletions
                    }
                }
            }
        )
    }

    private fun tryAnalyzeNextNode(
        analyzingResult: AnalyzingResult,
        parentNode: ParsedCommandNode<SuggestionContext>,
        context: CommandContextBuilder<SuggestionContext>,
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
        analyzingExecutor: NodeAnalyzingExecutor,
        footprint: CommandAnalyzingFootprint
    ) {
        val initialCursor = reader.cursor
        if(isReaderEasyNextLine(reader)) {
            // Don't skip more if a whitespace was already skipped, because the command parser won't skip both
            if(reader.cursor == 0 || (reader.canRead(0) && reader.peek(-1) != ' ')) {
                if(reader.canRead() && reader.peek() == ' ')
                    reader.skip()
                else {
                    var lastLineEnd = reader.cursor
                    while(reader.canRead()) {
                        if(reader.peek() != '\n') {
                            reader.cursor = lastLineEnd
                            break
                        }
                        lastLineEnd = reader.cursor
                        reader.skip()
                        reader.skipSpaces()
                    }
                }
            }
        } else if(reader.canRead() && reader.peek() == ' ') {
            if(reader.cursor > 0 && reader.peek(-1) != ' ')
                reader.skip()
            else if(reader.cursor == parentNode.range.end) // Important in case the parent node had an empty range, like inline functions
                reader.skip()
        }

        var furthestParsedReader: DirectiveStringReader<AnalyzingResourceCreator>? = null
        var furthestParsedContext: CommandContextBuilder<SuggestionContext>? = null
        for(nextNode in parentNode.node.resolveRedirect().children) {
            val newReader = reader.copy()
            val start = newReader.cursor
            val newContext = context.copy()
            when(nextNode) {
                is LiteralCommandNode<*> -> {
                    var literalIndex = 0
                    while(newReader.canRead() && literalIndex < nextNode.literal.length && newReader.peek() == nextNode.literal[literalIndex]) {
                        literalIndex++
                        newReader.skip()
                    }
                }
                is ArgumentCommandNode<*, *> -> {
                    try {
                        val argument = nextNode.type.parse(newReader)
                        newContext.withArgument(nextNode.name, ParsedArgument(start, newReader.cursor, argument))
                    } catch(_: Exception) { }
                }
                else -> continue
            }
            newContext.withNode(nextNode, StringRange(start, reader.nextLineEnd))
            if(furthestParsedReader == null || newReader.cursor > furthestParsedReader.cursor) {
                furthestParsedReader = newReader
                furthestParsedContext = newContext
            }
        }
        if(
            furthestParsedContext == null
            || furthestParsedReader == null
            || furthestParsedContext.nodes.last().range <= parentNode.range
            ) {
            reader.cursor = initialCursor
            return
        }
        analyzeCommandNode(
            furthestParsedContext.nodes.last(),
            parentNode,
            furthestParsedContext,
            analyzingResult,
            furthestParsedReader,
            analyzingExecutor,
            footprint,
            true // Ensure that the next command only starts after the end of this argument, so their AnalyzingResult contents don't intersect
        )
        reader.copyFrom(furthestParsedReader)
        footprint.triedNextNode = furthestParsedContext.nodes.last().node
    }

    private fun buildParentNodeForNextNodeAttempt(parsedNode: ParsedCommandNode<SuggestionContext>, dispatcher: CommandDispatcher<SuggestionContext>): ParsedCommandNode<SuggestionContext> {
        val node = parsedNode.node
        // Special case due to the ambiguity of the teleport command: The 'destination' argument could also be the 'targets' argument.
        // And since the 'destination' node doesn't have any children anyway, it's just replaced with the 'targets' node here.
        if(node.name == "destination" && node in dispatcher.root.getChild("teleport").children) {
            return ParsedCommandNode(
                dispatcher.root.getChild("teleport").getChild("targets"),
                parsedNode.range
            )
        }
        return parsedNode
    }

    class CommandAnalyzingFootprint(var semanticTokenCount: Int, var triedNextNode: CommandNode<SuggestionContext>?)

    object VanillaLanguageType : LanguageManager.LanguageType {
        enum class VanillaLanguageOptions(val optionName: String) : StringRepresentable {
            DEFAULT("default"),
            ALL_FEATURES("improved"),
            EASY_NEW_LINE("easyNewLine"),
            INLINE_RESOURCES("inlineResources"),
            NO_BUILD_CHECK("noBuildCheck");

            override fun getSerializedName() = optionName
        }
        
        override val argumentDecoder: Decoder<Language> = StringRepresentable.fromEnum(VanillaLanguageOptions.entries::toTypedArray)
            .orEmpty(VanillaLanguageOptions.DEFAULT)
            .map {
                when(it!!) {
                    VanillaLanguageOptions.DEFAULT -> VanillaLanguage(easyNewLine = false, inlineResources = false)
                    VanillaLanguageOptions.EASY_NEW_LINE -> VanillaLanguage(easyNewLine = true, inlineResources = false)
                    VanillaLanguageOptions.INLINE_RESOURCES -> VanillaLanguage(easyNewLine = false, inlineResources = true)
                    VanillaLanguageOptions.ALL_FEATURES -> VanillaLanguage(easyNewLine = true, inlineResources = true)
                    VanillaLanguageOptions.NO_BUILD_CHECK -> VanillaLanguage(noBuildCheck = true)
                }
            }
    }

    companion object {
        const val ID = "vanilla"

        val DEFAULT = VanillaLanguage()

        val COMMAND_PARSER_OVERRIDE_CALLBACK = ScopedValue.newInstance<(ParseBox, ParseContext) -> Unit>()
        val SUGGESTIONS_FULL_INPUT = ScopedValue.newInstance<DirectiveStringReader<AnalyzingResourceCreator>>()
        val ALLOW_MALFORMED_MACRO = ScopedValue.newInstance<Boolean>()
        val IS_ANALYZING_COMMANDS = ScopedValue.newInstance<Boolean>()
        val SKIP_SUGGESTION_SORT_AND_DISTINCT = ScopedValue.newInstance<Boolean>()
        val SERVERSIDE_SUGGESTION_GETTER = ScopedValue.newInstance<ServersideSuggestionGetter>()
        val shouldDisplayWarningOnMacroTimeout = false
        val logMacroAnalyzingTime: Boolean = CommandCrafter.getBooleanSystemProperty("cc_log_macro_analyzing_time")

        private val DOUBLE_SLASH_EXCEPTION = SimpleCommandExceptionType(Component.literal("Unknown or invalid command  (if you intended to make a comment, use '#' not '//')"))
        private val COMMAND_NEEDS_NEW_LINE_EXCEPTION = SimpleCommandExceptionType(Component.nullToEmpty("Command doesn't end with a new line"))

        fun analyzeMacroString(
            input: AnalyzingResourceCreator.MacroInput,
            macro: AnalyzingResourceCreator.DecodedMacro,
            parserStartCursors: IntList,
            stringEscaper: StringEscaper,
            cache: AnalyzingResourceCreator.MacroCache?,
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            fileModificationData: MacroMerger.FileModificationData? = null
        ) {
            // Skip irrelevant macros when generating suggestions
            if(reader.resourceCreator.canSuggestionsSkipRange(macro.absoluteRange.start, macro.absoluteRange.end))
                return

            // Check if this macro is in the previous or the new cache. It's necessary to get the cache from the resource creator and not use the cache parameter, because the parameter is only for children
            val cached = reader.resourceCreator.previousCache?.macroCache?.macrosByInput[input] ?: reader.resourceCreator.newCache.macroCache.macrosByInput[input]
            if(cached != null) {
                reader.resourceCreator.newCache.macroCache.addMacro(cached.copyForChildCacheHit(macro, parserStartCursors))
                return
            }

            // If this is a nested macro, wait until the outer macro finishes, since there's a time limit for the outer macro that shouldn't be exhausted by the nested macro
            reader.resourceCreator.macroQueue?.let { queue ->
                queue += AnalyzingResourceCreator.DelayedMacro(input, macro, parserStartCursors, stringEscaper, cache, reader)
                return
            }

            val relevantLines = input.lines
            val startTime = Util.getNanos()
            val diagnostics = mutableListOf<Diagnostic>()
            val variablesSemanticTokens: SemanticTokensBuilder?
            val replacedMacro: String
            val macroVariableLocations: IntList
            val resolvedMacroCursorMapper: SplitProcessedInputCursorMapper?
            if(input.isTemplate) {
                val macroInvocation = ScopedValue.where(ALLOW_MALFORMED_MACRO, true).call<_, Nothing> {
                    StringTemplate.fromString(macro.string.content)
                }
                val macroVariableValues = macroInvocation.variables.map { "" }

                resolvedMacroCursorMapper = macroInvocation.getCursorMapper(macroVariableValues)
                if(input.hasTemplatePrefix)
                    for(i in 0 until resolvedMacroCursorMapper.sourceCursors.size)
                        resolvedMacroCursorMapper.sourceCursors[i] += 1 // Because leading '$' is included in the relevant lines, but not in the macro string that got parsed

                // Build a new FileMappingInfo that only includes the lines with the macro such that the result can be cached regardless of other file content
                val macroSourceFileInfo = FileMappingInfo(
                    relevantLines,
                    macro.string.cursorMapper
                )
                variablesSemanticTokens = SemanticTokensBuilder(macroSourceFileInfo)
                analyzeMacroTemplateSyntax(
                    macroInvocation,
                    resolvedMacroCursorMapper,
                    variablesSemanticTokens,
                    macro.string.content,
                    diagnostics,
                    macroSourceFileInfo,
                    input.addMissingVariablesError,
                    input.hasTemplatePrefix
                )
                replacedMacro = macroInvocation.substitute(macroVariableValues)
                // A macro variable is present at the beginning of every segment except for the first one
                macroVariableLocations = resolvedMacroCursorMapper.targetCursors.copy()
                macroVariableLocations.remove(0)
            } else {
                replacedMacro = macro.string.content
                macroVariableLocations = IntList()
                variablesSemanticTokens = null
                resolvedMacroCursorMapper = null
            }

            val macroMappingInfo = FileMappingInfo(
                relevantLines,
                if(resolvedMacroCursorMapper != null) macro.string.cursorMapper.combineWith(resolvedMacroCursorMapper)
                else macro.string.cursorMapper
            )
            if(input.illegalChatCharactersSeverity != null)
                addIllegalCharactersDiagnostic(replacedMacro, macroMappingInfo, diagnostics, input.illegalChatCharactersSeverity)
            val macroAnalyzingResult: AnalyzingResult
            val childResourceCreator = reader.resourceCreator.copyForMacro(macroMappingInfo, macro.absoluteRange.start)
            childResourceCreator.previousCache = reader.resourceCreator.previousCache?.copyForMacro(cache ?: AnalyzingResourceCreator.MacroCache())
            if(resolvedMacroCursorMapper != null)
                resolvedMacroCursorMapper.mapAllToTargetSorted(childResourceCreator.macroTargetCursors, true)
            childResourceCreator.macroTargetCursors.addAllSorted(macroVariableLocations)
            val macroReader = DirectiveStringReader(
                macroMappingInfo,
                childResourceCreator
            ).apply {
                // Only read the actual macro, don't consume any of the original lines (they are still necessary for correct file positions though)
                toCompleted()
                string = replacedMacro
            }

            if(fileModificationData == null || !MacroMerger.trackMacroModification(fileModificationData.oldFile, macroReader.copy(copyCursorMapper = true), fileModificationData.modificationRange, true)) {
                macroAnalyzingResult = AnalyzingResult(macroMappingInfo, Position())
                val macroQueue = mutableListOf<AnalyzingResourceCreator.DelayedMacro>()
                analyzeMacroCommand(
                    macroReader,
                    macroAnalyzingResult,
                    macroQueue
                ) { potentialNode ->
                    potentialNode.filterPotentialCursor { sourceCursor ->
                        if(resolvedMacroCursorMapper != null) {
                            // Check if resolved macro mapper contains source cursor, so there are no command completion inside macro variables
                            val unresolvedMacroCursor = macro.string.cursorMapper.mapToTarget(sourceCursor, true)
                            resolvedMacroCursorMapper.containsSourceCursor(unresolvedMacroCursor, true)
                        } else {
                            true
                        }
                    }.withCompletionScopedValue(SERVERSIDE_SUGGESTION_GETTER) { cursor, context ->
                        val serverCompletionProvider = childResourceCreator.languageServer?.minecraftServer?.contextCompletionProvider
                            ?: return@withCompletionScopedValue null
                        return@withCompletionScopedValue ServersideSuggestionGetter {
                            serverCompletionProvider.getMacroCompletions(
                                ContextCompletionProvider.MacroCompletionInfo(
                                    input,
                                    cursor,
                                    macro.string,
                                    reader.resourceCreator.macroTargetCursors,
                                    context
                                )
                            ).thenApply { completions ->
                                Suggestions(StringRange.at(0), emptyList()).also {
                                    @Suppress("KotlinConstantConditions")
                                    (it as CompletionItemsContainer).`command_crafter$setCompletionItem`(completions)
                                }
                            }
                        }
                    }
                }
                macroAnalyzingResult.diagnostics += diagnostics
                if(logMacroAnalyzingTime) {
                    val duration = (Util.getNanos() - startTime) / 1000
                    println("Took ${duration}µs to analyze macro: ${macro.string.content}")
                }

                for(delayedMacro in macroQueue) {
                    delayedMacro.reader.resourceCreator.macroQueue = null
                    analyzeMacroString(
                        delayedMacro.input,
                        delayedMacro.macro,
                        delayedMacro.parserStartCursors,
                        delayedMacro.stringEscaper,
                        delayedMacro.cache,
                        delayedMacro.reader,
                    )
                }
            } else {
                // Use the cached result
                macroAnalyzingResult = fileModificationData.oldResult
            }

            reader.resourceCreator.newCache.macroCache.addMacro(AnalyzingResourceCreator.MacroNode(
                macroAnalyzingResult,
                variablesSemanticTokens,
                input,
                macro.absoluteRange,
                parserStartCursors,
                stringEscaper,
                childResourceCreator.newCache.macroCache,
                macroMappingInfo,
            ))
        }

        private fun analyzeMacroTemplateSyntax(
            macroInvocation: StringTemplate,
            resolvedMacroCursorMapper: SplitProcessedInputCursorMapper,
            variablesSemanticTokens: SemanticTokensBuilder,
            macroString: String,
            diagnostics: MutableList<Diagnostic>,
            macroSourceFileInfo: FileMappingInfo,
            addMissingVariablesError: Boolean,
            hasTemplatePrefix: Boolean
        ) {
            if(hasTemplatePrefix) {
                // Highlight starting '$' with the same color as macro variables
                // This ensures some kind of consistency, and it makes macro lines stand out to more
                variablesSemanticTokens.addMultiline(0, 1, TokenType.ENUM, 0)
            }
            for((i, variable) in macroInvocation.variables.withIndex()) {
                val variableStart = resolvedMacroCursorMapper.sourceCursors[i] + resolvedMacroCursorMapper.lengths[i]
                variablesSemanticTokens.addMultiline(variableStart, 2 + variable.length + 1, TokenType.ENUM, 0)
                val variableNameStart = variableStart + 2
                val variableNameEnd = variableNameStart + variable.length
                val hasClosingParentheses = macroString.getOrNull(variableNameEnd - if(hasTemplatePrefix) 1 else 0) == ')'
                if(hasClosingParentheses) {
                    // Only check for a valid name if the macro has closing parentheses, otherwise it might be including too many chars anyway
                    // that aren't actually intended to be part of the name
                    for((i, c) in variable.withIndex()) {
                        if(!StringTemplate.isValidVariableName(c.toString())) {
                            // Add diagnostic starting at the first invalid char so it's easy to tell where the problem lies
                            diagnostics += Diagnostic(
                                macroSourceFileInfo.mapToDiagnosticFileRange(variableNameStart + i, variableNameEnd),
                                "Invalid macro variable name '$variable'"
                            )
                            break
                        }
                    }
                } else {
                    val endPosition = AnalyzingResult.getPositionFromCursor(
                        macroSourceFileInfo.cursorMapper.mapToSource(variableNameEnd),
                        macroSourceFileInfo
                    )
                    diagnostics += Diagnostic(
                        Range(endPosition, endPosition.advance()),
                        "Unterminated macro variable"
                    )
                }
            }

            if(addMissingVariablesError && macroInvocation.variables.isEmpty()) {
                diagnostics += Diagnostic(
                    Range(Position(0, 0), Position(0, 1)), // Mark '$'
                    "No variables in macro"
                )
            }
        }

        //TODO: Error on trailing data
        fun analyzeMacroCommand(
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            baseAnalyzingResult: AnalyzingResult,
            macroQueue: MutableList<AnalyzingResourceCreator.DelayedMacro>,
            potentialNodeWrapper: (PotentialSyntaxNode) -> PotentialSyntaxNode
        ) {
            reader.enterClosure(Language.TopLevelClosure(VanillaLanguage()))
            // Don't let parsers enable escaped multiline, since there already are mappings
            reader.onlyReadEscapedMultiline = true
            reader.cursorMapper.prevTargetEnd = Int.MAX_VALUE

            val dispatcher = reader.resourceCreator.commandTree.dispatcher
            val crawlerRunner = MacroAnalyzingCrawlerRunner(
                CommandContextBuilder(dispatcher, reader.resourceCreator.source, dispatcher.root, reader.cursor),
                reader,
                baseAnalyzingResult,
                macroQueue
            )
            // Don't analyze number provider expressions inside macros, since they can't be transpiled
            val analyzingResult = ScopedValue.where(TermNumberProvider.DISALLOW_EXPRESSIONS, true).call<_, Nothing> {
                crawlerRunner.run()
            }

            // TODO: Have some warnings when the command appears to be wrong
            // Remove all errors for now, because no proper error handling is implemented yet
            analyzingResult.diagnostics.clear()

            if(crawlerRunner.hasHitTimeout && shouldDisplayWarningOnMacroTimeout)
                analyzingResult.diagnostics += Diagnostic().apply {
                    message = "Macro took unexpectedly long to analyze"
                    range = baseAnalyzingResult.mappingInfo.mapToDiagnosticFileRange(0, reader.string.length)
                    severity = DiagnosticSeverity.Hint
                }

            baseAnalyzingResult.addContinuouslyMappedPotentialSyntaxNode(
                AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL,
                StringRange(0, reader.string.length),
                potentialNodeWrapper(analyzingResult.withUniqueCompletions())
            )
            baseAnalyzingResult.combineWithActual(analyzingResult)
        }

        fun skipComments(reader: DirectiveStringReader<*>): Boolean {
            var foundAny = false
            while(true) {
                if(!reader.trySkipWhitespace {
                        if(reader.canRead() && reader.peek() == '#') {
                            @Suppress("ControlFlowWithEmptyBody")
                            while (reader.canRead() && reader.read() != '\n') { }
                            return@trySkipWhitespace true
                        }
                        false
                    }) {
                    return foundAny
                }
                foundAny = true
            }
        }

        private fun readMacro(reader: DirectiveStringReader<*>, easyNewLine: Boolean): String {
            if(!reader.canRead()) return ""
            if(!easyNewLine) {
                reader.convertInputToEscapedMultiline()
                reader.peek()
                // Add back trailing whitespace for analyzing (suggestions might use them)
                if(reader.resourceCreator is AnalyzingResourceCreator)
                    reader.disableTrimmingFromEscapedMultiline()
                val macro = reader.readLine()
                reader.disableEscapedMultiline()
                reader.readLine() // Skip remaining whitespace and '\n'
                return if(macro.startsWith('$')) macro.substring(1) else macro
            }
            val lineStart = reader.cursor
            val lineReadCharacters = reader.readCharacters
            val lineSkippedChars = reader.skippedChars
            if(reader.peek() == '$')
                reader.skip()
            val macroBuilder = StringBuilder(reader.readLine())
            val endedInNewline = reader.canRead(0) && reader.peek(-1) == '\n'
            reader.cursorMapper.addMapping(lineStart + lineReadCharacters, lineStart + lineReadCharacters - lineSkippedChars, reader.cursor - lineStart - if(endedInNewline) 1 else 0)
            var indentStartCursor = reader.cursor
            while(reader.tryReadIndentation { it > reader.currentIndentation }) {
                val skippedChars = reader.cursor - indentStartCursor // Note that skippedChars doesn't include newline characters. By not skipping this char, the mapping accounts for the additional ' ' characters.
                reader.string = reader.string.substring(0, indentStartCursor - 1) + ' ' + reader.string.substring(reader.cursor) //Also removes newline
                reader.cursor = indentStartCursor
                reader.skippedChars += skippedChars
                reader.readCharacters += skippedChars
                macroBuilder.append(' ')
                val lineStart = reader.cursor
                val lineReadCharacters = reader.readCharacters
                val lineSkippedChars = reader.skippedChars
                macroBuilder.append(reader.readLine())
                val endedInNewline = reader.canRead(0) && reader.peek(-1) == '\n'
                reader.cursorMapper.addMapping(lineStart + lineReadCharacters, lineStart + lineReadCharacters - lineSkippedChars, reader.cursor - lineStart - if(endedInNewline) 1 else 0)
                indentStartCursor = reader.cursor
            }
            return macroBuilder.toString()
        }

        fun addIllegalCharactersDiagnostic(input: String, mappingInfo: FileMappingInfo, diagnostics: MutableList<Diagnostic>, severity: DiagnosticSeverity) {
            // From ExtraCodecs.CHAT_STRING
            for((i, c) in input.withIndex()) {
                if(!StringUtil.isAllowedChatCharacter(c.code)) {
                    val diagnostic = Diagnostic(
                        mappingInfo.mapToDiagnosticFileRange(i, i + 1),
                        "Disallowed chat character: '$c'"
                    )
                    diagnostic.severity = severity
                    diagnostics += diagnostic
                }
            }
        }

        fun isReaderVanilla(reader: ImmutableStringReader): Boolean {
            return reader is DirectiveStringReader<*> && reader.currentLanguage is VanillaLanguage
        }

        fun isReaderEasyNextLine(reader: ImmutableStringReader): Boolean {
            return reader is DirectiveStringReader<*> && reader.currentLanguage is VanillaLanguage && (reader.currentLanguage as VanillaLanguage).easyNewLine
        }

        fun isReaderInlineResources(reader: ImmutableStringReader): Boolean {
            return reader is DirectiveStringReader<*> && reader.currentLanguage is VanillaLanguage && (reader.currentLanguage as VanillaLanguage).inlineResources
        }

        fun <TRuntime : Any, TResult> CommandParser<TRuntime>.parseWithCallbackOverride(input: StringReader, parseCallbackOverride: (parseBox: ParseBox, parseContext: ParseContext) -> TResult): TResult {
            var result: TResult? = null
            var invokedCallback = false
            ScopedValue.where(COMMAND_PARSER_OVERRIDE_CALLBACK) { box, context ->
                result = parseCallbackOverride(box, context)
                invokedCallback = true
            }.run {
                this.parse(input)
            }
            if(!invokedCallback)
                throw IllegalStateException("CommandCrafter received unsupported command parser: $this")
            @Suppress("UNCHECKED_CAST")
            return result as TResult
        }

        private val tagEntryListCodec = TagEntry.CODEC.listOf()
        private val analyzeFunctionReferenceCodec = Codec.either(
            tagEntryListCodec,
            Codec.either(
                // Unit to suggest {} for inline functions
                Codec.EMPTY.codec(),
                // Suggesting 'this'
                StringRepresentable.fromValues { arrayOf(StringIdentifiableUnit("this")) }
            )
        )

        fun <T: Any> parseRawRegistryTagTuple(
            reader: DirectiveStringReader<RawZipResourceCreator>,
            registryKey: ResourceKey<out Registry<T>>,
        ): RawResourceRegistryEntryList<T> =
            RawResourceRegistryEntryList(parseRawTagTupleEntries(
                reader,
                RawResource.RawResourceType(Registries.tagsDirPath(registryKey), "json")
            ))

        private val missingInlineTagReferencesException = Dynamic2CommandExceptionType { sourceFunction: Any, missing: Any ->
            Component.nullToEmpty("Couldn't load function $sourceFunction, as a registry tag created by it is missing following references: $missing")
        }

        fun <T: Any> parseParsedRegistryTagTuple(
            reader: DirectiveStringReader<ParsedResourceCreator>,
            registry: HolderGetter<T>,
            registryKey: ResourceKey<out Registry<T>>
        ): HolderSet.ListBacked<T> {
            val entries = parseTagTupleEntries(reader)
            return object : HolderSet.ListBacked<T>() {
                override fun isBound(): Boolean {
                    val checkBoundValueGetter = object : TagEntry.Lookup<Any> {
                        override fun element(id: Identifier, required: Boolean) = Unit

                        override fun tag(id: Identifier): Collection<Any>? =
                                if(registry.get(TagKey.create(registryKey, id)).isPresent) emptyList() else null
                    }
                    for(entry in entries)
                        if(!entry.build(checkBoundValueGetter) {})
                            return false
                    return true
                }

                val resolvedEntries by lazy {
                    val result: MutableList<Holder<T>> = ArrayList()
                    val valueGetter = object : TagEntry.Lookup<Holder<T>> {
                        override fun element(id: Identifier, required: Boolean): Holder<T>
                                = registry.getOrThrow(ResourceKey.create(registryKey, id))

                        override fun tag(id: Identifier): Collection<Holder<T>>
                                = registry.getOrThrow(TagKey.create(registryKey, id)).toList()
                    }
                    val missingReferences: MutableList<TagEntry> = ArrayList()
                    for(entry in entries)
                        if(!entry.build(valueGetter, result::add))
                            missingReferences += entry
                    if(missingReferences.isNotEmpty()) {
                        throw missingInlineTagReferencesException.create(
                            reader.resourceCreator.functionId,
                            missingReferences.stream()
                                .map(Objects::toString)
                                .collect(Collectors.joining(", "))
                        )
                    }
                    result
                }
                val entrySet by lazy {
                    resolvedEntries.toSet()
                }

                override fun unwrap(): Either<TagKey<T>, MutableList<Holder<T>>>
                        = Either.right(resolvedEntries)

                override fun unwrapKey() = Optional.empty<TagKey<T>>()

                override fun contents() = resolvedEntries

                override fun contains(entry: Holder<T>) = entrySet.contains(entry)
            }
        }

        fun <T: Any> analyzeRegistryTagTuple(
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            registry: HolderGetter<T>,
            throwSyntaxErrors: Boolean = true,
            hasNegationChar: Boolean = false,
            suggestNegationChar: Boolean = false,
        ): AnalyzedRegistryEntryList<T> {
            require(registry is HolderLookup.RegistryLookup<T>) {
                "Expected holder getter to be a lookup during analyzing" // Because SuggestionContext returns the same value for both by default
            }
            val analyzingResult = AnalyzingResult(reader.fileMappingInfo, AnalyzingResult.getPositionFromCursor(reader.absoluteCursor, reader.fileMappingInfo))
            val codec = if(suggestNegationChar) Codec.either(
                tagEntryListCodec,
                // Also suggest inverted lists
                StringRepresentable.fromValues { arrayOf(StringIdentifiableUnit("![]")) }
            ) else tagEntryListCodec
            ScopedValue.where(StringRangeTreeJsonResourceAnalyzer.CURRENT_TAG_ANALYZING_REGISTRY, registry).call<_, Nothing> {
                analyzeTagTupleEntries(reader, analyzingResult, codec, throwSyntaxErrors, hasNegationChar)
            }
            return AnalyzedRegistryEntryList(analyzingResult)
        }

        fun <T: Any> parseRegistryTagTuple(
            reader: DirectiveStringReader<*>,
            registry: HolderGetter<T>,
            registryKey: ResourceKey<out Registry<T>>
        ): HolderSet<T> {
            reader.withNoMultilineRestriction<Nothing> {
                it.resourceCreator.run {
                    if(this is RawZipResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return parseRawRegistryTagTuple(it as DirectiveStringReader<RawZipResourceCreator>, registryKey)
                    }
                    if(this is ParsedResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return parseParsedRegistryTagTuple(it as DirectiveStringReader<ParsedResourceCreator>, registry, registryKey)
                    }
                    if(this is AnalyzingResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return analyzeRegistryTagTuple(it as DirectiveStringReader<AnalyzingResourceCreator>, registry)
                    }
                    throw ParsedResourceCreator.RESOURCE_CREATOR_UNAVAILABLE_EXCEPTION.createWithContext(it)
                }
            }
        }

        private fun parseParsedInlineFunction(
            reader: DirectiveStringReader<ParsedResourceCreator>,
            idSetter: (Identifier) -> Unit,
        ) {
            val startCursor = reader.absoluteCursor
            val functionIdSetter = ParsedResourceCreator.ResourceInfoSetterWrapper(reader.resourceCreator.addOriginResource())
            reader.expect('{')
            val function = LanguageManager.parseToCommands(reader, NestedVanillaClosure(reader.currentLanguage!!))

            reader.resourceCreator.functions += ParsedResourceCreator.AutomaticResource(functionIdSetter, function)
            functionIdSetter.range = StringRange(startCursor, reader.absoluteCursor)
            reader.resourceCreator.originResourceIdSetEventStack.element()(idSetter)
            reader.resourceCreator.popOriginResource()
        }

        private fun parseRawInlineFunction(reader: DirectiveStringReader<RawZipResourceCreator>): RawResource {
            reader.expect('{')
            val resource = RawResource(RawResource.FUNCTION_TYPE)
            LanguageManager.parseToVanilla(reader, resource, NestedVanillaClosure(reader.currentLanguage!!))
            return resource
        }

        fun parseRawImprovedFunctionReference(reader: DirectiveStringReader<RawZipResourceCreator>): RawResourceFunctionArgument? {
            if(!reader.canRead()) {
                return null
            }
            if(reader.canRead(4) && reader.string.startsWith("this", reader.cursor)) {
                reader.cursor += 4
                return RawResourceFunctionArgument(reader.resourceCreator.resourceStack.element())
            }
            if(reader.peek() == '{') {
                return RawResourceFunctionArgument(parseRawInlineFunction(reader))
            }
            if(reader.peek() != '[') {
                return null
            }
            return RawResourceFunctionArgument(parseRawTagTupleEntries(reader, RawResource.FUNCTION_TAG_TYPE), true)
        }

        fun parseParsedImprovedFunctionReference(reader: DirectiveStringReader<ParsedResourceCreator>): MutableFunctionArgument? {
            if(!reader.canRead()) {
                return null
            }
            if(reader.canRead(4) && reader.string.startsWith("this", reader.cursor)) {
                reader.cursor += 4
                return MutableFunctionArgument(isTag = false, isInline = false).apply {
                    reader.resourceCreator.originResourceIdSetEventStack.element()(idSetter)
                }
            }
            if(reader.peek() == '{') {
                val result = MutableFunctionArgument(isTag = false, isInline = true)
                parseParsedInlineFunction(reader, result.idSetter)
                return result
            }
            if(reader.peek() != '[') {
                return null
            }
            val entries = parseTagTupleEntries(reader, true)
            val result = MutableFunctionArgument(isTag = true, isInline = true)
            reader.resourceCreator.functionTags += ParsedResourceCreator.AutomaticResource(result.idSetter, entries)
            return result
        }

        fun analyzeInlineFunction(
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            analyzingResult: AnalyzingResult,
        ) {
            reader.expect('{')
            LanguageManager.analyse(reader, analyzingResult, NestedVanillaClosure(reader.currentLanguage!!))
        }

        fun analyzeImprovedFunctionReference(
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            isAnalyzingParsedNode: Boolean = false,
        ): AnalyzedFunctionArgument? {
            val analyzingResult = AnalyzingResult(reader.fileMappingInfo, AnalyzingResult.getPositionFromCursor(reader.absoluteCursor, reader.fileMappingInfo))
            if(reader.canRead() && reader.peek() == '[') {
                analyzeTagTupleEntries(reader, analyzingResult, analyzeFunctionReferenceCodec, throwSyntaxErrors = !isAnalyzingParsedNode)
                return AnalyzedFunctionArgument(analyzingResult)
            }
            // Analyze inline tag even when it is not present to add suggestions
            val completionReaderCopy = reader.copy()
            completionReaderCopy.toCompleted()
            val inlineTagAnalyzingResult = analyzingResult.copyInput()
            analyzeTagTupleEntries(completionReaderCopy, inlineTagAnalyzingResult, analyzeFunctionReferenceCodec, throwSyntaxErrors = false)
            inlineTagAnalyzingResult.diagnostics.removeAll { it.severity == DiagnosticSeverity.Error }
            inlineTagAnalyzingResult.semanticTokens.clear()
            analyzingResult.combineWith(inlineTagAnalyzingResult)

            if(reader.canRead(4) && reader.string.startsWith("this", reader.cursor)) {
                analyzingResult.semanticTokens.addMultiline(reader.cursor, 4, TokenType.KEYWORD, 0)
                val resourceCreator = reader.resourceCreator
                val languageServer = resourceCreator.languageServer
                val functionAnalyzingResult = resourceCreator.resourceStack.element().analyzingResult
                val argRange = StringRange(reader.cursor, reader.cursor + 4)
                if(languageServer != null) {
                    analyzingResult.addMappedActualSyntaxNode(argRange, object : ActualSyntaxNode {
                        override fun getDefinition(cursor: Int): CompletableFuture<ActualSyntaxNode.Definition> =
                            CompletableFuture.completedFuture(ActualSyntaxNode.Definition(
                                JsonRPCEither.forLeft(
                                    listOf(Location(resourceCreator.sourceFunctionUri, Range(functionAnalyzingResult.filePosition, functionAnalyzingResult.filePosition)))
                                ),
                                true
                            ))

                        override fun getHover(cursor: Int): CompletableFuture<Hover> {
                            val fileRange = functionAnalyzingResult.toFileRange(argRange)
                            return languageServer.hoverDocumentation(functionAnalyzingResult, fileRange)
                        }
                    })
                }
                reader.cursor += 4
            } else if(reader.canRead() && reader.peek() == '{') {
                analyzeInlineFunction(reader, analyzingResult)
            } else if(!isAnalyzingParsedNode) {
                return null
            }
            return AnalyzedFunctionArgument(analyzingResult)
        }

        fun parseImprovedFunctionReference(reader: DirectiveStringReader<*>): FunctionArgument.Result? {
            reader.withNoMultilineRestriction<Nothing> {
                it.resourceCreator.run {
                    if(this is RawZipResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return parseRawImprovedFunctionReference(it as DirectiveStringReader<RawZipResourceCreator>)
                    }
                    if(this is ParsedResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return parseParsedImprovedFunctionReference(it as DirectiveStringReader<ParsedResourceCreator>)
                    }
                    if(this is AnalyzingResourceCreator) {
                        @Suppress("UNCHECKED_CAST") //It's not, it was checked in the previous 'if' statement
                        return analyzeImprovedFunctionReference(it as DirectiveStringReader<AnalyzingResourceCreator>)
                    }
                    throw ParsedResourceCreator.RESOURCE_CREATOR_UNAVAILABLE_EXCEPTION.createWithContext(it)
                }
            }
        }

        private fun parseTagTupleEntries(
            reader: DirectiveStringReader<*>,
            saveFunctionTagRanges: Boolean = false,
        ): List<TagEntry> {
            val nbtReader = TagParser.create(NbtOps.INSTANCE)
            val treeBuilder = StringRangeTree.Builder<Tag>()
            if(saveFunctionTagRanges) {
                @Suppress("UNCHECKED_CAST", "KotlinConstantConditions")
                (nbtReader as StringRangeTreeCreator<Tag>).`command_crafter$setStringRangeTreeBuilder`(
                    treeBuilder
                )
            }
            val nbt = nbtReader.parseAsArgument(reader)
            if(saveFunctionTagRanges) {
                val tree = treeBuilder.build(nbt)
                val absoluteTargetRanges = tree.ranges.mapValues { it.value + reader.readSkippingChars }
                return ScopedValue.where(FunctionTagDebugHandler.TAG_PARSING_ELEMENT_RANGES, absoluteTargetRanges).call<_, Nothing> {
                    tagEntryListCodec.decode(NbtOps.INSTANCE, nbt).orThrow.first
                }
            }
            return tagEntryListCodec.decode(NbtOps.INSTANCE, nbt).orThrow.first
        }

        private fun <ResourceCreator> parseRawTagTupleEntries(
            reader: DirectiveStringReader<ResourceCreator>,
            type: RawResource.RawResourceType,
        ): RawResource {
            val resource = RawResource(type)
            val tagEntries = parseTagTupleEntries(reader)
            val encodedJson = tagEntryListCodec.encode(tagEntries, JsonOps.INSTANCE, JsonOps.INSTANCE.empty()).orThrow
            resource.content += Either.left("{\"values\":${encodedJson}}")
            return resource
        }

        private fun analyzeTagTupleEntries(
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            analyzingResult: AnalyzingResult,
            decoder: Decoder<*>,
            throwSyntaxErrors: Boolean = true,
            hasNegationChar: Boolean = false,
        ) {
            val startCursor = reader.cursor
            // Copy reader when throwSyntaxErrors is true, such that the original reader can be used to parse without allowing malformed afterward
            val malformedReader = if(throwSyntaxErrors) reader.copy() else reader
            val nbtReader = TagParser.create(NbtOps.INSTANCE)
            val treeBuilder = StringRangeTree.Builder<Tag>()
            @Suppress("UNCHECKED_CAST", "KotlinConstantConditions")
            (nbtReader as StringRangeTreeCreator<Tag>).`command_crafter$setStringRangeTreeBuilder`(treeBuilder)
            (nbtReader as AllowMalformedContainer).`command_crafter$setAllowMalformed`(true)
            (nbtReader as AnalyzingResultCreator).`command_crafter$setAnalyzingResult`(analyzingResult)
            val nbt = try {
                nbtReader.parseAsArgument(malformedReader)
            } catch(e: Exception) {
                treeBuilder.addNode(EndTag.INSTANCE, StringRange(startCursor, malformedReader.cursor), startCursor)
                EndTag.INSTANCE
            }
            var tree = treeBuilder.build(nbt)
            if(hasNegationChar) {
                val rootRange = tree.ranges[tree.root]!!
                treeBuilder.addNode(tree.root, StringRange(rootRange.start - 1, rootRange.end), rootRange.start - 1)
                tree = treeBuilder.build(nbt)
            }
            TreeOperations.forNbt(tree, malformedReader)
                // Don't escape 'this' string for function references, '![]' for registry tags and remove empty string completion
                .withSuggestionResolver(NbtSuggestionResolver(malformedReader) { it.value != "this" && it.value != "![]" && it.value.isNotEmpty() })
                .analyzeFull(analyzingResult, contentDecoder = decoder)

            if(throwSyntaxErrors) {
                // Read again without allowing malformed to get syntax errors
                TagParser.create(NbtOps.INSTANCE).parseAsArgument(reader)
            }
        }

        fun skipImprovedCommandGap(reader: DirectiveStringReader<*>): Boolean {
            val cursor = reader.cursor
            reader.skipSpaces()
            if(!reader.canRead() || reader.peek() != '\n') {
                return true
            }
            var newLineIndentation = 0
            while(reader.canRead() && reader.peek() == '\n') {
                reader.skip()
                newLineIndentation = reader.readIndentation()
            }
            if(reader.canRead() && newLineIndentation > reader.currentIndentation) {
                return true
            }
            reader.cursor = cursor
            return false
        }
    }

    enum class TopLevelMacroParser(val easyNewLine: Boolean) : AnalyzingResourceCreator.MacroParser {
        VANILLA(false),
        EASY_NEW_LINE(true);

        override fun parse(reader: DirectiveStringReader<AnalyzingResourceCreator>): AnalyzingResourceCreator.DecodedMacro {
            val absoluteCursor = reader.absoluteCursor
            val skippingCursor = reader.skippingCursor
            // The macro doesn't need to know about mappings elsewhere and vice versa, since its AnalyzingResult is combined completely separately
            val macroReader = reader.copyWithoutMapping()
            val content =  StringContent(
                readMacro(macroReader, easyNewLine),
                OffsetProcessedInputCursorMapper(absoluteCursor)
                    .combineWith(macroReader.cursorMapper)
                    .combineWith(OffsetProcessedInputCursorMapper(-absoluteCursor)),
                StringEscaper.Identity
            )
            reader.copyFromWithoutMapping(macroReader) // Skip ahead in the original reader too
            val endsInNewline = reader.cursor > 0 && reader.peek(-1) == '\n'
            val macroTargetRange = StringRange(skippingCursor, if(endsInNewline) max(skippingCursor, reader.skippingCursor - 1) else reader.skippingCursor)
            return AnalyzingResourceCreator.DecodedMacro(content, reader.cursorMapper.mapToSource(macroTargetRange))
        }
    }

    object VanillaBreakpointConditionParser : BreakpointConditionParser {
        override fun parseCondition(condition: String?, hitCondition: String?): BreakpointCondition {
            //TODO
            return object : BreakpointCondition {
                override fun checkCondition(source: CommandSourceStack): Boolean {
                    return true
                }

                override fun checkHitCondition(source: CommandSourceStack): Boolean {
                    return true
                }

            }
        }
    }

    class NestedVanillaClosure(override val startLanguage: Language) : Language.LanguageClosure {
        override fun endsClosure(reader: DirectiveStringReader<*>, skipNewLine: Boolean): Boolean {
            val startCursor = reader.cursor
            reader.skipWhitespace(skipNewLine)
            val result = reader.canRead() && reader.peek() == '}'
            reader.cursor = startCursor
            return result
        }

        override fun skipClosureEnd(reader: DirectiveStringReader<*>, skipNewLine: Boolean) {
            reader.skipWhitespace(skipNewLine)
            reader.skip()
        }
    }

    class InlineTagRule<Context: CommandParserState, TPredicate: Any> : Rule<Context, TPredicate>  {
        override fun parse(state: ParseState<Context>): TPredicate? {
            if(state.input() !is InlineTagPackratParsingCallbacks<*, *>) {
                return null
            }
            @Suppress("UNCHECKED_CAST")
            return parseInner(state, state.input() as InlineTagPackratParsingCallbacks<TPredicate, *>)
        }

        private fun <TagEntry: Any> parseInner(state: ParseState<Context>, context: InlineTagPackratParsingCallbacks<TPredicate, TagEntry>): TPredicate? {
            val reader = state.input().reader()
            val cursor = state.mark()
            if(!isReaderInlineResources(reader))
                return null

            val registry = context.`command_crafter$getRegistry`()
            val registryKey = context.`command_crafter$getRegistryKey`()

            val directiveReader = reader as DirectiveStringReader<*>
            try {
                if(directiveReader.resourceCreator is AnalyzingResourceCreator) {
                    val isInlineTag = directiveReader.canRead() && directiveReader.peek() == '['
                    val analyzingResult = PackratParserAdditionalArgs.analyzingResult.getOrNull()?.analyzingResult
                    @Suppress("UNCHECKED_CAST")
                    val parsed = analyzeRegistryTagTuple(directiveReader as DirectiveStringReader<AnalyzingResourceCreator>, registry, analyzingResult == null, false)
                    analyzingResult?.combineWith(parsed.analyzingResult)
                    return if(isInlineTag) context.`command_crafter$getPredicate`(HolderSet.empty()) else null
                }
                val parsed = parseRegistryTagTuple(directiveReader, registry, registryKey)
                if(parsed is RawResourceRegistryEntryList<*>) {
                    PackratParserAdditionalArgs.stringifiedArgument.getOrNull()?.run {
                        stringified.add(Either.left("#"))
                        stringified.add(Either.right(parsed.resource))
                    }
                    return context.`command_crafter$getPredicate`(HolderSet.empty())
                }
                return context.`command_crafter$getPredicate`(parsed)
            } catch(e: Exception) {
                state.errorCollector().store(cursor, Suggestion.EMPTY, e)
            }
            return null
        }
    }

    interface CursorAwareException {
        fun `command_crafter$getCursor`(): Int
    }

    class CursorAwareExceptionWrapper(exception: Exception, val cursor: Int) : Exception(exception.message, exception), CursorAwareException {
        override fun `command_crafter$getCursor`(): Int {
            return cursor
        }
    }
}