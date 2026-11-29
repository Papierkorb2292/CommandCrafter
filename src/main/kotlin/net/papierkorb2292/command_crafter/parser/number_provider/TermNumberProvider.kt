package net.papierkorb2292.command_crafter.parser.number_provider

import com.mojang.brigadier.StringReader
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.context.CommandContextBuilder
import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.datafixers.util.Either
import com.mojang.serialization.*
import com.mojang.serialization.codecs.RecordCodecBuilder
import it.unimi.dsi.fastutil.chars.CharList
import it.unimi.dsi.fastutil.chars.CharSet
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.Holder
import net.minecraft.core.HolderGetter
import net.minecraft.core.HolderLookup
import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.nbt.NbtOps
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.util.parsing.packrat.*
import net.minecraft.util.parsing.packrat.Dictionary
import net.minecraft.util.parsing.packrat.commands.*
import net.papierkorb2292.command_crafter.editor.debugger.helper.plus
import net.papierkorb2292.command_crafter.editor.processing.AnalyzingResourceCreator
import net.papierkorb2292.command_crafter.editor.processing.IdArgumentTypeAnalyzer
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.TokenType
import net.papierkorb2292.command_crafter.editor.processing.TokenType.Companion.PARAMETER
import net.papierkorb2292.command_crafter.editor.processing.codecmod.*
import net.papierkorb2292.command_crafter.editor.processing.helper.*
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.MalformedStringDecoderAnalyzing
import net.papierkorb2292.command_crafter.helper.getOrFalse
import net.papierkorb2292.command_crafter.helper.getOrNull
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader
import net.papierkorb2292.command_crafter.parser.NamespacedIdRule
import net.papierkorb2292.command_crafter.parser.helper.REGISTRY_AWARE_STATE_CODEC
import net.papierkorb2292.command_crafter.parser.helper.repeatUntilInputEnd
import net.papierkorb2292.command_crafter.parser.helper.wrapTermSkipToNextEntryIfMalformed
import net.papierkorb2292.command_crafter.parser.helper.wrapTermWithSemanticToken
import net.papierkorb2292.command_crafter.parser.languages.VanillaLanguage
import org.apache.commons.lang3.mutable.MutableObject
import org.eclipse.lsp4j.*
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.stream.Collectors
import java.util.stream.Stream
import kotlin.Any
import kotlin.AssertionError
import kotlin.Boolean
import kotlin.Char
import kotlin.Int
import kotlin.NotImplementedError
import kotlin.Nothing
import kotlin.Pair
import kotlin.String
import kotlin.Suppress
import kotlin.assert
import kotlin.jvm.optionals.getOrNull
import kotlin.to

/**
 * A transpiler from a custom expression syntax to number providers
 */
object TermNumberProvider {
    private val mapCodecs = mutableSetOf<MapCodec<*>>()
    val DISALLOW_EXPRESSIONS = ScopedValue.newInstance<Boolean>()

    fun register() {
        val intCodec = getProviderCodec(INT_NUMBER_PROVIDER_TYPE)
        Registry.register(
            BuiltInRegistries.CONTEXT_INT_PROVIDER_TYPE,
            Identifier.fromNamespaceAndPath("command_crafter", "term"),
            intCodec
        )
        val floatCodec = getProviderCodec(FLOAT_NUMBER_PROVIDER_TYPE)
        Registry.register(
            BuiltInRegistries.CONTEXT_FLOAT_PROVIDER_TYPE,
            Identifier.fromNamespaceAndPath("command_crafter", "term"),
            floatCodec
        )
        mapCodecs += intCodec
        mapCodecs += floatCodec
    }

    fun <T: Any> disallowCodecTermSuggestions(codec: Codec<T>): Codec<T> = Codec.of(
        codec,
        codec.withConditionalScopedValue(CodecTransformers.REGISTRY_SUGGESTIONS_BLACKLIST, mapCodecs) { DISALLOW_EXPRESSIONS.getOrFalse() }
    )

