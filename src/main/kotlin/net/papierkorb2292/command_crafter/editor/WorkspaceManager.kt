package net.papierkorb2292.command_crafter.editor

import it.unimi.dsi.fastutil.objects.Object2IntMap
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap
import net.papierkorb2292.command_crafter.CommandCrafter
import net.papierkorb2292.command_crafter.editor.files.FileStat
import net.papierkorb2292.command_crafter.editor.files.FileType
import net.papierkorb2292.command_crafter.editor.processing.PackContentFileType
import net.papierkorb2292.command_crafter.editor.processing.symbols.*
import net.papierkorb2292.command_crafter.helper.DaemonThreadFactory
import net.papierkorb2292.command_crafter.helper.TrackingThreadFactory
import org.eclipse.lsp4j.FileChangeType
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class WorkspaceManager(private val languageServer: MinecraftLanguageServer) {
    companion object {
        private val processingThreadFactory = DaemonThreadFactory("LanguageServerWorkspaceFilesProcessing")
    }

    private val trackingThreadFactory = TrackingThreadFactory(processingThreadFactory)

    private val workspaceFiles: MutableMap<String, EditorDocument> = HashMap()
    private val workspacePackInfos: MutableMap<String, WorkspacePackInfo> = HashMap()
    private val workspacePackFolderNames: Object2IntMap<Pair<String, PackContentFileType.PackType>> = Object2IntOpenHashMap()
    private val workspaceAnalyzingUpdateCallbacks = mutableListOf<() -> Unit>()
    private var dirtyWorkspaceFiles = mutableSetOf<String>()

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
        addAnalyzingFuture(fileAccess.findFiles("**/pack.mcmeta").thenComposeAsync({ packMetaFiles ->
            val futures = packMetaFiles.map { packMetaFile ->
                addWorkspacePackInfo(EditorURI.parseURI(packMetaFile))
            }
            CompletableFuture.allOf(*futures.toTypedArray())
        }, processingExecutor).thenRun {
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

            file.stopAnalyzing()
            file.persistentAnalyzerData = null
            file.startAnalyzingFile(languageServer)
        }

        val updateFutures = mutableListOf<CompletableFuture<*>>();
        val workspaceFilesIt = workspaceFiles.iterator()
        while(workspaceFilesIt.hasNext()) {
            val (uri, file) = workspaceFilesIt.next()
            val prevPackInfo = file.workspacePackInfo
            val newPackInfo = findDatapackForUri(file.parsedUri)
            if(prevPackInfo == newPackInfo)
                continue

            stopTrackingWorkspaceFile(uri, false)
            anyChanged = true

            if(newPackInfo == null) {
                workspaceFilesIt.remove()
                continue
            }

            file.setWorkspacePackInfo(newPackInfo)

            if(file.typedId == null) {
                workspaceFilesIt.remove()
                continue
            }

            updateFutures += startTrackingWorkspaceFile(uri, file.parsedUri, useExistingFile = true)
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
        val document: EditorDocument
        if(!useExistingFile) {
            val filePackInfo = findDatapackForUri(parsedUri) ?: return CompletableFuture.completedFuture(null)
            document = EditorDocument(uri, mutableListOf()).apply {
                setWorkspacePackInfo(filePackInfo)
            }
            val symbolInfo = MinecraftLanguageServer.fileSymbolInfos[document.typedId?.type] ?: return CompletableFuture.completedFuture(null)
            val fileExtension = parsedUri.getFileName().substringAfter('.', "")
            if(symbolInfo.fileExtension != fileExtension)
                return CompletableFuture.completedFuture(null)

            workspaceFiles[uri] = document
        } else {
            document = workspaceFiles[uri]!!
        }

        val filePackInfo = document.workspacePackInfo!!
        val (id, type) = document.typedId!!
        val symbolInfo = MinecraftLanguageServer.fileSymbolInfos[type]!!

        val position = org.eclipse.lsp4j.Position()
        languageServer.symbolManager.modifyRegistry(type) { registry ->
            val locations = registry.getOrCreateSymbol(id).declarations.workspaceLocations
            locations[uri] = mutableListOf(SymbolLocationMap.SymbolLocation(
                org.eclipse.lsp4j.Range(position, position),
                null,
                SymbolDocInfo(true)
            ))
            markRelatedFilesDirty(type, id, null) // Includes newly tracked file, since it could be referencing itself and might have already been analyzed.
        }

        if(symbolInfo.analyzeMode == SymbolAnalyzeMode.NoAnalyzer)
            return CompletableFuture.completedFuture(null)

        fun analyzeContent(): CompletableFuture<Void> {
            // TODO: Analyze
            if(symbolInfo.analyzeMode == SymbolAnalyzeMode.AnalyzerWithDocumentation) {
                // TODO: Add symbol again later if analyzer provides documentation, but only if analyzer wasn't cancelled (file was deleted, packs changed, etc.)
            }
            return CompletableFuture.completedFuture(null)
        }

        if(useExistingFile) {
            return analyzeContent()
        }

        return languageServer.getFileContent(uri).thenComposeAsync({ content ->
            val currentDocument = workspaceFiles[uri]
            if(currentDocument == null || currentDocument.workspacePackInfo != filePackInfo)
                return@thenComposeAsync CompletableFuture.completedFuture(null)
            val fullDocument = EditorDocument.fromString(uri, content)
            // TODO: Set document version
            fullDocument.setWorkspacePackInfo(filePackInfo)
            workspaceFiles[uri] = fullDocument
            analyzeContent()
        }, processingExecutor)
    }

    // Should only be called from the processing executor
    private fun stopTrackingWorkspaceFile(uri: String, removeEntry: Boolean) {
        trackingThreadFactory.assertCurrentThread()
        val file = if(removeEntry) workspaceFiles.remove(uri) else workspaceFiles[uri]
        val typedId = file?.typedId
        if(typedId != null) {
            languageServer.symbolManager.modifyRegistry(typedId.type) { registry ->
                registry.getSymbolOrNull(typedId.id)?.declarations?.removeWorkspaceLocation(uri)
                markRelatedFilesDirty(typedId.type, typedId.id, null)
                registry.tryRemoveEmptySymbol(typedId.id)
            }
        }
    }


    // Should only be called from the processing executor
    private fun stopTrackingWorkspaceFolder(uri: String) {
        trackingThreadFactory.assertCurrentThread()
        val iterator = workspaceFiles.iterator()
        while(iterator.hasNext()) {
            val (fileUri, file) = iterator.next()
            if(fileUri.startsWith(uri)) {
                val typedId = file.typedId
                if(typedId != null) {
                    languageServer.symbolManager.modifyRegistry(typedId.type) { registry ->
                        registry.getSymbolOrNull(typedId.id)?.declarations?.removeWorkspaceLocation(fileUri)
                        markRelatedFilesDirty(typedId.type, typedId.id, null)
                        registry.tryRemoveEmptySymbol(typedId.id)
                    }
                }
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
                val existingFile = workspaceFiles[uri]
                if(existingFile != null) {
                    val newFilePackInfo = findDatapackForUri(existingFile.parsedUri)
                    if(newFilePackInfo == newPackInfo) {
                        stopTrackingWorkspaceFile(uri, false)
                        existingFile.setWorkspacePackInfo(newPackInfo)
                        fileFutures += startTrackingWorkspaceFile(uri, existingFile.parsedUri, true)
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
}
