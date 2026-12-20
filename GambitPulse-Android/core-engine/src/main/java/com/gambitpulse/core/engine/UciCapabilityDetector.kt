package com.gambitpulse.core.engine

import com.gambitpulse.core.domain.AnalysisReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class UciCapability(
    val available: Boolean,
    val executablePath: String?,
    val engineName: String?,
    val reason: String
)

/**
 * Performs a genuine UCI handshake. A present file alone is never considered a working engine.
 * The caller must provide an executable built for the current Android ABI.
 */
class UciCapabilityDetector {
    suspend fun detect(engineFile: File): UciCapability = withContext(Dispatchers.IO) {
        if (!engineFile.exists() || !engineFile.isFile) {
            return@withContext UciCapability(false, null, null, "Stockfish executable not found.")
        }
        if (!engineFile.canExecute()) {
            return@withContext UciCapability(false, engineFile.absolutePath, null, "Engine file is not executable.")
        }
        try {
            val process = ProcessBuilder(engineFile.absolutePath)
                .redirectErrorStream(true)
                .start()
            process.outputStream.bufferedWriter().use { writer ->
                writer.write("uci\n")
                writer.flush()
            }
            val completed = process.waitFor(3, TimeUnit.SECONDS)
            if (!completed) {
                process.destroyForcibly()
                return@withContext UciCapability(false, engineFile.absolutePath, null, "UCI handshake timed out.")
            }
            val output = process.inputStream.bufferedReader().readText()
            val name = Regex("(?m)^id name (.+)$").find(output)?.groupValues?.get(1)
            val ok = output.lineSequence().any { it.trim() == "uciok" } && name != null
            UciCapability(ok, engineFile.absolutePath, name,
                if (ok) "UCI handshake verified." else "Executable did not return a valid UCI identity and uciok.")
        } catch (e: Exception) {
            UciCapability(false, engineFile.absolutePath, null, "Engine launch failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }
}