    private val VAR_NAME_CODEC = Codec.STRING.validate { name ->
        if(name.isEmpty()) return@validate DataResult.error { "Variable name must not be empty" }
        for((index, c) in name.withIndex()) {
            if(!isAllowedInVarName(c, index == 0)) {
                return@validate return@validate DataResult.error { "Illegal character in variable name: '$c'" }
            }
        }
        DataResult.success(name)
    }

    private val AVAILABLE_VARS_DECODER = object : Decoder<Map<String, Any?>> {
        override fun <T: Any> decode(ops: DynamicOps<T>, input: T): DataResult<com.mojang.datafixers.util.Pair<Map<String, Any?>, T>> =
            ops.getMapValues(input).map { entries ->
                com.mojang.datafixers.util.Pair.of(
                    entries
                        .filter {
                            @Suppress("SENSELESS_COMPARISON") // Even though pair is null marked, JsonOps still puts null into it >:(
                            it.first != null && it.second != null
                        }
                        .collect(Collectors.toMap({ ops.getStringValue(it.first).orThrow }, { it.second }))
                    , ops.empty()
                )
            }
    }

    private fun <TNumberProvider: Any> getExpressionCodec(type: NumberProviderType<TNumberProvider>, isRoot: Boolean): Codec<Expression<TNumberProvider>> {
        // Use a special decoder for the language server, which puts errors at the correct location in the string
        // and offers analyzing (semantic tokens, completions, etc.)
        val varsDecoder = (if(isRoot) AVAILABLE_VARS_DECODER.fieldOf("inputs").decoder() else AVAILABLE_VARS_DECODER).decodeParent().onlyContextBehavior()
        val stringAnalyzing = MalformedStringDecoderAnalyzing({
            varsDecoder.parse(it).result().getOrNull()
        }, { vars, result, behavior, reader, string, analyzingBehavior ->
            val grammar = buildExpressionGrammar<_, CommandArgumentParser.RegistryAwareState>(
                type,
                if(vars != null)
                    AnalyzingVariableData(vars + type.constants.map { it.first }.associateWith { null }, analyzingBehavior)
                else null
            )

            ScopedValue.where(PackratParserAdditionalArgs.analyzingResult, PackratParserAdditionalArgs.AnalyzingResultBranchingArgument(result.copyInput()))
                .where(PackratParserAdditionalArgs.allowMalformed, true)
                .where(PackratParserAdditionalArgs.furthestAnalyzingResult, MutableObject(0 to null))
                .call<_, Nothing> {
                    try {
                        grammar.parseForCommands(CommandArgumentParser.RegistryAwareState.Simple(reader, behavior.registries ?: return@call))
                    } catch(_: CommandSyntaxException) {}
                    val range = StringRange(0, string.content.length)
                    PackratParserAdditionalArgs.popAnalyzingResult(result, range)
                    // Add packrat suggestions and don't conflict with the syntax node from popAnalyzingResult on the language channel
                    result.addContinuouslyMappedPotentialSyntaxNode(AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL + "_packrat", range, object : PotentialSyntaxNode {
                        override fun getCompletions(cursor: Int, context: CompletionContext?): CompletableFuture<List<CompletionItem>> {
                            val line = AnalyzingResult.getPositionFromCursor(cursor, result.mappingInfo).line
                            val input = reader.string.substring(0, result.mappingInfo.cursorMapper.mapToTarget(cursor))
                            val completions = ScopedValue.where(PackratParserAdditionalArgs.allowMalformed, true).call<CompletableFuture<List<CompletionItem>>, Nothing> {
                                grammar.parseForSuggestions(
                                    CommandContextBuilder(
                                        reader.resourceCreator.commandTree.dispatcher,
                                        reader.resourceCreator.source,
                                        reader.resourceCreator.commandTree.dispatcher.root,
                                        0
                                    ).build(input),
                                    CommandArgumentParser.RegistryAwareState.FACTORY,
                                    SuggestionsBuilder(input, input.lowercase(Locale.ROOT), 0)
                                ).thenApply { suggestions ->
                                    suggestions.list.map { it.toCompletionItem(reader, line, cursor) }
                                }
                            }
                            return completions
                        }
                  })
            }
        })
        val analyzingDecoder = stringAnalyzing.wrapDecoder(Codec.PASSTHROUGH.flatMap { dynamic ->
            val registries = ExtraDecoderBehavior.getCurrentBehavior(dynamic.ops)?.registries ?: return@flatMap DataResult.error { "No registries available" }
            val vars = varsDecoder.parse(dynamic).result().getOrNull()
            val grammar = buildExpressionGrammar<_, CommandArgumentParser.RegistryAwareState>(
                type,
                if(vars != null)
                    AnalyzingVariableData<Nothing>(vars + type.constants.map { it.first }.associateWith { null }, null)
                else null
            )
            Codec.STRING.parse(dynamic).flatMap { string ->
                try {
                    val reader = StringReader(string)
                    val expression = grammar.parseForCommands(CommandArgumentParser.RegistryAwareState.Simple(reader, registries))
                    stringAnalyzing.onParsed()
                    DataResult.success(expression)
                } catch(e: CommandSyntaxException) {
                    stringAnalyzing.onParsed(e.cursor, e.message)
                    DataResult.error { e.message!! }
                }
            }
        })

        val grammar = buildExpressionGrammar<_, CommandArgumentParser.RegistryAwareState>(type)

        return REGISTRY_AWARE_STATE_CODEC.flatXmap(
            { state ->
                try {
                    DataResult.success(grammar.parseForCommands(state)) // The grammar always reads until the end of the string
                } catch(e: CommandSyntaxException) {
                    DataResult.error { e.message!! }
                }
            },
            { throw NotImplementedError("Terms can't be encoded") }
        ).conditionalDecode({ !VanillaLanguage.IS_ANALYZING_COMMANDS.getOrFalse() }, analyzingDecoder)
    }

