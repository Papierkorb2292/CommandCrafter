package net.papierkorb2292.command_crafter.editor

import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either

class FileAnalyzingProgressTracker(val languageServer: MinecraftLanguageServer) {
    private var fileAnalyzerCount = mutableMapOf<String, Int>()
    private var runningProgressId: Either<String, Int>? = null

    @Synchronized
    fun onAnalyzeStart(uri: String) {
        fileAnalyzerCount[uri] = fileAnalyzerCount.getOrDefault(uri, 0) + 1

        if(runningProgressId != null) {
            sendProgressUpdate()
            return
        }

        // Only start a progress when there are multiple files being analyzed, so we don't start a progress anytime a file is saved
        if(fileAnalyzerCount.size <= 1) return

        runningProgressId = Either.forRight(languageServer.getNextProgressId())
        languageServer.client!!.createProgress(WorkDoneProgressCreateParams(runningProgressId))
        languageServer.client!!.notifyProgress(
            ProgressParams(
                runningProgressId,
                Either.forLeft(WorkDoneProgressBegin().apply {
                    title = "Analyzing Workspace"
                    message = getProgressMessage()
                    percentage = getProgressPercentage()
                })
            )
        )
    }

    @Synchronized
    fun onAnalyzeEnd(uri: String) {
        val count = fileAnalyzerCount[uri] ?: return
        fileAnalyzerCount[uri] = count - 1

        if(fileAnalyzerCount.all { it.value == 0}) {
            if(runningProgressId != null) {
                languageServer.client!!.notifyProgress(ProgressParams(runningProgressId, Either.forLeft(WorkDoneProgressEnd())))
                runningProgressId = null
            }
        } else if(runningProgressId != null) {
            sendProgressUpdate()
        }
    }

    @Synchronized
    private fun getProgressMessage(): String {
        val total = fileAnalyzerCount.size
        val finished = fileAnalyzerCount.count { it.value == 0 }
        return "$finished/$total files"
    }

    @Synchronized
    private fun getProgressPercentage(): Int {
        val total = fileAnalyzerCount.size
        val finished = fileAnalyzerCount.count { it.value == 0 }
        return if(total == 0) 0 else finished * 100 / total
    }

    @Synchronized
    private fun sendProgressUpdate() {
        assert(runningProgressId != null)
        languageServer.client!!.notifyProgress(
            ProgressParams(
                runningProgressId,
                Either.forLeft(WorkDoneProgressReport().apply {
                    message = getProgressMessage()
                    percentage = getProgressPercentage()
                })
            )
        )
    }
}
