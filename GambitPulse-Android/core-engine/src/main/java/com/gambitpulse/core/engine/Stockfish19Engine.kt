package com.gambitpulse.core.engine

import android.content.Context
import com.gambitpulse.core.domain.AnalysisReport
import com.gambitpulse.core.domain.PrincipalVariation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.BufferedWriter
import java.util.concurrent.TimeUnit

/**
 * A single reusable Stockfish 19 UCI process. Calls are serialized; cancelling
 * an active analysis sends UCI "stop" and drains bestmove before the next go.
 */
class Stockfish19Engine(context: Context) {
    private val appContext = context.applicationContext
    private val commandMutex = Mutex()
    @Volatile private var process: Process? = null
    private var reader: BufferedReader? = null
    private var writer: BufferedWriter? = null
    @Volatile private var activeSearch = false
    @Volatile private var actualEngineName: String? = null

    suspend fun analyze(
        fen: String = START_FEN,
        depth: Int = 12,
        maxTimeMs: Long? = null,
        multiPv: Int = 3
    ): AnalysisReport = withContext(Dispatchers.IO) {
        val safeDepth = depth.coerceIn(MIN_ANALYSIS_DEPTH, MAX_ANALYSIS_DEPTH)
        val safeMultiPv = multiPv.coerceIn(1, 3)
        commandMutex.withLock {
            ensureEngine()
            val input = writer ?: throw IOException("Stockfish UCI input is unavailable.")
            val output = reader ?: throw IOException("Stockfish UCI output is unavailable.")
            try {
                send(input, "stop")
                send(input, "setoption name MultiPV value $safeMultiPv")
                send(input, "isready")
                readUntil(output, 8_000) { it.trim() == "readyok" }
                send(input, "position fen $fen")
                val safeTimeMs = maxTimeMs?.coerceIn(750L, 5_000L)
                activeSearch = true
                send(input, if (safeTimeMs == null) "go depth $safeDepth" else "go depth $safeDepth movetime $safeTimeMs")
                val lines = try {
                    readUntil(output, 45_000) { it.startsWith("bestmove ") }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        try {
                            send(input, "stop")
                            readUntil(output, 3_000) { it.startsWith("bestmove ") }
                        } catch (_: Exception) {
                            resetProcess()
                        }
                    }
                    throw cancelled
                } finally {
                    activeSearch = false
                }
                val bestMove = lines.lastOrNull { it.startsWith("bestmove ") }
                    ?.trim()?.split(Regex("\\s+"))?.getOrNull(1)
                    ?.takeUnless { it == "(none)" || it == "0000" }
                val infos = lines.filter { it.startsWith("info ") && it.contains(" pv ") }
                    .mapNotNull(::parseInfo)
                    .groupBy { it.multiPv }
                    .mapNotNull { (_, candidates) -> candidates.maxByOrNull { it.depth } }
                    .sortedBy { it.multiPv }
                val primary = infos.firstOrNull()
                AnalysisReport(
                    fen = fen,
                    depth = primary?.depth ?: safeDepth,
                    nodes = primary?.nodes ?: 0L,
                    nodesPerSecond = primary?.nps ?: 0L,
                    bestMoveUci = bestMove,
                    variations = infos.map {
                        PrincipalVariation(it.multiPv, it.pv, it.scoreCp, it.mate, it.depth)
                    },
                    engineName = actualEngineName ?: "Unknown UCI engine",
                    completed = bestMove != null && actualEngineName?.contains("Stockfish", ignoreCase = true) == true,
                    diagnostics = if (bestMove != null) listOf("Live UCI bestmove received from ${actualEngineName ?: "engine"}.")
                        else listOf("UCI process returned no legal bestmove.")
                )
            } catch (error: Exception) {
                if (error !is CancellationException) resetProcess()
                throw error
            }
        }
    }

    private suspend fun ensureEngine() {
        if (process?.isAlive == true && reader != null && writer != null) return
        resetProcess()
        val binary = File(appContext.applicationInfo.nativeLibraryDir, "libstockfish.so")
        if (!binary.isFile || !binary.canExecute()) {
            throw IOException("The packaged Stockfish 19 ARM64 executable is missing or not executable: ${binary.absolutePath}")
        }
        val dir = File(appContext.filesDir, "engines/stockfish19")
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create the Stockfish working directory.")
        val launched = ProcessBuilder(binary.absolutePath).directory(dir).redirectErrorStream(true).start()
        process = launched
        reader = launched.inputStream.bufferedReader()
        writer = launched.outputStream.bufferedWriter()
        val input = writer ?: throw IOException("Stockfish input stream failed.")
        val output = reader ?: throw IOException("Stockfish output stream failed.")
        send(input, "uci")
        val handshake = readUntil(output, 8_000) { it.trim() == "uciok" }
        actualEngineName = handshake.firstNotNullOfOrNull {
            Regex("^id name (.+)$").find(it)?.groupValues?.get(1)
        } ?: throw IOException("Stockfish did not identify itself in its UCI handshake.")
        send(input, "setoption name Threads value 1")
        send(input, "setoption name Hash value 64")
        send(input, "isready")
        readUntil(output, 8_000) { it.trim() == "readyok" }
    }

    private fun send(output: BufferedWriter, command: String) {
        output.write(command)
        output.newLine()
        output.flush()
    }

    private suspend fun readUntil(
        input: BufferedReader,
        timeoutMs: Long,
        stopWhen: (String) -> Boolean
    ): List<String> {
        val lines = mutableListOf<String>()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            currentCoroutineContext().ensureActive()
            var consumed = false
            while (input.ready()) {
                val line = input.readLine() ?: throw IOException("Stockfish process closed its output.")
                lines += line
                consumed = true
                if (stopWhen(line)) return lines
            }
            if (!consumed) delay(8)
        }
        throw IOException("Stockfish 19 did not respond before the timeout.")
    }

    private fun parseInfo(line: String): ParsedInfo? {
        val tokens = line.trim().split(Regex("\\s+"))
        fun after(key: String): String? = tokens.getOrNull(tokens.indexOf(key) + 1).takeIf { tokens.contains(key) }
        val depth = after("depth")?.toIntOrNull() ?: return null
        val multiPv = after("multipv")?.toIntOrNull() ?: 1
        val nodes = after("nodes")?.toLongOrNull() ?: 0L
        val nps = after("nps")?.toLongOrNull() ?: 0L
        val scoreIndex = tokens.indexOf("score")
        val scoreType = tokens.getOrNull(scoreIndex + 1)
        val scoreValue = tokens.getOrNull(scoreIndex + 2)?.toIntOrNull()
        val pvIndex = tokens.indexOf("pv")
        if (pvIndex < 0 || pvIndex + 1 >= tokens.size) return null
        return ParsedInfo(
            multiPv, depth, nodes, nps,
            scoreValue.takeIf { scoreType == "cp" },
            scoreValue.takeIf { scoreType == "mate" },
            tokens.drop(pvIndex + 1)
        )
    }

    private fun resetProcess() {
        activeSearch = false
        try { writer?.write("quit"); writer?.newLine(); writer?.flush() } catch (_: Exception) { }
        try { reader?.close() } catch (_: Exception) { }
        try { writer?.close() } catch (_: Exception) { }
        process?.let { p ->
            if (p.isAlive) {
                p.destroy()
                try { if (!p.waitFor(500, TimeUnit.MILLISECONDS)) p.destroyForcibly() }
                catch (_: InterruptedException) { p.destroyForcibly(); Thread.currentThread().interrupt() }
            }
        }
        process = null
        reader = null
        writer = null
        actualEngineName = null
    }

    fun close() {
        resetProcess()
    }

    private data class ParsedInfo(
        val multiPv: Int,
        val depth: Int,
        val nodes: Long,
        val nps: Long,
        val scoreCp: Int?,
        val mate: Int?,
        val pv: List<String>
    )

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
        private const val MIN_ANALYSIS_DEPTH = 1
        private const val MAX_ANALYSIS_DEPTH = 18
    }
}