    /**
     * Gets the map codec that can decode a term into normal number providers. This codec can't be used for encoding.
     */
    private fun <TNumberProvider: Any> getProviderCodec(type: NumberProviderType<TNumberProvider>): MapCodec<TNumberProvider> {
        val inputCodec = Codec.either(getExpressionCodec(type, false), type.inlineCodec).xmap(
            { either -> either.map({ it }, { DirectExpression(Holder.direct(it)) }) },
            Either<Expression<TNumberProvider>, TNumberProvider>::left
        )
        return RecordCodecBuilder.mapCodec {
            it.group(
                getExpressionCodec(type, true).fieldOf("term").forGetter { throw NotImplementedError("Terms can't be encoded") },
                Codec.unboundedMap(VAR_NAME_CODEC, inputCodec).optionalFieldOf("inputs", mapOf()).forGetter { throw NotImplementedError("Terms can't be encoded") },
            ).apply(it, ::ParsedProvider)
        }.flatXmap(
            { parsedProvider -> parsedProvider.resolve(type).map {
                holder -> holder.unwrap().map(
                { type.referenceWrapper(holder) }, // Can't return reference holders directly, so wrap them in another provider instead (for example in a sum)
                { it }
                )
            } },
            { throw NotImplementedError("Terms can't be encoded") }
        ).conditionalDecode({ !DISALLOW_EXPRESSIONS.getOrFalse() }, object : MapDecoder<TNumberProvider> {
            override fun <T: Any> decode(
                ops: DynamicOps<T>,
                input: MapLike<T>,
            ): DataResult<TNumberProvider> = DataResult.error { "Expressions are not allowed here, they're not covered by the transpiler" }

            override fun <T: Any> keys(ops: DynamicOps<T>) = Stream.empty<T>()
            override fun <T: Any> compressor(ops: DynamicOps<T>): KeyCompressor<T> =
                throw AssertionError("Compressor should not be used for this decoder")
        })
    }

    private val INCORRECT_ARG_COUNT_EXCEPTION = DynamicCommandExceptionType { Component.literal("Incorrect number of arguments for function '$it'") }


