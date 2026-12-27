package net.papierkorb2292.command_crafter.editor

import net.papierkorb2292.command_crafter.CommandCrafter
import net.papierkorb2292.command_crafter.editor.processing.StopInfo
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.helper.FileAnalyseHandler
import net.papierkorb2292.command_crafter.editor.processing.symbols.ImmutableSymbolAccess
import net.papierkorb2292.command_crafter.editor.processing.symbols.OpenFileSymbolAccess
import net.papierkorb2292.command_crafter.editor.processing.symbols.SymbolManager
import net.papierkorb2292.command_crafter.editor.processing.symbols.WorkspacePackInfo
import net.papierkorb2292.command_crafter.helper.DaemonThreadFactory
import net.papierkorb2292.command_crafter.helper.WrappingExecutorService
import net.papierkorb2292.command_crafter.parser.FileMappingInfo
import org.eclipse.lsp4j.TextDocumentContentChangeEvent
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

class EditorDocument(val uri: String, val lines: MutableList<StringBuilder>) {
    val parsedUri = EditorURI.parseURI(uri)

    private val cachedLineStrings: MutableList<String?> = lines.mapTo(ArrayList(lines.size)) { null }
    private var analyzeHandler: FileAnalyseHandler? = null
    private var currentAnalyzer: RunningAnalyzer? = null
    val runningAnalyzers = mutableSetOf<RunningAnalyzer>()
    var documentVersion = 0
    var persistentAnalyzerData: PersistentAnalyzerData = PersistentAnalyzerData(null, -1)
        private set
    var workspacePackInfo: WorkspacePackInfo? = null
        private set
    var typedId: WorkspacePackInfo.TypedId? = null
        private set

    init {
        updateAnalyzeHandler()
    }

    companion object {
        const val LINE_SEPARATOR = "\r\n"
        private val backingExecutor = Executors.newFixedThreadPool(5, DaemonThreadFactory("EditorDocumentAnalyzer"))
        val analyzerExecutor = WrappingExecutorService.withErrorCallback(backingExecutor) { e ->
            CommandCrafter.LOGGER.error("Analyzer task threw error", e)
        }

        fun linesFromString(content: String) = linesFromStrings(content.lines())
        fun linesFromStrings(lines: List<String>): MutableList<StringBuilder> = lines.mapTo(ArrayList(lines.size), ::StringBuilder)
        fun fromString(uri: String, content: String) = fromLines(uri, content.lines())
        fun fromLines(uri: String, lines: List<String>) = EditorDocument(uri, lines.mapTo(ArrayList(lines.size), ::StringBuilder))
    }

    @Synchronized
    fun stringifyLines() = lines.mapIndexed { index, builder ->
        val cached = cachedLineStrings[index]
        if(cached != null) {
            cached
        } else {
            val string = builder.toString()
            cachedLineStrings[index] = string
            string
        }
    }
    fun createFileMappingInfo() = FileMappingInfo(stringifyLines())

    @Synchronized
    fun applyContentChanges(changes: List<TextDocumentContentChangeEvent>, version: Int) {
        documentVersion = version
        for(change in changes) {
            applyContentChange(
                change.range.start.line,
                change.range.end.line,
                change.range.start.character,
                change.range.end.character,
                change.text
            )
        }
    }

    @Synchronized
    fun applyContentChange(change: TextDocumentContentChangeEvent) =
        applyContentChange(
            change.range.start.line,
            change.range.end.line,
            change.range.start.character,
            change.range.end.character,
            change.text
        )

    @Synchronized
    fun applyContentChange(
        startLine: Int,
        endLine: Int,
        startChar: Int,
        endChar: Int,
        newText: String,
    ) {
        if (startLine >= lines.size || endLine >= lines.size || startLine > endLine || (startLine == endLine && startChar > endChar)) {
            CommandCrafter.LOGGER.error("Received invalid incremental file modification: from ${startLine}:${startChar} to ${endLine}:${endChar}. Current line count: ${lines.size}")
            return
        }

        val newLines = newText.lineSequence().iterator()
        val startLineText = lines[startLine]
        val endLineText = lines[endLine]
        val secondLine = startLine + 1
        cachedLineStrings[startLine] = null
        if (startLine == endLine) {
            if (!newLines.hasNext()) {
                startLineText.delete(startChar, endChar)
                return
            }
            val firstLineText = newLines.next()
            if (!newLines.hasNext()) {
                startLineText.replace(startChar, endChar, firstLineText)
                return
            }
            //The line needs to be split up, because the new text consists of multiple lines
            val endText = startLineText.substring(endChar)
            startLineText.replace(startChar, startLineText.length, firstLineText)
            var currentLine = secondLine
            do {
                val line = newLines.next()
                cachedLineStrings.add(currentLine, null)
                if(!newLines.hasNext()) {
                    lines.add(currentLine, StringBuilder(line).append(endText))
                    break
                }
                lines.add(currentLine++, StringBuilder(line))
            } while(true)
        } else {
            cachedLineStrings[endLine] = null
            startLineText.replace(startChar, startLineText.length, if (newLines.hasNext()) newLines.next() else "")
            if (!newLines.hasNext()) {
                //The start and end line have to be joined, since the new text has fewer than two lines
                startLineText.append(endLineText.substring(endChar))
                lines.subList(secondLine, endLine + 1).clear()
                cachedLineStrings.subList(secondLine, endLine + 1).clear()
                return
            }
            var currentLine = secondLine
            do {
                val line = newLines.next()
                if(!newLines.hasNext()) {
                    endLineText.replace(0, endChar, line)
                    break
                }
                if(currentLine < endLine) {
                    cachedLineStrings[currentLine] = null
                    lines[currentLine++] = StringBuilder(line)
                } else {
                    cachedLineStrings.add(currentLine, null)
                    lines.add(currentLine++, StringBuilder(line))
                }
            } while(true);
            if(currentLine < endLine) {
                lines.subList(currentLine, endLine).clear()
                cachedLineStrings.subList(currentLine, endLine).clear()
            }
        }
    }

