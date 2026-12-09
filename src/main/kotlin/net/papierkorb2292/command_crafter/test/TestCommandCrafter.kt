package net.papierkorb2292.command_crafter.test

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.StringReader
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.context.CommandContextBuilder
import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.RootCommandNode
import com.mojang.serialization.DataResult
import net.fabricmc.fabric.api.gametest.v1.GameTest
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.commands.ParseContext
import net.minecraft.commands.arguments.*
import net.minecraft.commands.arguments.blocks.BlockPredicateArgument
import net.minecraft.commands.arguments.blocks.BlockStateArgument
import net.minecraft.commands.arguments.item.FunctionArgument
import net.minecraft.commands.arguments.item.ItemArgument
import net.minecraft.commands.arguments.item.ItemPredicateArgument
import net.minecraft.commands.functions.CommandParser
import net.minecraft.commands.functions.StringTemplate
import net.minecraft.commands.suggestions.SuggestionContext
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gametest.framework.GameTestHelper
import net.minecraft.nbt.ByteTag
import net.minecraft.nbt.ListTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.TagParser
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import net.minecraft.server.permissions.LevelBasedPermissionSet
import net.minecraft.tags.TagFile
import net.minecraft.util.context.ContextMap
import net.minecraft.world.flag.FeatureFlags
import net.minecraft.world.level.storage.loot.LootContext
import net.minecraft.world.level.storage.loot.LootParams
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProvider
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders
import net.minecraft.world.phys.Vec3
import net.papierkorb2292.command_crafter.editor.*
import net.papierkorb2292.command_crafter.editor.files.FileType
import net.papierkorb2292.command_crafter.editor.processing.*
import net.papierkorb2292.command_crafter.editor.processing.command_arguments.NbtPathArgumentAnalyzer
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.PotentialSyntaxNode
import net.papierkorb2292.command_crafter.editor.processing.helper.clampCompletionToCursor
import net.papierkorb2292.command_crafter.editor.processing.helper.differenceTo
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.DataObjectDecoding
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangePath
import net.papierkorb2292.command_crafter.editor.processing.symbols.ImmutableSymbolAccess
import net.papierkorb2292.command_crafter.helper.IntList.Companion.intListOf
import net.papierkorb2292.command_crafter.helper.lootRegistries
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.StringRangeTreeJsonReader
import net.papierkorb2292.command_crafter.editor.processing.string_range_tree.TreeOperations
import net.papierkorb2292.command_crafter.helper.runWithValueSwap
import net.papierkorb2292.command_crafter.mixin.editor.CommandBoxAccessor
import net.papierkorb2292.command_crafter.mixin.parser.ServerFunctionLibraryAccessor
import net.papierkorb2292.command_crafter.mixin.parser.ServerFunctionManagerAccessor
import net.papierkorb2292.command_crafter.parser.*
import net.papierkorb2292.command_crafter.parser.helper.*
import net.papierkorb2292.command_crafter.parser.languages.MacroAnalyzingCrawlerRunner
import net.papierkorb2292.command_crafter.parser.languages.VanillaLanguage
import net.papierkorb2292.command_crafter.string_range_gson.Strictness
import net.papierkorb2292.command_crafter.test.TestSnapshotHelper.assertEqualsSnapshot
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.spongepowered.asm.mixin.MixinEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.io.StringReader as JavaStringReader

object TestCommandCrafter {
    val projectDirectory = Path.of("").toAbsolutePath().parent.parent // Current directory is CommandCrafter/build/gametest/
    val snapshotDirectory = projectDirectory.resolve("tests/__snapshots__")
    val updatedSnapshotDirectory = projectDirectory.resolve("tests/__updated_snapshots__")
    val inputDirectory = projectDirectory.resolve("tests/inputs")

    val dummyCompletionContext = CompletionContext(CompletionTriggerKind.Invoked)

    val fileResultProcessing = Executors.newSingleThreadExecutor()

    fun <T> evaluateOnFileProcessingThread(block: () -> CompletableFuture<T>): CompletableFuture<T> =
        CompletableFuture.supplyAsync(block, fileResultProcessing).thenCompose { it }
    fun <T> evaluateOnFileProcessingThreadNullable(block: () -> CompletableFuture<T>?): CompletableFuture<T?> =
        CompletableFuture.supplyAsync(block, fileResultProcessing).thenCompose { it ?: CompletableFuture.completedFuture(null) }

    @GameTest
    fun exampleTest(context: GameTestHelper) {
        context.assertValueEqual(1, 1, Component.literal("example"))
        context.succeed()
    }

    @GameTest
    fun exampleSnapshotTest(context: GameTestHelper) {
        context.assertEqualsSnapshot("foo", Component.literal("example_snapshot"))
        context.succeed()
    }

    @GameTest
    fun auditMixins(context: GameTestHelper) {
        MixinEnvironment.getCurrentEnvironment().audit()
        context.succeed()
    }

    @GameTest
    fun testMacroInvocationCursorMapperEndingWithSegment(context: GameTestHelper) {
        val macroInvocation = StringTemplate.fromString("say $(greeting), $(name)!")
        val arguments = listOf("What's up", "your highness")
        @Suppress("CAST_NEVER_SUCCEEDS")
        val cursorMapper = macroInvocation.getCursorMapper(arguments)
        context.assertValueEqual(cursorMapper.sourceCursors, intListOf("".length, "say $(greeting)".length, "say $(greeting), $(name)".length),
            Component.literal("source_cursors"))
        context.assertValueEqual(cursorMapper.targetCursors, intListOf("".length, "say What's up".length, "say What's up, your highness".length), Component.literal("target_cursors"))
        context.assertValueEqual(cursorMapper.lengths, intListOf("say ".length, ", ".length, "!".length), Component.literal("lengths"))
        context.succeed()
    }

    @GameTest
    fun testMacroInvocationCursorMapperEndingWithVariable(context: GameTestHelper) {
        val macroInvocation = StringTemplate.fromString("say $(message)")
        val arguments = listOf("foo")
        @Suppress("CAST_NEVER_SUCCEEDS")
        val cursorMapper = macroInvocation.getCursorMapper(arguments)
        context.assertValueEqual(cursorMapper.sourceCursors, intListOf("".length, "say $(message)".length), Component.literal("source_cursors"))
        context.assertValueEqual(cursorMapper.targetCursors, intListOf("".length, "say foo".length), Component.literal("target_cursors"))
        context.assertValueEqual(cursorMapper.lengths, intListOf("say ".length, "".length), Component.literal("lengths"))
        context.succeed()
    }

    @GameTest
    fun testSplitProcessedInputCursorMapperContainsCursor(context: GameTestHelper) {
        val cursorMapper = SplitProcessedInputCursorMapper()
        cursorMapper.addMapping(10, 12, 5)
        cursorMapper.addMapping(20, 25, 2)
        context.assertTrue(cursorMapper.containsSourceCursor(11), Component.literal("source cursor in first mapping"))
        context.assertTrue(cursorMapper.containsTargetCursor(16), Component.literal("target cursor in first mapping"))
        context.assertFalse(cursorMapper.containsSourceCursor(17), Component.literal("source cursor between mappings"))
        context.assertFalse(cursorMapper.containsTargetCursor(20), Component.literal("target cursor between mappings"))
        context.assertTrue(cursorMapper.containsSourceCursor(21), Component.literal("source cursor in second mapping"))
        context.assertTrue(cursorMapper.containsTargetCursor(25), Component.literal("target cursor in second mapping"))
        context.assertFalse(cursorMapper.containsSourceCursor(22), Component.literal("source cursor at exclusive end of second mapping"))
        context.assertTrue(cursorMapper.containsSourceCursor(22, true), Component.literal("source cursor at inclusive end of second mapping"))
        context.succeed()
    }