    private fun <TNumberProvider: Any, TState : CommandArgumentParser.RegistryAwareState> buildExpressionGrammar(type: NumberProviderType<TNumberProvider>, analyzingVariables: AnalyzingVariableData<*>? = null): Grammar<TState, Expression<TNumberProvider>> {
        val dict = Dictionary<TState>()

        // This term allows any amount of standalone terms with infix operators between them
        val operatorTermAtom = Atom<Expression<TNumberProvider>>("operator_term")
        // This term doesn't allow infix operators
        val standaloneTermAtom = Atom<Expression<TNumberProvider>>("standalone_term")
        // Like operator_term, but always parses until the end of the string
        val rootTermAtom = Atom<Expression<TNumberProvider>>("root_term")

        val infixAtom = Atom<NumberProviderInfix<TNumberProvider>>("infix")
        dict.put(infixAtom, Term.alternative(
            *type.infixOperations.map { infix ->
                Term.sequence(StringReaderTerms.character<TState>(infix.name), Term.cut(), Term.marker(infixAtom, infix))
            }.toTypedArray()
        )) { scope ->
            scope.getOrThrow(infixAtom)
        }

        val infixTermPairAtom = Atom<Pair<NumberProviderInfix<TNumberProvider>, Expression<TNumberProvider>>>("infix_term_pair")
        val infixTermPairRule = dict.put(infixTermPairAtom, Term.sequence(
            dict.named(infixAtom),
            dict.named(standaloneTermAtom)
        )) { scope ->
            scope.getOrThrow(infixAtom) to scope.getOrThrow(standaloneTermAtom)
        }

        val infixTermPairListAtom = Atom<List<Pair<NumberProviderInfix<TNumberProvider>, Expression<TNumberProvider>>>>("infix_term_pair_list")

        val operatorTermRule = dict.put(operatorTermAtom, Term.sequence(
            dict.named(standaloneTermAtom),
            Term.repeated(infixTermPairRule, infixTermPairListAtom)
        )) { scope ->
            buildInfixExpression(scope.getOrThrow(standaloneTermAtom), scope.getOrThrow(infixTermPairListAtom))
        }

        val parenthesesAtom = Atom<Expression<TNumberProvider>>("parentheses")
        dict.put(parenthesesAtom, Term.sequence(
            StringReaderTerms.character('('),
            Term.cut(),
            dict.named(operatorTermAtom),
            StringReaderTerms.character(')')
        )) { scope ->
            scope.getAnyOrThrow(operatorTermAtom)
        }

        val nbtAtom = Atom<Dynamic<*>>("tag")
        dict.put(nbtAtom, TagParseRule(NbtOps.INSTANCE))

        // Numbers are parsed as SNBT so we get all the nice syntax
        val numberAtom = Atom<Expression<TNumberProvider>>("number")
        dict.putComplex(numberAtom, dict.named(nbtAtom)) { state ->
            val result = type.numberDecoder.decode(state.scope().getOrThrow(nbtAtom))
            if(result.isSuccess) {
                DirectExpression(Holder.direct(result.result().get().first))
            } else {
                state.errorCollector().store(state.mark(), result.error().get().message())
                null
            }
        }

        val negatedTerm = Atom<Expression<TNumberProvider>>("negated")
        dict.put(negatedTerm, dict.named(standaloneTermAtom)) { scope ->
            UnaryExpression(scope.getOrThrow(standaloneTermAtom), true, type.negateFactory)
        }

        val referenceIdAtom = Atom<Identifier>("reference_id")
        val referenceIdRule = dict.put(referenceIdAtom, NamespacedIdRule())
        val referenceHolderAtom = Atom<Holder<TNumberProvider>>("holder")
        dict.put(referenceHolderAtom, NumberProviderReferenceRule(referenceIdRule, type.registryKey))
        val referenceAtom = Atom<Expression<TNumberProvider>>("reference")
        dict.put(referenceAtom, dict.named(referenceHolderAtom)) { scope ->
            DirectExpression(scope.getOrThrow(referenceHolderAtom))
        }

        val functionNameAtom = Atom<NumberProviderFunction<TNumberProvider>>("function_name")
        dict.put(functionNameAtom, wrapTermWithSemanticToken(Term.alternative(
            *type.functions.map { function ->
                Term.sequence(StringReaderTerms.word<TState>(function.name), Term.cut(), Term.marker(functionNameAtom, function))
            }.toTypedArray()), TokenType.MACRO)
        ) { scope ->
            scope.getOrThrow(functionNameAtom)
        }
        val functionArgs = Atom<List<Expression<TNumberProvider>>>("function_args")
        val functionCallAtom = Atom<Expression<TNumberProvider>>("function_call")
        dict.putComplex(functionCallAtom, Term.sequence(
            dict.named(functionNameAtom),
            StringReaderTerms.character('('),
            Term.repeatedWithTrailingSeparator(operatorTermRule, functionArgs, StringReaderTerms.character(',')),
            StringReaderTerms.character(')')
        )) { state ->
            val function = state.scope().getOrThrow(functionNameAtom)
            val args = state.scope().getOrThrow(functionArgs)
            if(function.argumentCountMatcher(args.size))
                CompoundExpression(args, function.determined, function.factory)
            else {
                state.errorCollector().store(state.mark(), DelayedException.create(INCORRECT_ARG_COUNT_EXCEPTION, function.name))
                null
            }
        }

        val variableNameAtom = Atom<String>("variable_name")
        dict.put(variableNameAtom, VariableNameParseRule(analyzingVariables))
        val variableAtom = Atom<Expression<TNumberProvider>>("variable")
        dict.put(variableAtom, dict.named(variableNameAtom)) { scope ->
            VariableExpression(scope.getOrThrow(variableNameAtom))
        }

        dict.put(standaloneTermAtom, wrapTermSkipToNextEntryIfMalformed(Term.alternative(
            Term.sequence(getNumberLookahead(), dict.named(numberAtom)), // Don't cut here, because '-' still has one other case
            Term.sequence(Term.positiveLookahead(StringReaderTerms.character('-')), StringReaderTerms.character('-'), Term.cut(), dict.named(negatedTerm)), // With lookahead to not show an error about '-', the other errors are better
            dict.named(variableAtom),
            dict.named(referenceAtom),
            dict.named(functionCallAtom),
            dict.named(parenthesesAtom)
        ), CharSet.of(*(type.infixOperations.map { it.name } + ')' + ',').toCharArray()), numberAtom) {
            // Arbitrary default value for malformed expressions
            DirectExpression(Holder.direct(type.numberDecoder.decode(JavaOps.INSTANCE, 0).orThrow.first))
        }) { scope ->
            scope.getAnyOrThrow(numberAtom, negatedTerm, referenceAtom, functionCallAtom, variableAtom, parenthesesAtom)
        }

        val rootRule = dict.put(rootTermAtom, Term.sequence(
            dict.named(standaloneTermAtom),
            repeatUntilInputEnd(infixTermPairRule, infixTermPairListAtom)
        )) { scope ->
            buildInfixExpression(scope.getOrThrow(standaloneTermAtom), scope.getOrThrow(infixTermPairListAtom))
        }

        return Grammar(dict, rootRule)
    }

