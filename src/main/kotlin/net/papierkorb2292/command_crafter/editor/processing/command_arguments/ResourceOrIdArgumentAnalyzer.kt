package net.papierkorb2292.command_crafter.editor.processing.command_arguments

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.exceptions.CommandSyntaxException
import net.minecraft.commands.arguments.ResourceOrIdArgument
import net.minecraft.commands.arguments.SerializableArgument
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.registries.codec.RegistryFileCodec
import net.minecraft.nbt.EndTag
import net.minecraft.nbt.StringTag
import net.minecraft.nbt.Tag
import net.minecraft.resources.Identifier
import net.minecraft.util.parsing.packrat.commands.CommandParserState
import net.papierkorb2292.command_crafter.editor.processing.AnalyzingResourceCreator
import net.papierkorb2292.command_crafter.editor.processing.IdArgumentTypeAnalyzer.analyzeForId
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs.StringRangeTreeBranchingArgument
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs.allowMalformed
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs.analyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs.furthestAnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.PackratParserAdditionalArgs.nbtStringRangeTreeBuilder
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.NbtSuggestionResolver
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTree
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTree.PartialBuilder
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.TreeOperations
import net.papierkorb2292.command_crafter.mixin.editor.processing.ResourceOrIdArgumentAccessor
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader
import net.papierkorb2292.command_crafter.parser.helper.NodeAnalyzingExecutor
import org.apache.commons.lang3.mutable.MutableObject

class ResourceOrIdArgumentAnalyzer : CommandArgumentAnalyzerService {
    companion object {
        val shouldSkipResourceOrIdSuggestions = ScopedValue.newInstance<Boolean>()

        /**
         * Reads the ResourceOrIdArgument from the reader and analyzes it
         */
        fun analyzeReader(
            type: ResourceOrIdArgument<*, *>,
            result: AnalyzingResult,
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            range: StringRange,
            analyzingExecutor: NodeAnalyzingExecutor,
        ) {
            val grammar = (type as ResourceOrIdArgumentAccessor).grammar
            val codec = (type as ResourceOrIdArgumentAccessor).codec
            val registryKey = (type as ResourceOrIdArgumentAccessor).registryKey

            val treeBuilder = StringRangeTree.Builder<Tag>()
            val partialBuilder = PartialBuilder<Tag>()

            ScopedValue.where(nbtStringRangeTreeBuilder, StringRangeTreeBranchingArgument<Tag>(partialBuilder))
                .where(allowMalformed, true)
                .where(analyzingResult, PackratParserAdditionalArgs.AnalyzingResultBranchingArgument(result.copyInput()))
                .where(furthestAnalyzingResult, MutableObject(0 to null))
                .call<_, Nothing> {
                    val parsed = try {
                        val parsed = grammar.parseForCommands(CommandParserState.Simple(reader))
                        parsed
                    } catch(_: CommandSyntaxException) {
                        val node = partialBuilder.pushNode()
                        node.node = EndTag.INSTANCE
                        node.nodeAllowedStart = range.start
                        node.startCursor = range.start
                        node.endCursor = range.end
                        ResourceOrIdArgument.InlineResult<Any, Tag>(EndTag.INSTANCE)
                    }

                    val treeRoot: Tag

                    when(parsed) {
                        is ResourceOrIdArgument.ReferenceResult<*, *> -> {
                            // Analyze up until the next space instead of just analyzing the given range,
                            // because otherwise it can analyze the entire rest of the line when invoked through tryAnalyzeNextNode,
                            // which is especially problematic for macros, where there might be more nodes later in the line
                            var argumentEndCursor = range.start
                            while(argumentEndCursor < reader.string.length && reader.string[argumentEndCursor] != ' ')
                                argumentEndCursor++

                            val argumentRange = StringRange(range.start, argumentEndCursor)

                            analyzeForId(
                                parsed.key.identifier(),
                                PackContentFileType.getOrCreateTypeForDynamicRegistry(registryKey),
                                argumentRange,
                                result,
                                reader
                            )

                            treeRoot = StringTag.valueOf(parsed.key.identifier().toString())
                            treeBuilder.addNode(treeRoot, argumentRange, argumentRange.start)
                        }

                        is ResourceOrIdArgument.InlineResult -> {
                            // Only popAnalyzingResult for inline results, because reference results already get their own syntax highlighting and such from analyzeForId
                            PackratParserAdditionalArgs.popAnalyzingResult(result, null)
                            treeRoot = parsed.value
                            partialBuilder.addToBasicBuilder(treeBuilder)
                        }
                    }

                    analyzingExecutor.submit { // This part isn't necessary to generate most of the semantic tokens (except for within strings, but we can ignore those for the macro parser)
                        val isInline = parsed is ResourceOrIdArgument.InlineResult

                        val inlineOrReferenceCodec = RegistryFileCodec.create(registryKey, codec, true)

                        val tree = treeBuilder.build(treeRoot)
                        var treeOperations = TreeOperations.forNbt(
                            tree,
                            reader
                        ).withSuggestionResolver(NbtSuggestionResolver(reader) { nbtString: StringTag ->
                            Identifier.tryParse(nbtString.value()) == null
                        })
                        if(!isInline)
                            treeOperations = treeOperations.withDiagnosticSeverity(null)
                        treeOperations.analyzeFull(result, inlineOrReferenceCodec)
                    }
                }
        }

        /**
         * Tries analyzing a ResourceOrIdArgument at the given cursor, assuming that a different argument already matched the input
         */
        fun analyzeEmpty(
            type: ResourceOrIdArgument<*, *>,
            result: AnalyzingResult,
            reader: DirectiveStringReader<AnalyzingResourceCreator>,
            position: Int,
            analyzingExecutor: NodeAnalyzingExecutor,
        ) {
            val codec = (type as ResourceOrIdArgumentAccessor).codec
            val registryKey = (type as ResourceOrIdArgumentAccessor).registryKey

            val treeBuilder = StringRangeTree.Builder<Tag>()
            val treeRoot = EndTag.INSTANCE

            treeBuilder.addNode(treeRoot, StringRange.at(position), position)

            analyzingExecutor.submit { // This part doesn't generate semantic tokens
                val inlineOrReferenceCodec = RegistryFileCodec.create(registryKey, codec, true)

                val tree = treeBuilder.build(treeRoot)
                TreeOperations.forNbt(
                    tree,
                    reader
                ).withSuggestionResolver(NbtSuggestionResolver(reader) { nbtString: StringTag ->
                    Identifier.tryParse(nbtString.value()) == null
                }).withDiagnosticSeverity(null)
                    .analyzeFull(result, inlineOrReferenceCodec)
            }
        }
    }

    override val argumentTypes: List<Class<out ResourceOrIdArgument<*, *>>>
        get() = listOf(ResourceOrIdArgument::class.java)

    override fun analyze(
        context: CommandContext<SuggestionContext>,
        type: SerializableArgument.BrigadierWrapper<*>,
        range: StringRange,
        name: String,
        reader: DirectiveStringReader<AnalyzingResourceCreator>,
        analyzingExecutor: NodeAnalyzingExecutor,
        result: AnalyzingResult,
    ) {
        analyzeReader(type.argument() as ResourceOrIdArgument<*, *>, result, reader, range, analyzingExecutor)
    }
}