    @GameTest
    fun testGetAndRemoveLocationsOfInterest(context: GameTestHelper) {
        val lines = listOf(
            "§first line",
            "second§ §line",
            "third line§",
        )
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(lines)

        context.assertValueEqual(processedLines, listOf(
            "first line",
            "second line",
            "third line",
        ), Component.literal("Removing marker characters"))

        context.assertValueEqual(markedLocations, listOf(
            FileLocation(Position(0, 0), 0),
            FileLocation(Position(1, 6), 17),
            FileLocation(Position(1, 7), 18),
            FileLocation(Position(2, 10), 33)
        ), Component.literal("Parsing marked locations"))

        context.succeed()
    }

    @GameTest
    fun testClampCompletionToCursor(context: GameTestHelper) {
        val markedLines = listOf(
            "first line§",
            "s§econd lin§e",
            "§third line",
        )
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)
        val mappingInfo = FileMappingInfo(processedLines)
        // A mapping that covers all the second line except the first and last character
        mappingInfo.cursorMapper.addMapping(
            markedLocations[1].absoluteCursor,
            markedLocations[1].absoluteCursor,
            markedLocations[2].absoluteCursor - markedLocations[1].absoluteCursor
        )

        context.assertValueEqual(
            markedLocations[1].position.clampCompletionToCursor(0, 0, mappingInfo),
            markedLocations[0].position,
            Component.literal("Clamp to previous line without cursor mapper")
        )
        context.assertValueEqual(
            markedLocations[1].position.clampCompletionToCursor(2, mappingInfo.accumulatedLineLengths[1], mappingInfo),
            markedLocations[3].position,
            Component.literal("Clamp to later line without cursor mapper")
        )
        context.assertValueEqual(
            markedLocations[3].position.clampCompletionToCursor(1, mappingInfo.cursorMapper.sourceCursors[0], mappingInfo),
            markedLocations[2].position,
            Component.literal("Clamp to previous line with cursor mapper")
        )
        context.assertValueEqual(
            markedLocations[0].position.clampCompletionToCursor(1, mappingInfo.cursorMapper.sourceCursors[0], mappingInfo),
            markedLocations[1].position,
            Component.literal("Clamp to later line with cursor mapper")
        )