    /**
     * Recursively searches for the infix with the highest precedence level and builds it
     */
    private fun <TNumberProvider : Any> buildInfixExpression(start: Expression<TNumberProvider>, infixTerms: List<Pair<NumberProviderInfix<TNumberProvider>, Expression<TNumberProvider>>>): Expression<TNumberProvider> {
        if(infixTerms.isEmpty())
            return start
        if(infixTerms.size == 1)
            return BinaryExpression(start, infixTerms[0].second, true, infixTerms[0].first.factory)
        var nextInfixIndex = -1
        var currentPrecedenceLevel = 0
        for((index, infix) in infixTerms.withIndex()) {
            // If the precedenceLevel is larger, or it is equal but the infix comes later in the string,
            // the infix should be evaluated later. So it is used as the outer wrapper around the left and the right expression.
            if(infix.first.precedenceLevel >= currentPrecedenceLevel) {
                nextInfixIndex = index
                currentPrecedenceLevel = infix.first.precedenceLevel
            }
        }
        val (infix, rightStart) = infixTerms[nextInfixIndex]
        return BinaryExpression(
            buildInfixExpression(start, infixTerms.subList(0, nextInfixIndex)),
            buildInfixExpression(rightStart, infixTerms.subList(nextInfixIndex + 1, infixTerms.size)),
            true,
            infix.factory
        )
    }

