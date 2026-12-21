package com.gambitpulse.core.engine

import android.content.Context
import com.gambitpulse.core.domain.AnalysisReport
import com.gambitpulse.core.domain.PrincipalVariation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Runs the official Stockfish 19 Android ARM64 executable through UCI. */
class Stockfish19Engine(context: Context) {
    private val appContext = context.applicationContext

    suspend fun analyze(fen: String = START_FEN, depth: Int = 12, maxTimeMs: Long? = null): AnalysisReport =
        withContext(Dispatchers.IO) {
            val safeDepth = Math.min(MAX_ANALYSIS_DEPTH, Math.max(MIN_ANALYSIS_DEPTH, Math.round(depth.toFloat())))

            // Android may mount app-private files without execute permission.
            // Native libraries are extracted by PackageManager into nativeLibraryDir
            // with executable permissions, so launch the packaged binary directly.
            val nativeBinary = File(appContext.applicationInfo.nativeLibraryDir, "libstockfish.so")
            if (!nativeBinary.isFile || !nativeBinary.canExecute()) {
                throw IOException(
                    "The packaged Stockfish 19 ARM64 executable is missing or not executable: ${nativeBinary.absolutePath}"
                )
            }

            val engineDirectory = File(appContext.filesDir, "engines/stockfish19")
            if (!engineDirectory.exists() && !engineDirectory.mkdirs()) {
                throw IOException("Could not create the private Stockfish engine working directory.")
            }

            val process = ProcessBuilder(nativeBinary.absolutePath)
                .directory(engineDirectory)
                .redirectErrorStream(true)
                .start()
            val reader = process.inputStream.bufferedReader()
            val writer = process.outputStream.bufferedWriter()

            try {
                writer.write("uci\n")
                writer.flush()
                val handshake = readUntil(reader, 8_000) { it.trim() == "uciok" }
                val engineName = handshake.firstNotNullOfOrNull { line ->
                    Regex("^id name (.+)$").find(line)?.groupValues?.get(1)
                } ?: "Stockfish 19"

                writer.write("setoption name Threads value 1\n")
                writer.write("setoption name Hash value 64\n")
                writer.write("isready\n")
                writer.flush()
                readUntil(reader, 8_000) { it.trim() == "readyok" }

                writer.write("position fen " + fen + "\n")
                val safeTimeMs = maxTimeMs?.coerceIn(1_000L, 5_000L)
                writer.write(if (safeTimeMs == null) "go depth " + safeDepth + "\n" else "go depth " + safeDepth + " movetime " + safeTimeMs + "\n")
                writer.flush()
                val output = readUntil(reader, 45_000) { it.startsWith("bestmove ") }

                val bestMove = output.lastOrNull { it.startsWith("bestmove ") }
                    ?.split(Regex("\\s+"))?.getOrNull(1)
                    ?.takeUnless { it == "(none)" || it == "0000" }
                val info = output.lastOrNull { it.startsWith("info ") && it.contains(" pv ") }
                val parsed = parseInfo(info)

                AnalysisReport(
                    fen = fen,
                    depth = parsed?.depth ?: safeDepth,
                    nodes = parsed?.nodes ?: 0L,
                    nodesPerSecond = parsed?.nps ?: 0L,
                    bestMoveUci = bestMove,
                    variations = parsed?.let {
                        listOf(
                            PrincipalVariation(
                                rank = 1,
                                uciMoves = it.pv,
                                scoreCentipawns = it.scoreCp,
                                mateIn = it.mate,
                                depth = it.depth
                            )
                        )
                    } ?: emptyList(),
                    engineName = engineName,
                    completed = bestMove != null,
                    diagnostics = if (bestMove != null) {
                        listOf("Stockfish 19 UCI analysis completed.")
                    } else {
                        listOf("The engine finished without returning a legal best move.")
                    }
                )
            } finally {
                try {
                    writer.write("quit\n")
                    writer.flush()
                } catch (_: Exception) {
                }
                try { writer.close() } catch (_: Exception) { }
                try { reader.close() } catch (_: Exception) { }
                if (process.isAlive) {
                    process.destroy()
                    if (!process.waitFor(1, TimeUnit.SECONDS)) process.destroyForcibly()
                }
            }
        }

    private fun readUntil(
        reader: BufferedReader,
        timeoutMs: Long,
        stopWhen: (String) -> Boolean
    ): List<String> {
        val lines = mutableListOf<String>()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            while (reader.ready()) {
                val line = reader.readLine() ?: break
                lines += line
                if (stopWhen(line)) return lines
            }
            Thread.sleep(10)
        }
        throw IOException("Stockfish 19 did not respond before the timeout.")
    }

    private fun parseInfo(line: String?): ParsedInfo? {
        if (line == null) return null
        val tokens = line.trim().split(Regex("\\s+"))
        fun valueAfter(key: String): String? {
            val index = tokens.indexOf(key)
            return tokens.getOrNull(index + 1)
        }
        val depth = valueAfter("depth")?.toIntOrNull() ?: return null
        val nodes = valueAfter("nodes")?.toLongOrNull() ?: 0L
        val nps = valueAfter("nps")?.toLongOrNull() ?: 0L
        val scoreIndex = tokens.indexOf("score")
        val scoreType = tokens.getOrNull(scoreIndex + 1)
        val scoreValue = tokens.getOrNull(scoreIndex + 2)?.toIntOrNull()
        val pvIndex = tokens.indexOf("pv")
        val pv = if (pvIndex >= 0) tokens.drop(pvIndex + 1) else emptyList()
        return ParsedInfo(
            depth = depth,
            nodes = nodes,
            nps = nps,
            scoreCp = scoreValue.takeIf { scoreType == "cp" },
            mate = scoreValue.takeIf { scoreType == "mate" },
            pv = pv
        )
    }

    private data class ParsedInfo(
        val depth: Int,
        val nodes: Long,
        val nps: Long,
        val scoreCp: Int?,
        val mate: Int?,
        val pv: List<String>
    )

    companion object {
        const val START_FEN = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    }
}