        context.succeed()
    }

    @GameTest
    fun testSemanticTokensOverlay(context: GameTestHelper) {
        val baseTokens = SemanticTokensBuilder(FileMappingInfo(listOf()))
        val overlayTokens = SemanticTokensBuilder(FileMappingInfo(listOf()))
        val expectedTokens = SemanticTokensBuilder(FileMappingInfo(listOf()))

        baseTokens.add(0, 5, 10, TokenType.NUMBER, 0)
        overlayTokens.add(1, 5, 10, TokenType.STRING, 0)
        baseTokens.add(2, 0, 20, TokenType.NUMBER, 0)
        overlayTokens.add(2, 5, 10, TokenType.STRING, 0)
        baseTokens.add(3, 5, 10, TokenType.NUMBER, 0)
        overlayTokens.add(3, 0, 20, TokenType.STRING, 0)
        baseTokens.add(4, 0, 20, TokenType.NUMBER, 0)
        overlayTokens.add(4, 0, 5, TokenType.STRING, 0)
        overlayTokens.add(4, 15, 5, TokenType.STRING, 0)
        baseTokens.add(5, 0, 8, TokenType.NUMBER, 0)
        baseTokens.add(5, 8, 4, TokenType.NUMBER, 0)
        baseTokens.add(5, 12, 8, TokenType.NUMBER, 0)
        overlayTokens.add(5, 5, 10, TokenType.STRING, 0)
        baseTokens.add(5, 20, 10, TokenType.NUMBER, 0)

        expectedTokens.add(0, 5, 10, TokenType.NUMBER, 0)
        expectedTokens.add(1, 5, 10, TokenType.STRING, 0)
        expectedTokens.add(2, 0, 5, TokenType.NUMBER, 0)
        expectedTokens.add(2, 5, 10, TokenType.STRING, 0)
        expectedTokens.add(2, 15, 5, TokenType.NUMBER, 0)
        expectedTokens.add(3, 0, 20, TokenType.STRING, 0)
        expectedTokens.add(4, 0, 5, TokenType.STRING, 0)
        expectedTokens.add(4, 5, 10, TokenType.NUMBER, 0)
        expectedTokens.add(4, 15, 5, TokenType.STRING, 0)
        expectedTokens.add(5, 0, 5, TokenType.NUMBER, 0)
        expectedTokens.add(5, 5, 10, TokenType.STRING, 0)
        expectedTokens.add(5, 15, 5, TokenType.NUMBER, 0)
        expectedTokens.add(5, 20, 10, TokenType.NUMBER, 0)

        baseTokens.overlay(listOf(overlayTokens).iterator())

        context.assertValueEqual(baseTokens.build().data, expectedTokens.build().data, Component.literal("token data"))
        context.succeed()
    }

    @GameTest
    fun testRemoveTokensInRanges(context: GameTestHelper) {
        val actualTokens = SemanticTokensBuilder(FileMappingInfo(listOf()))
        val expectedTokens = SemanticTokensBuilder(FileMappingInfo(listOf()))

        actualTokens.add(0, 0, 5, TokenType.NUMBER, 0)
        actualTokens.add(0, 10, 5, TokenType.STRING, 0)
        actualTokens.add(0, 20, 5, TokenType.NUMBER, 0)
        actualTokens.add(1, 0, 10, TokenType.STRING, 0)
        actualTokens.add(1, 15, 10, TokenType.NUMBER, 0)
        actualTokens.add(2, 0, 10, TokenType.STRING, 0)
        actualTokens.add(3, 0, 20, TokenType.NUMBER, 0)
        actualTokens.add(4, 5, 5, TokenType.STRING, 0)

        expectedTokens.add(0, 0, 5, TokenType.NUMBER, 0)
        expectedTokens.add(0, 10, 2, TokenType.STRING, 0)
        expectedTokens.add(0, 22, 3, TokenType.NUMBER, 0)
        expectedTokens.add(1, 0, 5, TokenType.STRING, 0)
        expectedTokens.add(2, 5, 5, TokenType.STRING, 0)
        expectedTokens.add(3, 0, 5, TokenType.NUMBER, 0)
        expectedTokens.add(3, 15, 5, TokenType.NUMBER, 0)
        expectedTokens.add(4, 5, 5, TokenType.STRING, 0)

        actualTokens.removeTokensInRanges(listOf(
            Range(Position(0, 12), Position(0, 22)),
            Range(Position(1, 5), Position(2, 5)),
            Range(Position(3, 5), Position(3, 15))
        ))

        context.assertValueEqual(actualTokens.build().data, expectedTokens.build().data, Component.literal("token data"))
        context.succeed()
    }

    @GameTest
    fun testTokenPositionMapper(context: GameTestHelper) {
        // Test adding and removing characters (single-line shifts)
        run {
            val lines = listOf("0123456789")
            val sample = SemanticTokensBuilder(FileMappingInfo(lines))
            val expected = SemanticTokensBuilder(FileMappingInfo(lines))

            // Two tokens: one before the mapping and one after
            sample.add(0, 0, 1, TokenType.NUMBER, 0)
            sample.add(0, 5, 1, TokenType.NUMBER, 0)

            // Expect the second token to be shifted +2 chars
            expected.add(0, 0, 1, TokenType.NUMBER, 0)
            expected.add(0, 7, 1, TokenType.NUMBER, 0)

            val mapper = sample.TokenPositionMapper()
            // Move the source position from char 2 to char 4 (adds 2 characters)
            mapper.addMapping(Position(0, 2), Position(0, 4))

            context.assertValueEqual(sample.build().data, expected.build().data, Component.literal("token position mapper: add characters"))
        }

        run {
            val lines = listOf("0123456789")
            val sample = SemanticTokensBuilder(FileMappingInfo(lines))
            val expected = SemanticTokensBuilder(FileMappingInfo(lines))

            sample.add(0, 0, 1, TokenType.NUMBER, 0)
            sample.add(0, 5, 1, TokenType.NUMBER, 0)

            // Expect the second token to be shifted -1 char
            expected.add(0, 0, 1, TokenType.NUMBER, 0)
            expected.add(0, 4, 1, TokenType.NUMBER, 0)

            val mapper = sample.TokenPositionMapper()
            // Move the source position from char 2 to char 1 (removes 1 character)
            mapper.addMapping(Position(0, 2), Position(0, 1))

            context.assertValueEqual(sample.build().data, expected.build().data, Component.literal("token position mapper: remove characters"))
        }

        context.succeed()
    }

    @GameTest
    fun testSplitProcessedInputCursorMapperCombineWith(context: GameTestHelper) {
        val sourceMapper = SplitProcessedInputCursorMapper()
        val targetMapper = SplitProcessedInputCursorMapper()

        sourceMapper.addMapping(0, 0, 10)
        sourceMapper.addMapping(12, 10, 10)
        targetMapper.addMapping(0, 0, 8)
        targetMapper.addMapping(15, 8, 5)

        context.assertEqualsSnapshot(sourceMapper.combineWith(targetMapper), Component.literal("result"))

        val identityMapper = SplitProcessedInputCursorMapper()
        identityMapper.addMapping(0, 0, 10)
        identityMapper.addMapping(10, 10, 10)
        context.assertValueEqual(identityMapper.combineWith(identityMapper), identityMapper, Component.literal("combined identity mapper"))

        context.succeed()
    }

    @GameTest
    fun testAnalyzingResultAddOffset(context: GameTestHelper) {
        fun createTestAnalyzingResult(fileInfo: FileMappingInfo): AnalyzingResult {
            // All example data is chosen such that it can be compared when this method is called for the entire file once and for the end of the file once (and offset afterward)
            val result = AnalyzingResult(fileInfo, Position())
            val fileRange = StringRange(0, fileInfo.accumulatedLineLengths.last())

            // An example completion that just inserts "Example" at the cursor position everywhere in the file
            result.addPotentialSyntaxNode(
                AnalyzingResult.LANGUAGE_COMPLETION_CHANNEL,
                fileRange,
                object : PotentialSyntaxNode {
                    override fun getCompletions(
                        cursor: Int,
                        context: CompletionContext?
                    ) = CompletableFuture.completedFuture(listOf(CompletionItem().apply {
                        label = "Example"
                        textEdit = Either.forLeft(TextEdit().apply {
                            newText = "Example"
                            val pos = AnalyzingResult.getPositionFromCursor(cursor, fileInfo)
                            range = Range(pos, pos)
                        })
                    }))
                },
            )
            val lastPos = AnalyzingResult.getPositionFromCursor(fileRange.end, fileInfo)
            // An example error at the end of the file
            result.diagnostics += Diagnostic(Range(lastPos, lastPos), "Example")
            // An example semantic token at the end of the file
            result.semanticTokens.add(fileInfo.lines.lastIndex, fileInfo.lines.last().length, 0, TokenType.NUMBER, 0)

            return result
        }

        fun testForFile(firstFilePart: String, secondFilePart: String, description: String) {
            val firstPartLines = firstFilePart.lines()
            val fullResult = createTestAnalyzingResult(FileMappingInfo((firstFilePart + secondFilePart).lines()))
            val partialResult = createTestAnalyzingResult(FileMappingInfo(secondFilePart.lines()))
            val offsetResult = partialResult.addOffset(fullResult, Position(firstPartLines.lastIndex, firstPartLines.last().length), firstFilePart.length)

            val completionExamplePosition = firstFilePart.length + secondFilePart.length/2

            context.assertValueEqual(
                offsetResult.getCompletions(completionExamplePosition, dummyCompletionContext)!!.get(),
                fullResult.getCompletions(completionExamplePosition, dummyCompletionContext)!!.get(),
                Component.literal("completions from $description")
            )
            context.assertValueEqual(
                offsetResult.diagnostics,
                fullResult.diagnostics,
                Component.literal("diagnostics from $description")
            )
            context.assertValueEqual(
                offsetResult.semanticTokens.build().data,
                fullResult.semanticTokens.build().data,
                Component.literal("semantic tokens from $description")
            )
            context.assertValueEqual(
                offsetResult.semanticTokens.lastLine,
                fullResult.semanticTokens.lastLine,
                Component.literal("semantic tokens last line from $description")
            )
            context.assertValueEqual(
                offsetResult.semanticTokens.lastCursor,
                fullResult.semanticTokens.lastCursor,
                Component.literal("semantic tokens last cursor from $description")
            )
        }

        val multilineFirstPart = """
            This is
                an example
            text
        """.trimIndent()
        val multilineSecondPart = """
            Here's another
                example text
            but for only half the price
        """.trimIndent()
        val singlelineFirstPart = "Look at that: "
        val singlelineSecondPart = "<-- There's text there"

        testForFile(multilineFirstPart, multilineSecondPart, "multiline + multiline")
        testForFile(multilineFirstPart, singlelineSecondPart, "multiline + singleline")
        testForFile(singlelineFirstPart, multilineSecondPart, "singleline + multiline")
        testForFile(singlelineFirstPart, singlelineSecondPart, "singleline + singleline")

        context.succeed()
    }

    @GameTest
    fun testGetInlineRangesBetweenCursors(context: GameTestHelper) {
        val markedLines = """
            Another§ cool example§
            §that I had to write to§ test§
            §this function I§ wrote
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)

        val mappingInfo = FileMappingInfo(processedLines)

        fun assertInlineRangesEquals(expected: List<Range>, start: FileLocation, end: FileLocation, description: String) {
            val result = mutableListOf<Range>()
            AnalyzingResult.getInlineRangesBetweenCursors(start.absoluteCursor, end.absoluteCursor, mappingInfo) { line, cursor, length ->
                result += Range(Position(line, cursor), Position(line, cursor + length))
            }

            context.assertValueEqual(expected, result, Component.literal(description))
        }

        assertInlineRangesEquals(listOf(
            Range(markedLocations[0].position, markedLocations[1].position),
            Range(markedLocations[2].position, markedLocations[4].position),
            Range(markedLocations[5].position, markedLocations[6].position),
        ), markedLocations[0], markedLocations[6], "multiline")

        context.succeed()
    }

    @GameTest
    @OptIn(ExperimentalUnsignedTypes::class)
    fun testNodeMaxLiteralCounter(context: GameTestHelper) {
        val rootNode = RootCommandNode<SuggestionContext>()
        val command1 = LiteralArgumentBuilder.literal<SuggestionContext>("command1").build()
        rootNode.addChild(command1)
        rootNode.addChild(
            LiteralArgumentBuilder.literal<SuggestionContext>("command1")
                .then(LiteralArgumentBuilder.literal("just_a_leaf_node"))
                .then(LiteralArgumentBuilder.literal<SuggestionContext>("leading_up_to_a_loop")
                    .then(LiteralArgumentBuilder.literal<SuggestionContext>("looping_back")
                        .redirect(command1)
                    )
                ).build()
        )
        val command2 = LiteralArgumentBuilder.literal<SuggestionContext>("command2")
            .then(LiteralArgumentBuilder.literal("command2_sub"))
            .build()
        rootNode.addChild(command2)
        rootNode.addChild(
            LiteralArgumentBuilder.literal<SuggestionContext>("command2")
                .then(LiteralArgumentBuilder.literal<SuggestionContext>("command2_sub")
                    .then(LiteralArgumentBuilder.literal<SuggestionContext>("loop_back_to_command2_sub")
                        .redirect(command2.children.first())
                    ).then(LiteralArgumentBuilder.literal<SuggestionContext>("loop_back_to_root")
                        .redirect(rootNode)
                    )
                ).then(LiteralArgumentBuilder.literal("a_second_leaf_node"))
                .build()
        )
        val leafCommand = LiteralArgumentBuilder.literal<SuggestionContext>("leaf_command").build()
        rootNode.addChild(leafCommand)

        val nodeIdentifier = MacroAnalyzingCrawlerRunner.NodeIdentifier()
        nodeIdentifier.registerChildrenRecursive(rootNode)

        val maxLiteralCounter = MacroAnalyzingCrawlerRunner.NodeMaxLiteralCounter(nodeIdentifier)
        maxLiteralCounter.traverse(rootNode)

        fun assertLiteralCount(node: CommandNode<SuggestionContext>, literal: String, expectedCount: UByte) {
            val actualCount = maxLiteralCounter.getLiteralCountsForNode(node)[nodeIdentifier.getIdForLiteral(literal)]
            context.assertValueEqual(expectedCount, actualCount, Component.literal("Literal count for '$literal' in node '${node}'"))
        }

        assertLiteralCount(rootNode, "just_a_leaf_node", 1U)
        assertLiteralCount(command1, "just_a_leaf_node", 1U)
        assertLiteralCount(leafCommand, "just_a_leaf_node", 0U)

        assertLiteralCount(rootNode, "command1", 1U)
        assertLiteralCount(command1, "looping_back", 255U)

        assertLiteralCount(rootNode, "command2", 255U)
        assertLiteralCount(command2, "looping_back", 255U)

        assertLiteralCount(command2.children.first(), "a_second_leaf_node", 1U)

        // A node only counts child literals, but not itself
        assertLiteralCount(leafCommand, "leaf_command", 0U)
        assertLiteralCount(rootNode, "leaf_command", 1U)

        context.succeed()
    }

    @GameTest
    fun testPositionDifference(context: GameTestHelper) {
        context.assertValueEqual(
            Position(0, 5).differenceTo(Position(0, 25), true),
            Position(0, 20),
            "singleline difference on line 0, zero-based"
        )
        context.assertValueEqual(
            Position(5, 5).differenceTo(Position(5, 25), true),
            Position(0, 20),
            "singleline difference on line 5, zero-based"
        )
        context.assertValueEqual(
            Position(5, 42).differenceTo(Position(10, 20), true),
            Position(5, 20),
            "multiline difference, zero-based"
        )


        context.assertValueEqual(
            Position(1, 5).differenceTo(Position(1, 25), false),
            Position(1, 21),
            "singleline difference on line 1, one-based"
        )
        context.assertValueEqual(
            Position(5, 5).differenceTo(Position(5, 25), false),
            Position(1, 21),
            "singleline difference on line 5, one-based"
        )
        context.assertValueEqual(
            Position(5, 42).differenceTo(Position(9, 21), false),
            Position(5, 21),
            "multiline difference, one-based"
        )

        context.succeed()
    }

    @GameTest
    fun testCommandSuggestions(context: GameTestHelper) {
        val markedLines = """
            §execute §\
                §if predicate {§\
                    §\
                §}
            
            @language vanilla improved
            §execute
            §    §if predicate {§
                    §
                §}
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)

        val rootIndices = listOf(0, 6, 7)
        val subcommandIndices = listOf(1, 2, 8)
        val predicateIndices = listOf(3, 4, 5, 9, 10, 11)

        val analyzingResult = analyseCommand(context, processedLines)

        for(rootIndex in rootIndices) {
            val absoluteCursor = markedLocations[rootIndex].absoluteCursor
            context.assertTrue(
                evaluateOnFileProcessingThread { analyzingResult.getCompletions(absoluteCursor, dummyCompletionContext)!! }
                    .get()
                    .any { it.label == "execute" },
                Component.literal("Root suggestions for marker at index $rootIndex")
            )
        }
        for(rootIndex in subcommandIndices) {
            val absoluteCursor = markedLocations[rootIndex].absoluteCursor
            context.assertTrue(
                evaluateOnFileProcessingThread { analyzingResult.getCompletions(absoluteCursor, dummyCompletionContext)!! }
                    .get()
                    .any { it.label == "if" },
                Component.literal("Subcommand suggestions for marker at index $rootIndex")
            )
        }
        for(rootIndex in predicateIndices) {
            val absoluteCursor = markedLocations[rootIndex].absoluteCursor
            context.assertTrue(
                evaluateOnFileProcessingThread { analyzingResult.getCompletions(absoluteCursor, dummyCompletionContext)!! }
                    .get()
                    .any { it.label == "type" },
                Component.literal("Predicate suggestions for marker at index $rootIndex")
            )
        }

        context.succeed()
    }

    @GameTest
    fun testTagFileSuggestions(context: GameTestHelper) {
        val content = "{}"
        val reader = buildCommandReader(context, listOf(content))
        val analyzingResult = AnalyzingResult(reader.resourceCreator.file, Position())
        val jsonTree = StringRangeTreeJsonReader(JavaStringReader(content)).read(Strictness.LENIENT, true)

        ScopedValue.where(DataObjectDecoding.BUILTIN_REGISTRY_OVERRIDE, context.level.server.lootRegistries)
            .where(VanillaLanguage.IS_ANALYZING_COMMANDS, true).run {
                TreeOperations.forJson(jsonTree, reader, content).analyzeFull(analyzingResult, TagFile.CODEC)
            }
        val suggestions = evaluateOnFileProcessingThreadNullable { analyzingResult.getCompletions(1, dummyCompletionContext) }
            .get()?.map { it.label }.orEmpty()
        context.assertTrue(suggestions.contains("values"), "Missing 'values' suggestion in empty tag object")
        context.assertTrue(suggestions.contains("replace"), "Missing 'replace' suggestion in empty tag object")
        context.succeed()
    }

    @GameTest
    fun testMalformedItemSuggestions(context: GameTestHelper) {
        val markedLines = """
            clear @a §nothing[§d§oesnt_exist,minecraft:custom_name=§{text:"Blue Stone",,§}§]
            give @a §something[c§ustom_name={text:"Red Rock",,§}§,§]
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)

        val analyzingResult = analyseCommand(context, processedLines)

        for((i, location) in markedLocations.withIndex()) {
            context.assertFalse(
                evaluateOnFileProcessingThreadNullable { analyzingResult.getCompletions(location.absoluteCursor, dummyCompletionContext) }
                    .get()
                    .isNullOrEmpty(),
                Component.literal("Missing item predicate suggestions for marker at $i")
            )
        }

        context.assertFalse(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[4].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "!" || it.label == "," },
            Component.literal("Suggestion leaking into item predicate nbt")
        )
        context.assertTrue(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[1].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "!" },
            Component.literal("No '!' suggestion in item predicate")
        )
        context.assertFalse(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[8].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "!" || it.label == "," },
            Component.literal("Suggestion leaking into item argument nbt")
        )
        context.assertTrue(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[10].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "!" },
            Component.literal("No '!' suggestion in item argument")
        )
        context.assertTrue(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[6].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "minecraft:diamond" },
            Component.literal("No item suggestion in item argument")
        )

        context.assertFalse(
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[3].absoluteCursor, dummyCompletionContext)!! }.get()
                .any { it.label == "~" },
            Component.literal("Item predicate '~' suggestion after '='")
        )

        context.succeed()
    }

    @GameTest
    fun testEntityMergeNbtAnalyzing(context: GameTestHelper) {
        val markedLines = """
            data merge entity @s {§NoAI:1b,CustomName:[§{}]}
            # This can't be combined with the first command, because you wouldn't get all click_event suggestions inside a list, where no merging can happen
            data merge entity @s {CustomName:{click_event:{§}}}
            data merge entity @s {Item:{components:{entity_data:{Passengers:[{CustomName:{click_event:{§}}}]}}}}
            data merge entity @s {Item:{components:{entity_data:{Passengers:[§{}]}}}}
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)

        val analyzingResult = analyseCommand(context, processedLines)
        val multipleSuggestionsLocationIndices = listOf(0, 2)
        for(index in multipleSuggestionsLocationIndices) {
            val absoluteCursor = markedLocations[index].absoluteCursor
            context.assertTrue(
                evaluateOnFileProcessingThread { analyzingResult.getCompletions(absoluteCursor, dummyCompletionContext)!! }.get().size >= 5,
                "Multiple suggestions at index $index"
            )
        }

        context.assertValueEqual(
            1,
            evaluateOnFileProcessingThread { analyzingResult.getCompletions(markedLocations[3].absoluteCursor, dummyCompletionContext)!! }.get().size,
            "Suggestion count for click_event inside list"
        )

        context.assertTrue(
            analyzingResult.diagnostics.any { it.range.start == markedLocations[1].position },
            "Error for missing keys inside a merged list"
        )
        context.assertTrue(
            analyzingResult.diagnostics.any { it.range.start == markedLocations[4].position },
            "Error for missing passenger id"
        )

        context.succeed()
    }

    @GameTest
    fun testDecoderErrorTracking(context: GameTestHelper) {
        val markedLines = """
            execute if predicate {type:"location_check",predicate:{block:{blocks:"chest",nbt:"{§"}}}
            give @a[nbt={RootVehicle:{Entity:{NoAI:§""}},equipment:{chest:{components:{"minecraft:custom_data":{my_val:true}}}}}] \
                minecraft:diamond[custom_name=§{color:"blue"}]
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)

        val analyzingResult = analyseCommand(context, processedLines)

        context.assertValueEqual(analyzingResult.diagnostics.size, 3, "Diagnostics count")
        context.assertValueEqual(analyzingResult.diagnostics[0].range.start, markedLocations[0].position, "First diagnostic start")
        context.assertValueEqual(analyzingResult.diagnostics[1].range.start, markedLocations[1].position, "Second diagnostic start")
        context.assertValueEqual(analyzingResult.diagnostics[2].range.start, markedLocations[2].position, "Third diagnostic start")

        context.succeed()
    }

    @GameTest
    fun testNbtPathAnalyzing(context: GameTestHelper) {
        val markedLine = "foo[{bar:[]}].bar[0].baz{qux:{quux:§false}}.qux{quux:§true§}"
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(listOf(markedLine))
        val parser = NbtPathArgument.nbtPath()
        val reader = buildCommandReader(context, processedLines)
        reader.resourceCreator.macroTargetCursors += markedLocations[0].absoluteCursor
        val builder = StringRangePath.Builder(reader.resourceCreator)
        ScopedValue.where(NbtPathArgumentAnalyzer.currentPathBuilder, builder).call<_, Nothing> {
            parser.parse(reader)
        }
        val path = builder.buildStandalone(processedLines[0])

        context.assertValueEqual(path.segments.size, 8, "Path segments count")
        context.assertValueEqual(
            path.collisions,
            listOf(StringRangePath.Collision(StringRange(markedLocations[1].absoluteCursor, markedLocations[2].absoluteCursor), ByteTag.ZERO)),
            "Path collisions"
        )
        val indexTag = parser.parse(StringReader("foo[0].bar")).get(path.root).getOrNull(0)
        context.assertValueEqual(
            path.segments[3].tree.orderedNodes,
            listOf(indexTag, (indexTag as? ListTag)?.getOrNull(0)),
            "Index segment"
        )
        context.assertTrue(
            path.macroNodes.any { it == ByteTag.ZERO },
            "false didn't contain macro"
        )

        context.succeed()
    }

    @GameTest
    fun testMultilineCommandsHighlighting(context: GameTestHelper) {
        // With trailing spaces!
        val lines = """
            execute \ 
                run \ 
                say HI!  
            execute run \    
             say HI!
        """.trimIndent().lines()

        val analyzingResult = analyseCommand(context, lines)
        val tokenData = analyzingResult.semanticTokens.build().data

        fun testToken(tokenIndex: Int, expectedLineOffset: Int, expectedCursorOffset: Int, expectedLength: Int) {
            context.assertValueEqual(tokenData[5 * tokenIndex + 0], expectedLineOffset, Component.literal("Index $tokenIndex: token line"))
            context.assertValueEqual(tokenData[5 * tokenIndex + 1], expectedCursorOffset, Component.literal("Index $tokenIndex: token cursor"))
            context.assertValueEqual(tokenData[5 * tokenIndex + 2], expectedLength, Component.literal("Index $tokenIndex: token length"))
        }

        testToken(0, 0, 0, 7)
        testToken(1, 1, 4, 3)
        testToken(2, 1, 4, 3)
        testToken(3, 0, 4, 3)
        testToken(4, 1, 0, 7)
        testToken(5, 0, 8, 3)
        testToken(6, 1, 1, 3)
        testToken(7, 0, 4, 3)
        context.succeed()
    }

    @GameTest
    fun parseTestFunction(context: GameTestHelper) {
        // Also tests that the parser handles trailing/leading spaces and tabs correctly
        val lines = """
            # This is a doc \    
                comment
            ${'\t'}execute as @a run say HI!
            execute if entity @s \ 
                run tp @s ~ ~1 ~${'\t'}
            @language vanilla improved
            execute
                align xyz
                run summon minecraft:armor_stand
            function {
                say HI!            
            }
            @language vanilla noBuildCheck
            # This comment is preserved
            @language vanilla
                @language vanilla noBuildCheck
                @language vanilla
        """.trimIndent().lines()
        try {
            testAllFunctionParsers(lines, context)
        } catch(e: CommandSyntaxException) {
            context.fail(Component.literal("Error testing function parsers: ${e.message}"))
        }
        context.succeed()
    }

    @GameTest
    fun testCompletionAfterInlineFunctionWithVanillaNewline(context: GameTestHelper) {
        // Note that there is a space after '}', test whether this is handled correctly.
        val lines = """
            @language vanilla inlineResources
            function {
            } §
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(lines)
        val analyzingResult = analyseCommand(context, processedLines)
        val suggestions = evaluateOnFileProcessingThreadNullable { analyzingResult.getCompletions(markedLocations[0].absoluteCursor, dummyCompletionContext) }.get()
        context.assertValueEqual(
            suggestions?.map { it.label },
            listOf("with"),
            "Suggestions after inline function"
        )
        context.succeed()
    }

    fun testAllFunctionParsers(lines: List<String>, context: GameTestHelper) {
        val id = Identifier.parse("test")

        val parserProvider = getParserProvider(context)
        val parsedResourceCreator = ParsedResourceCreator(
            id,
            "testPack",
            parserProvider
        )
        val originResource = parsedResourceCreator.addOriginResource()
        val parsed = LanguageManager.parseToCommands(
            DirectiveStringReader(
                FileMappingInfo(lines),
                parsedResourceCreator
            ),
            Language.TopLevelClosure(VanillaLanguage())
        )
        val characterCount = lines.sumOf { it.length + 1 } - 1 // With newlines after every line except for the last
        originResource(ParsedResourceCreator.ResourceStackInfo(id, StringRange(0, characterCount)))
        parsedResourceCreator.popOriginResource()
        context.assertEqualsSnapshot(parsed.build(id, parserProvider), "parseToCommands_actions")

        val zipResourceCreator = RawZipResourceCreator(id, RawZipResourceCreator.ResourceCollector(), parserProvider)
        val parseToVanillaResource = RawResource(RawResource.FUNCTION_TYPE)
        LanguageManager.parseToVanilla(
            DirectiveStringReader(
                FileMappingInfo(lines),
                zipResourceCreator
            ),
            parseToVanillaResource,
            Language.TopLevelClosure(VanillaLanguage())
        )
        context.assertEqualsSnapshot(parseToVanillaResource.content, "parse_to_vanilla")
        val analyzingReader = buildCommandReader(context, lines)
        val analyzingResult = AnalyzingResult(analyzingReader.fileMappingInfo, Position())
        LanguageManager.analyse(
            analyzingReader,
            analyzingResult,
            Language.TopLevelClosure(VanillaLanguage())
        )
        context.assertEqualsSnapshot(analyzingResult, "analyzing_result")
    }

    @GameTest
    fun testMacroHighlighting(context: GameTestHelper) {
        val lines = Files.readAllLines(inputDirectory.resolve("macros.mcfunction"))

        val result = analyseCommand(context, lines)
        context.assertEqualsSnapshot(result.semanticTokens, "semantic_tokens")
        context.succeed()
    }

    @GameTest
    fun testMacroSuggestions(context: GameTestHelper) {
        val markedLines = $$"""
            $execute $(sub) run §
            $execute if entity $(selector) run §execute run execute run $(something)
            $execute $(sub) §
            $execute as @a at @s positioned $(Offset) unless entity @e[tag=a,distance=..0.1,gamemode=§] if entity @e[tag=$(anchor),distance=..10] run
        """.trimIndent().lines()
        val (processedLines, markedLocations) = getAndRemoveMarkedLocations(markedLines)
        val commandDispatcher = getCommandDispatcher(context)
        val result = analyseCommand(context, processedLines)

        val suggestions = markedLocations.map { location ->
            evaluateOnFileProcessingThreadNullable { result.getCompletions(location.absoluteCursor, dummyCompletionContext) }.get()
        }

        val line1Suggestions = suggestions[0]?.map { it.label }?.toSet()
        // Don't check for equality, because there will also be suggestions from `test run`.
        // But it shouldn't be a lot, so still check the count to make sure the only suggestions are
        // coming from `execute run` and `test run`, not from anywhere else
        context.assertTrue(
            line1Suggestions != null && line1Suggestions.containsAll(commandDispatcher.root.children.map { it.name }) && line1Suggestions.size < 200,
            "Expected line 1 suggestions to be root commands"
        )
        context.assertValueEqual(
            suggestions[1]?.map { it.label }?.toSet(),
            commandDispatcher.root.children.map { it.name }.toSet(),
            "line 2 root suggestions"
        )

        val line2Suggestions = suggestions[2]
        context.assertTrue(
            line2Suggestions != null && line2Suggestions.size > 1000, // Just some large number of suggestions
            "Expected line 3 suggestions to be everything, was not enough suggestions"
        )

        val line3Suggestions = suggestions[3]?.map { it.label }?.toSet()
        context.assertValueEqual(
            line3Suggestions,
            setOf("survival", "creative", "adventure", "spectator", "!survival", "!creative", "!adventure", "!spectator"),
            "line 4 selector gamemode suggestions"
        )

        context.succeed()
    }

    @GameTest
    fun testMacroModificationTracker(context: GameTestHelper) {
        val file = EditorDocument.fromString("", $$"""
            $execute $(sub) run §
            $execute unless entity @e[gamemode=§creative] in §overworld if entity @e[tag=$(anchor),distance=..10] run
            advancement grant @a[§] everything
            dialog show @a {type:"notice",title:"Test",action:{label:"ok",action:{type:"dynamic/run_command",template:\
                "execute as @a run §say $(msg)"\
            }}}
            $tellraw @a {text:"Hi",§click_event:{\
                action:"run_command",command:"execute as @a run say $(msg)"\
            }}}
        """.trimIndent())

        fun checkSymbolIsPresent(analyzingResult: AnalyzingResult, locations: List<FileLocation>, description: String) {
            context.assertValueEqual(
                analyzingResult.symbolNodes.map { it.locationInfo.range.start },
                listOf(locations[2].position),
                "Symbol start locations after $description"
            )
        }

        val (initialProcessedLines, initialFileLocations) = getAndRemoveMarkedLocations(file.stringifyLines())
        var lastReader = buildCommandReader(context, initialProcessedLines)
        val expectedResult = analyseCommand(context, lastReader)
        val initialResult = lastReader.resourceCreator.newCache.analyzingResult!!

        checkSymbolIsPresent(expectedResult, initialFileLocations, "initial parsing")

        fun modificationShouldBeOutsideMacro(modificationName: String, modifier: () -> Unit) {
            val (prevProcessedLines, _) = getAndRemoveMarkedLocations(file.stringifyLines())
            val prevReader = buildCommandReader(context, prevProcessedLines)
            analyseCommand(context, prevReader)
            modifier()

            val (newProcessedLines, newFileLocations) = getAndRemoveMarkedLocations(file.stringifyLines())
            val newReader = buildCommandReader(context, newProcessedLines)
            newReader.resourceCreator.previousCache = prevReader.resourceCreator.newCache

            context.assertFalse(MacroMerger.trackMacroModification(
                prevReader.fileMappingInfo,
                newReader
            ), "Expected $modificationName to not trigger a macro modification")

            val newResult = analyseCommand(context, newReader)
            checkSymbolIsPresent(newResult, newFileLocations, modificationName)
        }

        modificationShouldBeOutsideMacro("added newline") {
            file.applyContentChange(0, 0, 0, 0, "\n")
        }
        modificationShouldBeOutsideMacro("two added newlines") {
            file.applyContentChange(2, 2, 0, 0, "\n\n")
        }
        modificationShouldBeOutsideMacro("removed newline") {
            file.applyContentChange(0, 1, 0, 0, "")
        }
        modificationShouldBeOutsideMacro("two removed newlines") {
            file.applyContentChange(1, 3, 0, 0, "")
        }

        fun testMacroModification(modificationName: String, modifier: () -> Unit) {
            modifier()

            val (newProcessedLines, newFileLocations) = getAndRemoveMarkedLocations(file.stringifyLines())
            val newReader = buildCommandReader(context, newProcessedLines)
            newReader.resourceCreator.previousCache = lastReader.resourceCreator.newCache

            context.assertTrue(MacroMerger.trackMacroModification(
                lastReader.fileMappingInfo,
                newReader
            ), "Expected $modificationName to trigger a macro modification")

            val newResult = newReader.resourceCreator.overlayMacros(initialResult, newReader.fileMappingInfo)

            for((initialLocation, newLocation) in initialFileLocations.zip(newFileLocations)) {
                context.assertValueEqual(
                    evaluateOnFileProcessingThread { newResult.getCompletions(newLocation.absoluteCursor, dummyCompletionContext)!! }.get().size,
                    evaluateOnFileProcessingThread { expectedResult.getCompletions(initialLocation.absoluteCursor, dummyCompletionContext)!! }.get().size,
                    Component.literal("Expected $modificationName to not change macro completions at initial position ${initialLocation.position}")
                )
            }

            checkSymbolIsPresent(newResult, newFileLocations, modificationName)

            lastReader = newReader
        }

        testMacroModification("added newline") {
            file.applyContentChange(0, 0, 16, 16, "\\\n    ")
        }
        testMacroModification("added two newlines") {
            file.applyContentChange(2, 2, 9, 9, "\\\n    ")
        }
        testMacroModification("change nested macro (in command)") {
            file.applyContentChange(6, 6, 16, 18, "@p")
        }
        testMacroModification("change nested macro (in macro)") {
            file.applyContentChange(9, 9, 45, 47, "@p")
        }

        context.succeed()
    }

    @GameTest
    fun testOpenFileApplyContentChange(context: GameTestHelper) {
        val initial = """
            first
            second
            third
            fourth
        """.trimIndent()

        val editorDocument = EditorDocument.fromString("test.mcfunction", initial)

        // Initial content
        var result = editorDocument.stringifyLines()
        var expected = listOf("first", "second", "third", "fourth")
        context.assertValueEqual(result, expected, Component.literal("initial content"))

        // Test replacing second and third line with multiple new lines (more than before), but keep the first and last character
        val newMiddle = """
            SECOND1
            SECOND2
            SECOND3
        """.trimIndent()
        val endChar1 = editorDocument.stringifyLines()[2].length
        editorDocument.applyContentChange(1, 2, 1, endChar1 - 1, newMiddle)
        result = editorDocument.stringifyLines()
        expected = listOf("first", "sSECOND1", "SECOND2", "SECOND3d", "fourth")
        context.assertValueEqual(result, expected, Component.literal("multi -> multi (more)"))

        // Test replacing first line with multiple new lines, but keep the first and last character
        val newFirst = """
            FIRST-A
            FIRST-B
        """.trimIndent()
        val endChar2 = editorDocument.stringifyLines()[0].length
        editorDocument.applyContentChange(0, 0, 1, endChar2 - 1, newFirst)
        result = editorDocument.stringifyLines()
        expected = listOf("fFIRST-A", "FIRST-Bt", "sSECOND1", "SECOND2", "SECOND3d", "fourth")
        context.assertValueEqual(result, expected, Component.literal("single -> multi"))

        // Test collapsing all SECOND lines into one line, but keep the two first and last characters
        val collapse = "replaced middle"
        val endChar3 = editorDocument.stringifyLines()[4].length
        editorDocument.applyContentChange(2, 4, 2, endChar3 - 2, collapse)
        result = editorDocument.stringifyLines()
        expected = listOf("fFIRST-A", "FIRST-Bt", "sSreplaced middle3d", "fourth")
        context.assertValueEqual(result, expected, Component.literal("multi -> single"))

        // Test a single line modification on the last line, keeping the first two and last characters
        val insert = "abcde"
        val endChar4 = editorDocument.stringifyLines()[3].length
        editorDocument.applyContentChange(3, 3, 2, endChar4 - 2, insert)
        result = editorDocument.stringifyLines()
        expected = listOf("fFIRST-A", "FIRST-Bt", "sSreplaced middle3d", "foabcdeth")
        context.assertValueEqual(result, expected, Component.literal("single -> single"))

        // Test replacing all lines with multiple new lines (less than before), but keep the first and last character
        val newContent = """
            1
            2
            3
        """.trimIndent()
        val endChar5 = editorDocument.stringifyLines()[3].length
        editorDocument.applyContentChange(0, 3, 1, endChar5 - 1, newContent)
        result = editorDocument.stringifyLines()
        expected = listOf("f1", "2", "3h")
        context.assertValueEqual(result, expected, Component.literal("multi -> multi (less)"))

        context.succeed()
    }

    private val argumentTypesWithoutEquals: Set<Class<*>> = setOf(
        ScoreHolderArgument::class.java,
        MessageArgument::class.java,
        EntityArgument::class.java,
        BlockPredicateArgument::class.java,
        ItemPredicateArgument::class.java,
        FunctionArgument::class.java,
        NbtPathArgument::class.java,
        BlockStateArgument::class.java,
        ItemArgument::class.java,
        ResourceOrIdArgument::class.java,
        GameProfileArgument::class.java,
        SlotSourceArgument::class.java,
        ParticleArgument::class.java,
        ResourceSelectorArgument::class.java,
    )

    @GameTest
    fun testStringifiedArgumentExamples(context: GameTestHelper) {
        val resourceCreator = RawZipResourceCreator(
            Identifier.parse("test"),
            RawZipResourceCreator.ResourceCollector(),
            getParserProvider(context)
        )
        val parseContext = ParseContext.of(context.level.server.createCommandSourceStack()!!)
        val parseBox = context.level.server.commands.parseBox()
        @Suppress("UNCHECKED_CAST")
        val dispatcher = (parseBox as CommandBoxAccessor<ParseContext>).getDispatcher()
        for(node in dispatcher.root.children) {
            recursivelyTestStringifiedArgumentExamples(node, parseContext, dispatcher, resourceCreator, context)
        }
        context.succeed()
    }

    fun <T> recursivelyTestStringifiedArgumentExamples(
        node: CommandNode<T>,
        parseContext: ParseContext,
        dispatcher: CommandDispatcher<ParseContext>,
        resourceCreator: RawZipResourceCreator,
        context: GameTestHelper,
    ) {
        if(node is ArgumentCommandNode<T, *>) {
            val argumentType = node.type
            val serializable = SerializableArgument.unwrapOrThrow(argumentType)
            var argumentClass: Class<*> = serializable.javaClass
            var argumentHasEquals = true
            while(argumentClass != Any::class.java) {
                if(argumentClass in argumentTypesWithoutEquals) {
                    argumentHasEquals = false
                    break
                }
                argumentClass = argumentClass.superclass
            }

            val examples = argumentType.examples
            for(example in examples) {
                CommandBoxAccessor.callRunWithParseContext({
                    val (parsed, joined) = parseArgumentAndStringify(node, example, dispatcher, parseContext, resourceCreator) ?: return@callRunWithParseContext
                    val (transpiledParsed, transpiledJoined) = parseArgumentAndStringify(node, joined, dispatcher, parseContext, resourceCreator) ?: throw IllegalStateException("Parsing stringified example threw error")

                    if(argumentHasEquals) {
                        if(serializable is ValidatableResourceOrIdArgument<*>) {
                            context.assertValueEqual(
                                (parsed as ValidationWrapper<*>).validateAndGet(LootContextParamSets.ALL_PARAMS),
                                (transpiledParsed as ValidationWrapper<*>).validateAndGet(LootContextParamSets.ALL_PARAMS),
                                "Parsing stringified example '$example' for $node"
                            )
                        } else {
                            context.assertValueEqual(
                                parsed,
                                transpiledParsed,
                                "Parsing stringified example '$example' for $node"
                            )
                        }
                    } else {
                        context.assertValueEqual(
                            joined,
                            transpiledJoined,
                            "Stringified example '$example' for $node"
                        )
                    }
                }, parseContext)
            }
        }

        for(child in node.children) {
            recursivelyTestStringifiedArgumentExamples(child, parseContext, dispatcher, resourceCreator, context)
        }
    }

    fun <S, T> parseArgumentAndStringify(node: ArgumentCommandNode<S, T>, input: String, dispatcher: CommandDispatcher<ParseContext>, source: ParseContext, resourceCreator: RawZipResourceCreator): Pair<T, String>? {
        val builder = CommandContextBuilder(dispatcher, source, dispatcher.root, 0)
        val reader = DirectiveStringReader(FileMappingInfo(listOf(input)), resourceCreator)
        @Suppress("UNCHECKED_CAST")
        try {
            node.parse(reader, builder as CommandContextBuilder<S>)
        } catch(_: CommandSyntaxException) {
            return null
        }

        @Suppress("UNCHECKED_CAST")
        val commandContext = builder.build(input) as CommandContext<CommandSourceStack>
        val parsed = commandContext.getArgument(node.name, Any::class.java)
        reader.cursor = 0
        val stringified = (node as StringifiableCommandNode).`command_crafter$stringifyNode`(commandContext, StringRange(0, input.length), reader)
        val joined = stringified.joinToString("") { either ->
            either.map(
                { string -> string },
                { resource -> throw IllegalStateException("Stringified vanilla example shouldn't contain raw resource") }
            )
        }

        @Suppress("UNCHECKED_CAST")
        return parsed as T to joined
    }

    @GameTest
    fun testMacroArgumentWithoutSpacesList(context: GameTestHelper) {
        val argumentsWithoutSpaces = MacroAnalyzingCrawlerRunner.KNOWN_ARGUMENT_TYPES_WITHOUT_SPACES
        val dispatcher = getCommandDispatcher(context)
        val argumentsWithSpaces = mutableSetOf<SerializableArgument.Type<*>>()
        dispatcher.root.visitChildrenRecursively {
            if(it is ArgumentCommandNode<*, *>) {
                val argumentType = it.type
                val serializable = SerializableArgument.unwrapOrThrow(argumentType)
                if(serializable.javaClass !in argumentsWithoutSpaces) {
                    argumentsWithSpaces += serializable.type()
                }
            }
        }
        context.assertEqualsSnapshot(argumentsWithSpaces.map {
            BuiltInRegistries.COMMAND_ARGUMENT_TYPE.getKey(it)!!.path
        }, "macro_arguments_with_spaces")
        context.succeed()
    }

    @GameTest
    fun testTermNumberProvider(context: GameTestHelper) {
        val lootContext = LootContext.Builder(LootParams(context.level, ContextMap.EMPTY, mapOf(), 0f)).create(Optional.empty())

        fun parseNumberProvider(input: String): DataResult<ContextIntProvider> =
            ContextIntProviders.CODEC.parse(context.level.server.lootRegistries.createSerializationContext(NbtOps.INSTANCE), TagParser.parseCompoundFully(input))
                .map { it.value() }

        context.assertValueEqual(
            parseNumberProvider("{type:'command_crafter:term',term:'2 * 6 / 4'}").orThrow.getInt(lootContext),
            3,
            "left-associative infixes"
        )
        context.assertValueEqual(
            parseNumberProvider("{type:'command_crafter:term',term:'2 + 6 / 2'}").orThrow.getInt(lootContext),
            5,
            "infix precedence"
        )
        context.assertValueEqual(
            parseNumberProvider("{type:'command_crafter:term',term:'x / 2',inputs:{x:'2 * y', y:'5'}}").orThrow.getInt(lootContext),
            5,
            "variables"
        )
        context.assertTrue(
            parseNumberProvider("{type:'command_crafter:term',term:'x / 2',inputs:{x:'2 * y', y:'x'}}").isError,
            "circular dependency"
        )
        context.assertValueEqual(
            parseNumberProvider("{type:'command_crafter:term',term:'max(0,-2,5,3)'}").orThrow.getInt(lootContext),
            5,
            "function call"
        )

        context.succeed()
    }

    @GameTest
    fun testFileSystemFileFinder(context: GameTestHelper) {
        val finder = DirectFileSystemAccess(listOf(projectDirectory.resolve("src"), projectDirectory.resolve("gradle")))

        context.assertFalse(
            finder.fileExistsOfType("wrapper/gradle-wrapper.jar", FileType.FILE).get(),
            "Gradle Wrapper Jar was found with relative path, which shouldn't work"
        )
        context.assertTrue(
            finder.fileExistsOfType(projectDirectory.resolve("gradle/wrapper/gradle-wrapper.jar").toAbsolutePath().toString(), FileType.FILE).get(),
            "Gradle Wrapper Jar not found with absolute path"
        )
        context.assertFalse(
            finder.fileExistsOfType("main/resources/fabric.mod.json", FileType.FILE).get(),
            "Fabric json was found with relative path, which shouldn't work"
        )

        context.assertValueEqual(
            finder.findFiles("wrapper/*.jar").get().toList(),
            listOf(EditorURI.parseURI(projectDirectory.resolve("gradle/wrapper/gradle-wrapper.jar").toAbsolutePath().toString()).toString()),
            "Search for gradle jar"
        )
        context.assertValueEqual(
            finder.findFiles("**/wrapper/*.jar").get().toList(),
            listOf(EditorURI.parseURI(projectDirectory.resolve("gradle/wrapper/gradle-wrapper.jar").toAbsolutePath().toString()).toString()),
            "Search for gradle jar with **"
        )
        context.assertValueEqual(
            finder.findFilesRelative(FindFilesRelativeParams(projectDirectory.resolve("gradle/wrapper/").toAbsolutePath().toString(), "*.jar")).get().toList(),
            listOf(EditorURI.parseURI(projectDirectory.resolve("gradle/wrapper/gradle-wrapper.jar").toAbsolutePath().toString()).toString()),
            "Search for gradle jar with absolute path"
        )

        context.succeed()
    }

    fun buildCommandReader(context: GameTestHelper, lines: List<String>): DirectiveStringReader<AnalyzingResourceCreator> {
        val resourceCreator = AnalyzingResourceCreator(
            null,
            "testPack/data/minecraft/function/test.mcfunction",
            context.level.server.lootRegistries,
            ImmutableSymbolAccess.Dummy,
            AnalyzingServerSuggestionContext(context.level.server),
            getAnalyzingCommandTree(),
            fileResultProcessing,
            FileMappingInfo(lines)
        )
        return DirectiveStringReader(
            resourceCreator.file,
            resourceCreator
        )
    }

    fun analyseCommand(context: GameTestHelper, lines: List<String>): AnalyzingResult =
        analyseCommand(context, buildCommandReader(context, lines))

    fun analyseCommand(context: GameTestHelper, reader: DirectiveStringReader<AnalyzingResourceCreator>): AnalyzingResult {
        val analyzingResult = AnalyzingResult(reader.resourceCreator.file, Position())

        LanguageManager.analyse(
            reader,
            analyzingResult,
            Language.TopLevelClosure(VanillaLanguage())
        )
        reader.resourceCreator.newCache.analyzingResult = analyzingResult
        return reader.resourceCreator.overlayMacros(analyzingResult)
    }

    fun getParsingCommandSource(context: GameTestHelper): CommandSourceStack =
        context.level.server.createCommandSourceStack()!!
            .withPosition(Vec3.ZERO) // Default position is the worldspawn, which changes between test so it must be set to another value

    @Suppress("UNCHECKED_CAST")
    fun getCommandDispatcher(context: GameTestHelper): CommandDispatcher<SuggestionContext> =
        (context.level.server.commands.parseBox() as CommandBoxAccessor<SuggestionContext>).dispatcher

    fun getAnalyzingCommandTree(): AnalyzingCommandTree = AnalyzingCommandTree.createVanilla(
        Commands.CommandSelection.DEDICATED,
        FeatureFlags.DEFAULT_FLAGS,
        LevelBasedPermissionSet.ADMIN
    )

    fun getParserProvider(context: GameTestHelper): CommandParser.Provider<CommandSourceStack> =
        ((context.level.server.functions as ServerFunctionManagerAccessor).library as ServerFunctionLibraryAccessor).parserProvider

    /**
     * To make it easier to reference locations in lines, this method can find any location marked with '§'.
     * Those locations will be returned in order and the '§' characters will be removed from the returned lines.
     */
    fun getAndRemoveMarkedLocations(lines: List<String>): Pair<List<String>, List<FileLocation>> {
        val processedLines = mutableListOf<String>()
        val foundLocations = mutableListOf<FileLocation>()

        var readCharacters = 0
        for((lineNumber, line) in lines.withIndex()) {
            var locationCount = 0
            line.mapIndexedNotNullTo(foundLocations) { column, c ->
                if(c == '§') {
                    val location = FileLocation(Position(lineNumber, column - locationCount), readCharacters + column - locationCount)
                    locationCount++
                    location
                } else null
            }
            processedLines += line.replace("§", "")
            readCharacters += line.length + 1 - locationCount
        }

        return processedLines to foundLocations
    }

    // Because Minecraft's doesn't allow null
    // Note: signature is (actual, expected, message) so callers should pass the value under test first
    fun GameTestHelper.assertValueEqual(actual: Any?, expected: Any?, message: String) {
        if(actual != expected)
            throw this.assertionException("test.error.value_not_equal", message, expected ?: "null", actual ?: "null")
    }

    data class FileLocation(val position: Position, val absoluteCursor: Int)
}