    private fun <TState : CommandParserState> getNumberLookahead() = Term.positiveLookahead(object : StringReaderTerms.TerminalCharacters<TState>(CharList.of()) {
        override fun isAccepted(value: Char): Boolean = when(value) {
            '+', '-', '.', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> true
            else -> false
        }
    })

    private fun isAllowedInVarName(c: Char, isFirst: Boolean): Boolean = (c in 'a'..'z') || (c in 'A'..'Z') || (!isFirst && c in '0'..'9') || c == '_'

    private val UNKNOWN_INPUT_ERROR = DynamicCommandExceptionType { Component.literal("Unknown input '$it'") }

    /**
     * Helper class to recursively substitute variables in an expression and detect cycles
     */
    private class SubstitutionResolver<TNumberProvider: Any>(
        private val inputs: Map<String, Expression<TNumberProvider>>,
        private val type: NumberProviderType<TNumberProvider>,
    ) {
        private val instantiatedVariables = mutableMapOf<String, DataResult<Holder<TNumberProvider>>>()
        private val startedVariables = LinkedHashSet<String>()

        init {
            for((constant, value) in type.constants)
                instantiatedVariables[constant] = DataResult.success(Holder.direct(value))
        }

        fun resolveVariable(name: String) : DataResult<Holder<TNumberProvider>> {
            val instantiated = instantiatedVariables[name]
            if(instantiated != null)
                return instantiated
            if(startedVariables.contains(name)) {
                // Detected cycle
                val error = "Cyclic dependency: ${startedVariables.joinToString(" -> ") { "'$it'" }} -> '$name'" // Build error now, because startedVariables will change
                return DataResult.error { error }
            }
            val term = inputs[name] ?: return DataResult.error { UNKNOWN_INPUT_ERROR.create(name).message!! }
            startedVariables.addLast(name)
            val newInstance = instantiateTerm(term)
            assert(startedVariables.removeLast() == name)
            instantiatedVariables[name] = newInstance
            return newInstance
        }

        fun instantiateTerm(expression: Expression<TNumberProvider>): DataResult<Holder<TNumberProvider>> {
            return expression.instantiate(this)
        }

        fun isConstant(provider: Holder<TNumberProvider>): Boolean = provider.kind() == Holder.Kind.DIRECT && type.isConstant(provider.value())
        fun evaluateConstant(provider: TNumberProvider): TNumberProvider = type.constantEvaluator(provider)
    }

    private data class ParsedProvider<TNumberProvider: Any>(
        private val rootExpression: Expression<TNumberProvider>,
        private val inputs: Map<String, Expression<TNumberProvider>>,
    ) {
        fun resolve(type: NumberProviderType<TNumberProvider>): DataResult<Holder<TNumberProvider>> =
            SubstitutionResolver(inputs, type).instantiateTerm(rootExpression)
    }

    private interface Expression<TNumberProvider: Any> {
        fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>>
    }

    private data class DirectExpression<TNumberProvider: Any>(val provider: Holder<TNumberProvider>) : Expression<TNumberProvider> {
        override fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>> =
            DataResult.success(provider)
    }

