package net.papierkorb2292.command_crafter.editor

import it.unimi.dsi.fastutil.objects.Object2IntMap
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
import net.minecraft.util.Util
import net.papierkorb2292.command_crafter.CommandCrafter
import net.papierkorb2292.command_crafter.editor.files.FileStat
import net.papierkorb2292.command_crafter.editor.files.FileType
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.StopInfo
import net.papierkorb2292.command_crafter.editor.processing.helper.AnalyzingResult
import net.papierkorb2292.command_crafter.editor.processing.symbols.*
import net.papierkorb2292.command_crafter.helper.DaemonThreadFactory
import net.papierkorb2292.command_crafter.helper.TrackingThreadFactory
import org.eclipse.lsp4j.FileChangeType
import org.eclipse.lsp4j.WorkspaceFullDocumentDiagnosticReport
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class WorkspaceManager(private val languageServer: MinecraftLanguageServer) {
    companion object {
        private val processingThreadFactory = DaemonThreadFactory("LanguageServerWorkspaceFilesProcessing")
    }

    private val trackingThreadFactory = TrackingThreadFactory(processingThreadFactory)

    // File infos should only be modified with a lock on 'this'. Note that 'this' should be locked before locking the symbol manager, to avoid deadlocks.
    private val workspaceFiles: MutableMap<String, WorkspaceFileAnalyzeInfo> = HashMap()
    private val workspacePackInfos: MutableMap<String, WorkspacePackInfo> = HashMap()
    private val workspacePackFolderNames: Object2IntMap<Pair<String, PackContentFileType.PackType>> = Object2IntOpenHashMap()
    private val workspaceAnalyzingUpdateCallbacks = mutableListOf<() -> Unit>()
    // Should only be modified with a lock on 'this'. Note that 'this' should be locked before locking the symbol manager, to avoid deadlocks.
    private var dirtyWorkspaceFiles = mutableSetOf<String>()

    private val analyzingFileProgressTracker = FileAnalyzingProgressTracker(languageServer)

    val processingExecutor: ExecutorService = Executors.newSingleThreadExecutor(trackingThreadFactory)
    var finishedWorkspaceScan: Boolean = false
        private set

    fun findDatapackForUri(uri: EditorURI): WorkspacePackInfo? {
        var result: WorkspacePackInfo? = null
        for(packInfo in workspacePackInfos.values) {
            if(!uri.startsWith(packInfo.baseUri)) continue
            // Even if packs are nested (for whatever reason), try to associate packs in a deterministic way (always select the innermost pack)
            if(result == null || packInfo.baseUri.path.length > result.baseUri.path.length)
                result = packInfo
        }
        return result
    }

    fun getWorkspacePackInfos(): Collection<WorkspacePackInfo> = workspacePackInfos.values

    fun scanWorkspaceForPacks() {
        val fileAccess = languageServer.getFileAccess() ?: return
        val startTime = Util.getMillis()
        addAnalyzingFuture(fileAccess.findFiles("**/pack.mcmeta").thenComposeAsync({ packMetaFiles ->
            val futures = packMetaFiles.map { packMetaFile ->
                addWorkspacePackInfo(EditorURI.parseURI(packMetaFile))
            }
            CompletableFuture.allOf(*futures.toTypedArray())
        }, processingExecutor).thenRun {
            CommandCrafter.LOGGER.debug("Finished workspace scan in ${Util.getMillis() - startTime} ms")
            finishedWorkspaceScan = true
        })
    }

    fun onWorkspaceFileChange(uri: String, changeType: FileChangeType, createdStats: FileStat?) {
        if(changeType == FileChangeType.Created && createdStats == null) {
            // Maybe the file was deleted immediately?
            CommandCrafter.LOGGER.warn("WorkspaceManager: Skipping created file without metadata")
            return
        }

        val parsedUri = EditorURI.parseURI(uri)
        val fileName = parsedUri.getFileName()
        if(fileName == "pack.mcmeta") {
            when(changeType) {
                FileChangeType.Created ->
                    if(createdStats!!.type.hasFlag(FileType.FILE))
                        addAnalyzingFuture(addWorkspacePackInfo(parsedUri))
                FileChangeType.Deleted ->
                    removeWorkspacePackInfo(parsedUri)?.let { addAnalyzingFuture(it) }
                FileChangeType.Changed -> {}
            }
        } else if(fileName == "assets" || fileName == "data") {
            if(createdStats == null || createdStats.type.hasFlag(FileType.DIRECTORY)) {
                val parent = parsedUri.getParent()
                val pack = workspacePackInfos[parent.toString()]
                if(pack != null) {
                    changeWorkspacePackFolderNameCount(pack, -1)
                    pack.updatePackType(languageServer).thenAccept {
                        changeWorkspacePackFolderNameCount(pack, 1)
                        analyzeAllPackFiles(pack)
                    }
                }
            }
        }

        if(changeType == FileChangeType.Deleted) {
            if(uri in workspaceFiles)
                stopTrackingWorkspaceFile(uri, true)
            else // When deleting a folder, vscode doesn't send delete events for all files in the folder, so find all files in the folder
                stopTrackingWorkspaceFolder(uri)
            runUpdateCallbacks()
        } else if(changeType == FileChangeType.Created && createdStats!!.type.hasFlag(FileType.FILE)) {
            addAnalyzingFuture(startTrackingWorkspaceFile(uri, parsedUri))
        } else if(changeType == FileChangeType.Changed) {
            val info = workspaceFiles[uri]
            if(info != null) {
                addAnalyzingFuture(languageServer.getFileContent(uri).thenComposeAsync({ content ->
                    info.document.replaceContent(content)
                    analyzeContent(info)
                }, processingExecutor))
            }
        }
    }

    fun updateAllFilePackInfos(): CompletableFuture<Void>? {
        var anyChanged = false
        for(file in languageServer.openFiles.values) {
            val prevPackInfo = file.workspacePackInfo
            val newPackInfo = findDatapackForUri(file.parsedUri)
            if(prevPackInfo == newPackInfo)
                continue
            anyChanged = true
            file.setWorkspacePackInfo(newPackInfo)

            file.stopAnalyzing(clearCache = true)
            file.startAnalyzingFile(languageServer)
        }

        val updateFutures = mutableListOf<CompletableFuture<*>>();
        val workspaceFilesIt = workspaceFiles.iterator()
        while(workspaceFilesIt.hasNext()) {
            val (uri, info) = workspaceFilesIt.next()
            val prevPackInfo = info.document.workspacePackInfo
            val newPackInfo = findDatapackForUri(info.document.parsedUri)
            if(prevPackInfo == newPackInfo)
                continue

            stopTrackingWorkspaceFile(uri, false)
            anyChanged = true

            if(newPackInfo == null) {
                workspaceFilesIt.remove()
                continue
            }

            info.document.setWorkspacePackInfo(newPackInfo)

            if(info.document.typedId == null) {
                workspaceFilesIt.remove()
                continue
            }

            updateFutures += startTrackingWorkspaceFile(uri, info.document.parsedUri, useExistingFile = true)
        }

        if(anyChanged) {
            languageServer.client!!.refreshDiagnostics()
            return CompletableFuture.allOf(*updateFutures.toTypedArray())
        }

        return null
    }

    // Should only be called from the processing executor
    private fun startTrackingWorkspaceFile(uri: String, parsedUri: EditorURI = EditorURI.parseURI(uri), useExistingFile: Boolean = false): CompletableFuture<Void> {
        trackingThreadFactory.assertCurrentThread()
        val info: WorkspaceFileAnalyzeInfo
        if(!useExistingFile) {
            val filePackInfo = findDatapackForUri(parsedUri) ?: return CompletableFuture.completedFuture(null)
            val document = EditorDocument(uri, mutableListOf()).apply {
                setWorkspacePackInfo(filePackInfo)
            }
            val symbolInfo = MinecraftLanguageServer.fileSymbolInfos[document.typedId?.type] ?: return CompletableFuture.completedFuture(null)
            val fileExtension = parsedUri.getFileName().substringAfter('.', "")
            if(symbolInfo.fileExtension != fileExtension)
                return CompletableFuture.completedFuture(null)

            info = WorkspaceFileAnalyzeInfo(document)
            workspaceFiles[uri] = info
        } else {
            info = workspaceFiles[uri]!!
        }

        val document = info.document
        val filePackInfo = document.workspacePackInfo!!
        val (id, type) = document.typedId!!
        val symbolInfo = MinecraftLanguageServer.fileSymbolInfos[type]!!

        val position = org.eclipse.lsp4j.Position()
        synchronized(this) { // Acquire lock on 'this' first to modify dirtyWorkspaceFiles
            languageServer.symbolManager.modifyRegistry(type) { registry ->
                val locations = registry.getOrCreateSymbol(id).declarations.workspaceLocations
                locations[uri] = mutableListOf(SymbolLocationMap.SymbolLocation(
                    org.eclipse.lsp4j.Range(position, position),
                    null,
                    SymbolDocInfo(true)
                ))
                markRelatedFilesDirty(type, id, null) // Includes newly tracked file, since it could be referencing itself and might have already been analyzed.
            }
        }

        if(symbolInfo.analyzeMode == SymbolAnalyzeMode.NoAnalyzer)
            return CompletableFuture.completedFuture(null)

        if(useExistingFile) {
            return analyzeContent(info)
        }

        return languageServer.getFileContent(uri).thenComposeAsync({ content ->
            val currentDocument = workspaceFiles[uri]?.document
            if(currentDocument == null || currentDocument.workspacePackInfo != filePackInfo)
                return@thenComposeAsync CompletableFuture.completedFuture(null)
            val fullDocument = EditorDocument.fromString(uri, content)
            fullDocument.setWorkspacePackInfo(filePackInfo)
            val info = WorkspaceFileAnalyzeInfo(fullDocument)
            workspaceFiles[uri] = info
            analyzeContent(info)
        }, processingExecutor)
    }

    // Should only be called from the processing executor
    private fun analyzeContent(info: WorkspaceFileAnalyzeInfo): CompletableFuture<Void> {
        trackingThreadFactory.assertCurrentThread()
        val documentView = info.document.getDocumentView(languageServer.symbolManager)
        val uri = info.document.uri
        val (id, type) = info.document.typedId!!
        val symbolInfo = MinecraftLanguageServer.fileSymbolInfos[type]!!
        // Synchronized to not modify the info from multiple threads at the same time. Make sure that any running analyzer can't change anything after it has been canceled
        // It would be possible to synchronize on the info object itself, but in other places we have to synchronize on 'this' anyway
        synchronized(this) {
            info.runningAnalyzer?.cancel(true)
            info.document.documentVersion++ // Increment version in case there were any changes to the document
            // Use a separate future for cancellation, such that the returned future can be completed successfully if the task was canceled, instead of cascading the cancellation through all allOf futures.
            val cancellableFuture = CompletableFuture<Void>()
            val completableFuture = CompletableFuture<Void>()
            info.runningAnalyzer = cancellableFuture
            val docInfo = languageServer.symbolManager.querySymbol(type, id, null, null) { symbol ->
                symbol.getAnyWorkspaceDocInfo(uri) // Returns a mutable copy
            } ?: throw IllegalArgumentException("Couldn't find symbol of file in analyzeContent")

            analyzingFileProgressTracker.onAnalyzeStart(uri)
            MinecraftLanguageServer.workspaceAnalyzingScheduler.schedule({ timer ->
                val startTime = Util.getMillis()
                val stopInfo = StopInfo(cancellableFuture, timer)
                val result = info.document.analyzeForWorkspace(languageServer, documentView, stopInfo)
                val wasSlow = timer.wasSlow()
                synchronized(this) { // To access info and to modify dirtyWorkspaceFiles later
                    val interrupted = timer.shouldStop()
                    if(interrupted)
                        return@schedule false

                    // Decrement counter only when task completes successfully (not when canceled through the timer, since it will be rerun)
                    analyzingFileProgressTracker.onAnalyzeEnd(uri)

                    // Discard analyzing result if the task was canceled
                    if(!cancellableFuture.isDone) {
                        info.isKnownSlow = wasSlow

                        // Manually synchronize on the symbol manager, to unbind and bind the result atomically (so there is no point at which the file's symbols are missing)
                        synchronized(languageServer.symbolManager) {
                            info.boundResult?.let {
                                languageServer.symbolManager.unbind(uri, it, dirtyWorkspaceFiles)
                            }
                            if(result != null)
                                languageServer.symbolManager.bind(uri, result, dirtyWorkspaceFiles)
                            info.boundResult = result

                            // Add doc info
                            if(symbolInfo.analyzeMode == SymbolAnalyzeMode.AnalyzerWithDocumentation) {
                                languageServer.symbolManager.modifyRegistry(type) { registry ->
                                    val symbol = registry.getSymbolOrNull(id)
                                        ?: throw IllegalArgumentException("Couldn't find symbol of file when updating doc info in analyzeContent")
                                    // Should be the only workspace declaration of this symbol through this uri
                                    symbol.declarations.workspaceLocations[uri]!![0].extraInfo = docInfo
                                }
                            }
                        }
                        dirtyWorkspaceFiles += uri
                        CommandCrafter.LOGGER.info("Finished analyzing workspace file $uri in ${Util.getMillis() - startTime} ms (slow: $wasSlow)")
                    }
                }
                completableFuture.complete(null) // Complete regardless of whether analyzing was finished or canceled. So if this file is analyzed as part of a batch, the batch can succeed and trigger its callbacks
                true
            }, info.isKnownSlow)
            return completableFuture
        }
    }

    // Should only be called from the processing executor
    @Synchronized // To access analyze info and modify dirtyWorkspaceFiles
    private fun stopTrackingWorkspaceFile(uri: String, removeEntry: Boolean) {
        trackingThreadFactory.assertCurrentThread()
        val info = if(removeEntry) workspaceFiles.remove(uri) else workspaceFiles[uri]
        val typedId = info?.document?.typedId
        if(typedId != null) {
            info.runningAnalyzer?.cancel(true)
            synchronized(languageServer.symbolManager) {
                info.boundResult?.let {
                    languageServer.symbolManager.unbind(uri, it, dirtyWorkspaceFiles)
                }
                info.boundResult = null
                languageServer.symbolManager.modifyRegistry(typedId.type) { registry ->
                    registry.getSymbolOrNull(typedId.id)?.declarations?.removeWorkspaceLocation(uri)
                    markRelatedFilesDirty(typedId.type, typedId.id, null)
                    registry.tryRemoveEmptySymbol(typedId.id)
                }
            }
        }
        dirtyWorkspaceFiles += uri // Mark as dirty so any diagnostics from this file can be removed
    }


    // Should only be called from the processing executor
    @Synchronized // To access analyze info and modify dirtyWorkspaceFiles
    private fun stopTrackingWorkspaceFolder(uri: String) {
        trackingThreadFactory.assertCurrentThread()
        val iterator = workspaceFiles.iterator()
        while(iterator.hasNext()) {
            val (fileUri, info) = iterator.next()
            if(fileUri.startsWith(uri)) {
                val typedId = info.document.typedId
                if(typedId != null) {
                    info.runningAnalyzer?.cancel(true)
                    synchronized(languageServer.symbolManager) {
                        info.boundResult?.let {
                            languageServer.symbolManager.unbind(fileUri, it, dirtyWorkspaceFiles)
                        }
                        info.boundResult = null
                        languageServer.symbolManager.modifyRegistry(typedId.type) { registry ->
                            registry.getSymbolOrNull(typedId.id)?.declarations?.removeWorkspaceLocation(fileUri)
                            markRelatedFilesDirty(typedId.type, typedId.id, null)
                            registry.tryRemoveEmptySymbol(typedId.id)
                        }
                    }
                }
                dirtyWorkspaceFiles += fileUri // Mark as dirty so any diagnostics from this file can be removed
                iterator.remove()
            }
        }
    }

    // Should only be called from the processing executor
    private fun addWorkspacePackInfo(packMetaUri: EditorURI): CompletableFuture<Void> {
        trackingThreadFactory.assertCurrentThread()
        val parent = packMetaUri.getParent()
        val parentString = parent.toString()
        if(workspacePackInfos.containsKey(parentString))
            return CompletableFuture.completedFuture(null)
        return WorkspacePackInfo.forFolder(parent, languageServer).thenComposeAsync({ newPackInfo ->
            workspacePackInfos[parentString] = newPackInfo
            changeWorkspacePackFolderNameCount(newPackInfo, 1)
            val fileFutures = mutableListOf<CompletableFuture<*>>()
            updateAllFilePackInfos()?.let { fileFutures += it }
            val fileAccess = languageServer.getFileAccess() ?: return@thenComposeAsync CompletableFuture.completedFuture(null)
            val files = fileAccess.findFilesRelative(FindFilesRelativeParams(newPackInfo.baseUri.toString(), "**")).get()

            for(uri in files) {
                val existingInfo = workspaceFiles[uri]
                if(existingInfo != null) {
                    val newFilePackInfo = findDatapackForUri(existingInfo.document.parsedUri)
                    if(newFilePackInfo == newPackInfo) {
                        stopTrackingWorkspaceFile(uri, false)
                        existingInfo.document.setWorkspacePackInfo(newPackInfo)
                        fileFutures += startTrackingWorkspaceFile(uri, existingInfo.document.parsedUri, true)
                    }
                } else {
                    fileFutures += startTrackingWorkspaceFile(uri)
                }
            }
            CompletableFuture.allOf(*fileFutures.toTypedArray())
        }, processingExecutor)
    }

    // Should only be called from the processing executor
    private fun removeWorkspacePackInfo(packMetaUri: EditorURI): CompletableFuture<Void>? {
        trackingThreadFactory.assertCurrentThread()
        val baseUri = packMetaUri.getParent().toString()
        val pack = workspacePackInfos.remove(baseUri)
        if(pack != null) {
            changeWorkspacePackFolderNameCount(pack, -1)
            return updateAllFilePackInfos()
        }
        return null
    }

    // Should only be called from the processing executor
    private fun changeWorkspacePackFolderNameCount(pack: WorkspacePackInfo, amount: Int) {
        trackingThreadFactory.assertCurrentThread()
        val packType = pack.packType ?: return
        val key = pack.packFolderName to packType
        val count = workspacePackFolderNames.getInt(key) + amount
        if(count > 0)
            workspacePackFolderNames.put(key, count)
        else
            workspacePackFolderNames.removeInt(key)
    }

    private fun analyzeAllPackFiles(pack: WorkspacePackInfo) {
        languageServer.analyzeAllFiles { file -> file.workspacePackInfo == pack }
    }

    fun analyzeAllWorkspaceFiles(condition: ((EditorDocument) -> Boolean) = { true }) {
        processingExecutor.submit {
            val startTime = Util.getMillis()
            val futures = mutableListOf<CompletableFuture<*>>()
            for(info in workspaceFiles.values) {
                if(!condition(info.document)) continue
                futures += analyzeContent(info)
            }
            addAnalyzingFuture(CompletableFuture.allOf(*futures.toTypedArray()).thenRun {
                CommandCrafter.LOGGER.debug("Finished analyze all workspace files in ${Util.getMillis() - startTime} ms")
            })
        }
    }

    @Synchronized
    fun getDiagnosticsForFile(uri: String): WorkspaceFullDocumentDiagnosticReport {
        val info = workspaceFiles[uri] ?: return WorkspaceFullDocumentDiagnosticReport(emptyList(), uri, null)
        val result = info.boundResult ?: return WorkspaceFullDocumentDiagnosticReport(emptyList(), uri, null)
        val diagnostics = result.diagnostics + languageServer.symbolManager.markUnknownSymbols(result)
        return WorkspaceFullDocumentDiagnosticReport(diagnostics, uri, null)
    }

    /**
     * Registers a callback that will be called whenever a change to the workspace finishes processing
     */
    fun addWorkspaceAnalyzingUpdateCallback(callback: () -> Unit) {
        workspaceAnalyzingUpdateCallbacks.add(callback)
    }

    private fun addAnalyzingFuture(future: CompletableFuture<*>) {
        future.thenRun {
            runUpdateCallbacks()
        }
    }

    fun runUpdateCallbacks() {
        for(callback in workspaceAnalyzingUpdateCallbacks) {
            callback()
        }
    }

    @Synchronized
    private fun <TKey> markRelatedFilesDirty(symbolType: SymbolType<TKey>, key: TKey, filter: SymbolLocationFilter?) {
        languageServer.symbolManager.markRelatedFilesDirty(symbolType, key, dirtyWorkspaceFiles, filter)
    }

    @Synchronized
    fun fetchAndClearDirtyWorkspaceFiles(): Set<String> {
        val dirtyFiles = dirtyWorkspaceFiles
        dirtyWorkspaceFiles = mutableSetOf()
        return dirtyFiles
    }

    @Synchronized
    fun markDirtyAndUpdate(uri: String) {
        dirtyWorkspaceFiles += uri
        runUpdateCallbacks()
    }

    class WorkspaceFileAnalyzeInfo(
        val document: EditorDocument,
        var runningAnalyzer: CompletableFuture<*>? = null,
        var boundResult: AnalyzingResult? = null,
        var isKnownSlow: Boolean = false,
    )
}