    @Synchronized
    fun replaceContent(newContent: String) {
        lines.clear()
        cachedLineStrings.clear()
        lines.addAll(linesFromString(newContent))
        cachedLineStrings.addAll(lines.mapTo(ArrayList(lines.size)) { null })
    }

    @Synchronized
    fun analyzeFile(languageServer: MinecraftLanguageServer): RunningAnalyzer? {
        val analyzer = startAnalyzingFile(languageServer) ?: return null
        analyzer.onNewDependent()
        return analyzer
    }

    @Synchronized
    fun startAnalyzingFile(languageServer: MinecraftLanguageServer): RunningAnalyzer? {
        val analyzeHandler = this.analyzeHandler ?: return null
        val runningAnalyzer = currentAnalyzer
        if(runningAnalyzer != null)
            return runningAnalyzer

        val fileSymbols = SymbolManager()
        val combinedSymbols = OpenFileSymbolAccess(uri, languageServer.symbolManager, fileSymbols)
        // Copy relevant data to DocumentView to prevent race conditions
        val documentView = getDocumentView(combinedSymbols)
        val completableFuture = CompletableFuture<AnalyzingResult>()
        val newAnalyzer = RunningAnalyzer(completableFuture, combinedSymbols, true, 0, false)
        currentAnalyzer = newAnalyzer
        runningAnalyzers += newAnalyzer
        analyzerExecutor.submit {
            val result = analyzeHandler.analyze(documentView, languageServer, StopInfo(completableFuture, null))
            fileSymbols.bind(uri, result)
            synchronized(this) {
                if(newAnalyzer.shouldUpdateCache && documentView.documentVersion > persistentAnalyzerData.documentVersion) {
                    persistentAnalyzerData = PersistentAnalyzerData(documentView.persistentAnalyzerData, documentView.documentVersion)
                }
            }
            completableFuture.complete(result)
        }
        completableFuture.thenRun {
            synchronized(this) {
                runningAnalyzers -= newAnalyzer
            }
        }
        return newAnalyzer
    }

    fun analyzeForWorkspace(languageServer: MinecraftLanguageServer, documentView: DocumentView, stopInfo: StopInfo): AnalyzingResult? {
        val analyzeHandler = this.analyzeHandler ?: return null
        return analyzeHandler.analyze(documentView, languageServer, stopInfo)
    }

    @Synchronized
    fun getDocumentView(combinedSymbols: ImmutableSymbolAccess) =
        DocumentView(
            uri,
            createFileMappingInfo(),
            combinedSymbols,
            workspacePackInfo,
            typedId,
            documentVersion,
            persistentAnalyzerData.data
        )

    @Synchronized
    fun stopAnalyzing(forceCancel: Boolean = false, clearCache: Boolean = false) {
        runningAnalyzers.forEach {
            it.softCancelled = true
            if(forceCancel || it.dependents == 0)
                it.result.cancel(true)
        }
        if(clearCache) {
            persistentAnalyzerData = PersistentAnalyzerData(null, -1)
            runningAnalyzers.forEach {
                it.shouldUpdateCache = false
            }
        }
        runningAnalyzers.clear()
        currentAnalyzer = null
    }

    fun <T> registerAnalyzerCancel(analyzer: RunningAnalyzer, future: CompletableFuture<T>): CompletableFuture<T> {
        future.whenComplete { _, throwable ->
            if(throwable is CancellationException) {
                synchronized(this) {
                    if(analyzer.onDependentCancelled(analyzer != currentAnalyzer))
                        runningAnalyzers -= analyzer
                }
            }
        }
        // Make sure to return the original future, because that's the one that LSP4J will complete with a CancellationException.
        // Completing the future returned by `whenComplete` wouldn't trigger the callback.
        return future
    }

    fun setWorkspacePackInfo(packInfo: WorkspacePackInfo?) {
        if(packInfo == workspacePackInfo) return
        workspacePackInfo = packInfo
        typedId = packInfo?.idFromUri(parsedUri)
        updateAnalyzeHandler()
    }

    private fun updateAnalyzeHandler() {
        analyzeHandler = MinecraftLanguageServer.analyzers.firstOrNull { it.canHandle(this) }
    }

    data class PersistentAnalyzerData(val data: Any?, val documentVersion: Int)

    class DocumentView(
        val uri: String,
        val mappingInfo: FileMappingInfo,
        val documentSymbolAccess: ImmutableSymbolAccess,
        val workspacePackInfo: WorkspacePackInfo?,
        val typedId: WorkspacePackInfo.TypedId?,
        val documentVersion: Int,
        var persistentAnalyzerData: Any? = null
    )

    class RunningAnalyzer(val result: CompletableFuture<AnalyzingResult>, val combinedSymbols: ImmutableSymbolAccess, var shouldUpdateCache: Boolean, var dependents: Int, var softCancelled: Boolean) {
        fun onNewDependent() {
            dependents++
        }

        fun onDependentCancelled(canCancelAnalyzer: Boolean): Boolean {
            if(--dependents == 0 && canCancelAnalyzer) {
                result.cancel(true)
                return true
            }
            return false
        }
    }
}