    private data class CompoundExpression<TNumberProvider: Any>(val children: List<Expression<TNumberProvider>>, val determined: Boolean, val factory: (List<Holder<TNumberProvider>>) -> TNumberProvider) : Expression<TNumberProvider> {
        override fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>> {
            var instantiatedChildren = DataResult.success(listOf<Holder<TNumberProvider>>())
            for(child in children) {
                val childInstance = child.instantiate(substitutions)
                instantiatedChildren = instantiatedChildren.apply2({ prev, new  -> prev + new }, childInstance)
            }
            return instantiatedChildren.map { list ->
                val provider = factory(list)
                val optimized = if(determined && list.all { substitutions.isConstant(it) }) substitutions.evaluateConstant(provider) else provider
                Holder.direct(optimized)
            }
        }
    }

    private data class BinaryExpression<TNumberProvider: Any>(val first: Expression<TNumberProvider>, val second: Expression<TNumberProvider>, val determined: Boolean, val factory: (Holder<TNumberProvider>, Holder<TNumberProvider>) -> TNumberProvider) : Expression<TNumberProvider> {
        override fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>> {
            val left = first.instantiate(substitutions)
            val right = second.instantiate(substitutions)
            return left.apply2({ l, r ->
                val provider = factory(l, r)
                val optimized = if(determined && substitutions.isConstant(l) && substitutions.isConstant(r)) substitutions.evaluateConstant(provider) else provider
                Holder.direct(optimized)
            }, right)
        }
    }

    private data class UnaryExpression<TNumberProvider: Any>(val child: Expression<TNumberProvider>, val determined: Boolean, val factory: (Holder<TNumberProvider>) -> TNumberProvider) : Expression<TNumberProvider> {
        override fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>> =
            child.instantiate(substitutions).map {
                val provider = factory(it)
                val optimized = if(determined && substitutions.isConstant(it)) substitutions.evaluateConstant(provider) else provider
                Holder.direct(optimized)
            }
    }

    private data class VariableExpression<TNumberProvider: Any>(val variableName: String) : Expression<TNumberProvider> {
        override fun instantiate(substitutions: SubstitutionResolver<TNumberProvider>): DataResult<Holder<TNumberProvider>> =
            substitutions.resolveVariable(variableName)
    }

    class VariableNameParseRule<T: Any, TState : CommandParserState>(
        private val analyzingVariables: AnalyzingVariableData<T>? = null
    ) : Rule<TState, String>, SuggestionContext.Provider, Suggestion {
        override fun parse(state: ParseState<TState>): String? {
            val input = state.input().reader()
            input.skipWhitespace()
            val fullString = input.string
            val start = input.cursor
            var pos = start

            while(pos < fullString.length && isAllowedInVarName(fullString[pos], pos == start))
                pos++

            input.cursor = pos
            input.skipWhitespace()
            if(input.canRead() && (input.peek() == ':' || input.peek() == '(')) {
                input.cursor = pos
                return null // Should be interpreted as an id or function instead
            }
            input.cursor = pos

            val varName = fullString.substring(start, pos)

            if(analyzingVariables != null) {
                val inputExists = varName in analyzingVariables.availableVariables
                val variable = analyzingVariables.availableVariables[varName] // Could still be null, if the input is a constant

                // Analyze variable name
                val analyzingResultArg = PackratParserAdditionalArgs.analyzingResult.getOrNull()
                if(analyzingResultArg != null && input is DirectiveStringReader<*> && input.resourceCreator is AnalyzingResourceCreator) {
                    val analyzingResult = analyzingResultArg.analyzingResult
                    val range = StringRange(start, input.cursor)
                    analyzingResult.semanticTokens.addMultiline(range, PARAMETER, 0)

                    if(variable != null) {
                        if(analyzingVariables.analyzingBehavior != null) {
                            val baseMappingInfo = analyzingVariables.analyzingBehavior.baseMappingInfo
                            analyzingResult.addMappedActualSyntaxNode(range, object : ActualSyntaxNode {
                                override fun getHover(cursor: Int) = CompletableFuture.completedFuture(Hover(
                                    listOf(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(variable.toString())),
                                        analyzingResult.toFileRange(range)
                                ))

                                override fun getDefinition(cursor: Int): CompletableFuture<ActualSyntaxNode.Definition>? {
                                    @Suppress("UNCHECKED_CAST")
                                    val targetRange = analyzingVariables.analyzingBehavior.tryGetNodeRange(variable as T) ?: return null
                                    val absoluteRange = baseMappingInfo.cursorMapper.mapToSource(targetRange + baseMappingInfo.readSkippingChars)
                                    return CompletableFuture.completedFuture(ActualSyntaxNode.Definition(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(
                                        listOf(Location(
                                            input.resourceCreator.sourceFunctionUri,
                                            Range(AnalyzingResult.getPositionFromCursor(absoluteRange.start, baseMappingInfo), AnalyzingResult.getPositionFromCursor(absoluteRange.start, baseMappingInfo))
                                        ))), false)
                                    )
                                }
                            })
                        }
                    }
                } else if(!inputExists) {
                    // Return error due to unknown variable, but not during analyzing (so the rest of the expression is still analyzed)
                    state.errorCollector().store(start, this, DelayedException.create(UNKNOWN_INPUT_ERROR, varName))
                    return null
                }
            }

            if(pos == start) // Only check this now, so the error (with suggestions) can be added at the start of an expression
                return null

            return varName
        }

        override fun getSuggestions(context: CommandContext<out SuggestionContext>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
            val vars = analyzingVariables?.availableVariables?.keys ?: return builder.buildFuture()
            return SuggestionContext.suggest(vars, builder)
        }

        override fun asCommandSuggestions(): SuggestionContext.Provider = this
    }

