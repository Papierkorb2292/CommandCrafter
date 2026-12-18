package net.papierkorb2292.command_crafter.editor.processing.string_range_tree

import com.mojang.serialization.Codec
import com.mojang.serialization.Decoder
import com.mojang.serialization.codecs.RecordCodecBuilder
import net.minecraft.core.HolderLookup
import net.minecraft.resources.Identifier
import net.minecraft.resources.ResourceKey
import net.minecraft.server.packs.metadata.MetadataSectionType
import net.papierkorb2292.command_crafter.CommandCrafter
import net.papierkorb2292.command_crafter.editor.EditorDocument
import net.papierkorb2292.command_crafter.editor.MinecraftLanguageServer
import net.papierkorb2292.command_crafter.editor.processing.AnalyzingResourceCreator
import net.papierkorb2292.command_crafter.editor.processing.FileTypeDispatchingAnalyzer
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.StopInfo
import net.papierkorb2292.command_crafter.editor.processing.codecmod.forNeverGetter
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.FileAnalyseHandler
import net.papierkorb2292.command_crafter.editor.processing.symbols.ImmutableSymbolAccess
import net.papierkorb2292.command_crafter.editor.processing.symbols.SymbolAnalyzeMode
import net.papierkorb2292.command_crafter.editor.processing.symbols.SymbolFileInfo
import net.papierkorb2292.command_crafter.parser.DirectiveStringReader
import net.papierkorb2292.command_crafter.parser.FileMappingInfo
import net.papierkorb2292.command_crafter.parser.languages.VanillaLanguage
import net.papierkorb2292.command_crafter.string_range_gson.Strictness
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import java.io.IOException
import java.io.StringReader
import kotlin.jvm.optionals.getOrNull

class StringRangeTreeJsonResourceAnalyzer(private val packContentFileType: PackContentFileType, private val fileDecoder: Decoder<*>, private val analyzerConfigPath: String) : FileAnalyseHandler {
    override fun canHandle(file: EditorDocument) = file.parsedUri.path.endsWith(".json")

    override fun analyze(
        file: EditorDocument,
        languageServer: MinecraftLanguageServer,
        documentSymbolAccess: ImmutableSymbolAccess,
        stopInfo: StopInfo?
    ): AnalyzingResult {
        val contentTypeFilePath = packContentFileType.contentTypePath
        val tagPrefix = "tags/"
        val tagRegistry = if(contentTypeFilePath.startsWith(tagPrefix)) {
            languageServer.dynamicRegistryManager
                .lookup(ResourceKey.createRegistryKey<Any>(Identifier.withDefaultNamespace(contentTypeFilePath.substring(tagPrefix.length))))
                .getOrNull()
        } else null
        val analyzingResult = if(tagRegistry != null) {
            ScopedValue.where(CURRENT_TAG_ANALYZING_REGISTRY, tagRegistry).call<_, Nothing> {
                analyze(file, languageServer, documentSymbolAccess, stopInfo, fileDecoder)
            }
        } else Companion.analyze(file, languageServer, documentSymbolAccess, stopInfo, fileDecoder)
        return analyzingResult.filterDisabledFeatures(languageServer.featureConfig, listOf(
            JSON_ANALYZER_CONFIG_PATH_PREFIX + analyzerConfigPath,
            JSON_ANALYZER_CONFIG_PATH_PREFIX,
            ""
        ))
    }

    override fun addSymbolTypes() {
        if(packContentFileType.packType == PackContentFileType.PackType.DATA && packContentFileType.contentTypePath.startsWith("tags/"))
            MinecraftLanguageServer.fileSymbolInfos[packContentFileType] = sharedTagSymbolType
        else
            MinecraftLanguageServer.fileSymbolInfos[packContentFileType] = sharedSymbolType
    }

    companion object {
        const val JSON_ANALYZER_CONFIG_PATH_PREFIX = ".json"
        val CURRENT_TAG_ANALYZING_REGISTRY = ScopedValue.newInstance<HolderLookup.RegistryLookup<*>>()

        private val sharedSymbolType = SymbolFileInfo("json", SymbolAnalyzeMode.Analyzer, "" to Range(Position(), Position()))
        private val sharedTagSymbolType = SymbolFileInfo("json", SymbolAnalyzeMode.Analyzer, buildDefaultTagString())

        fun addJsonAnalyzers(resourceTypes: Map<PackContentFileType, Codec<*>>) {
            FileTypeDispatchingAnalyzer.analyzers += resourceTypes.mapValues { entry ->
                StringRangeTreeJsonResourceAnalyzer(entry.key, entry.value, ".${entry.key.contentTypePath}")
            }
        }

        fun analyze(
            file: EditorDocument,
            languageServer: MinecraftLanguageServer,
            documentSymbolAccess: ImmutableSymbolAccess,
            stopInfo: StopInfo?,
            fileDecoder: Decoder<*>
        ): AnalyzingResult {
            val lines = file.stringifyLines()
            val commandTree = languageServer.minecraftServer.commandTree
            val mappingInfo = FileMappingInfo(lines)
            val directiveReader = DirectiveStringReader(
                mappingInfo,
                AnalyzingResourceCreator(
                    languageServer,
                    file.uri,
                    languageServer.dynamicRegistryManager,
                    documentSymbolAccess,
                    CommandCrafter.analyzingSourceProvider(languageServer),
                    commandTree,
                    languageServer.fileResultProcessing,
                    mappingInfo,
                    stopInfo,
                ).apply {
                    loadCache(file, languageServer.minecraftServer.commandTree)
                }
            )

            return ScopedValue.where(DataObjectDecoding.BUILTIN_REGISTRY_OVERRIDE, languageServer.dynamicRegistryManager)
                .where(VanillaLanguage.IS_ANALYZING_COMMANDS, true).call<AnalyzingResult, Nothing> {
                    var result = AnalyzingResourceCreator.tryAnalyseOnlyMacroModification(directiveReader)
                    if(result == null) {
                        // No cache hit, parse JSON instead
                        result = AnalyzingResult(mappingInfo, Position())
                        val concatenatedLines = lines.joinToString("\n")
                        val reader = StringReader(concatenatedLines)
                        val parsedStringRangeTree = try {
                            StringRangeTreeJsonReader(reader).read(Strictness.LENIENT, true)
                        } catch(e: IOException) {
                            return@call result
                        }
                        TreeOperations.forJson(
                            parsedStringRangeTree,
                            directiveReader,
                            concatenatedLines
                        ).analyzeFull(result, fileDecoder)
                        directiveReader.resourceCreator.storeCache(file, result)
                        directiveReader.resourceCreator.overlayMacros(result)
                    } else {
                        // There is no new outermost analyzing result for the cache, since only a macro was changed
                        directiveReader.resourceCreator.storeCacheKeepAnalyzingResult(file)
                        result
                    }
            }
        }

        fun codecFromMetaSection(section: MetadataSectionType<*>, optional: Boolean): RecordCodecBuilder<Unit, *> =
            if(optional) section.codec.optionalFieldOf(section.name).forNeverGetter()
            else section.codec.fieldOf(section.name).forNeverGetter()

        private fun buildDefaultTagString(): Pair<String, Range> {
            // TODO: Let user configure indent type
            val string = """
            {
                "values": []
            }
            """.trimIndent()
            val position = AnalyzingResult.getPositionFromCursor(string.indexOf(']'), FileMappingInfo(string.lines()))
            return string to Range(position, position)
        }
    }
}