    class NumberProviderReferenceRule<TNumberProvider : Any, TState : CommandArgumentParser.RegistryAwareState>(
        private val idParser: NamedRule<TState, Identifier>,
        private val registryId: ResourceKey<Registry<TNumberProvider>>,
    ) : Rule<TState, Holder<TNumberProvider>> {

        private val notFoundException = DynamicCommandExceptionType { Component.literal("Failed to get element $it from registry ${registryId.identifier()}") }
        private val invalidIdError = DelayedException.create(Identifier.ERROR_INVALID)

        private val packContentFileType = PackContentFileType.getOrCreateTypeForDynamicRegistry(registryId)

        override fun parse(state: ParseState<TState>): Holder<TNumberProvider>? {
            state.input().reader().skipWhitespace()
            val start = state.mark()
            val id = state.parse(idParser)
            if(id != null) {
                val result = state.input().registries().get(ResourceKey.create(registryId, id)).getOrNull()
                IdArgumentTypeAnalyzer.analyzePackrat(id, start, state.input().reader(), packContentFileType)

                if(result == null) {
                    // Error at the end of the id, so it's prioritized
                    state.errorCollector().store(start, getSuggestion(state.input().registries()), DelayedException.create(notFoundException, id.toString()))
                    state.restore(start) // This also stores the furthest analyzing result
                }
                return result
            } else {
                state.errorCollector().store(start, getSuggestion(state.input().registries()), invalidIdError)
                return null
            }
        }

        private fun getSuggestion(registries: HolderGetter.Provider): Suggestion = Suggestion {
            SuggestionContext.Provider { _, builder ->
                val lookup = (registries as? HolderLookup.Provider)?.lookup(registryId)?.getOrNull()
                    ?: return@Provider builder.buildFuture()
                val ids = lookup.listElementIds().map { it.identifier() }
                SuggestionContext.suggestResource(ids, builder)
            }
        }
    }

    /**
     * Contains all variables available to an expression, which the analyzer needs to know. Each variable name is mapped to the JSON/NBT object that it resolves to. Constants map to null.
     * If this is present, an error is returned if a variable is reference that doesn't exist. If analyzingBehavior is also present,
     * the variable names added to the analyzing result from [PackratParserAdditionalArgs]
     */
    data class AnalyzingVariableData<T: Any>(val availableVariables: Map<String, Any?>, val analyzingBehavior: ExtraDecoderBehavior.NodeAnalyzingBehavior<T>?)
}