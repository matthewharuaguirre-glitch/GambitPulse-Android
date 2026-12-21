package com.gambitpulse.app

import com.github.cvb941.kchesslib.Board

/**
 * Reconstructs a complete standard-chess FEN only from an accessible, numbered
 * move list that begins at move 1. It deliberately refuses partial histories.
 */
internal object AccessibleChessPosition {
    data class Reconstructed(
        val fen: String,
        val sanMoves: List<String>
    )

    private val moveNumber = Regex("^\\d+\\.{1,3}$")
    private val sanMove = Regex(
        "^(?:O-O(?:-O)?|0-0(?:-0)?|[KQRBN]?[a-h]?[1-8]?x?[a-h][1-8](?:=[QRBN])?[+#]?)$"
    )

    fun reconstruct(visibleText: List<String>): Reconstructed? {
        // Prefer the longest single accessible text node containing a numbered
        // move list. Combining unrelated screen labels could fabricate a game.
        val source = visibleText
            .asSequence()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.length in 4..20_000 && Regex("(?:^|\\s)1\\.{1,3}(?:\\s|$)").containsMatchIn(it) }
            .maxByOrNull { it.length }
            ?: return null

        val tokens = source.split(Regex("\\s+"))
        val moves = ArrayList<String>()
        for (raw in tokens) {
            val token = raw.trim().trim(',', ';', '(', ')', '[', ']', '{', '}')
            if (token.isEmpty() || moveNumber.matches(token)) continue
            if (token in setOf("1-0", "0-1", "1/2-1/2", "*")) break
            val san = token.replace(Regex("[!?]+$"), "")
            if (sanMove.matches(san)) moves += san
        }
        if (moves.isEmpty()) return null

        // The first numbered move must be present; otherwise castling rights,
        // en-passant state and counters cannot safely be inferred from move 1.
        if (!source.contains(Regex("(?:^|\\s)1\\.{1,3}\\s*[a-hKQRBN0]"))) return null

        return try {
            val board = Board()
            board.setEnableEvents(false)
            for (move in moves) {
                if (!board.doMove(move)) return null
            }
            val fen = board.fen
            if (fen.split(' ').size != 6) return null
            Reconstructed(fen, moves)
        } catch (_: Exception) {
            // An incomplete or unsupported SAN sequence must never reach Stockfish.
            null
        }
    }

    fun isLegalUci(fen: String, uci: String?): Boolean {
        if (uci.isNullOrBlank() || !Regex("^[a-h][1-8][a-h][1-8][qrbn]?$").matches(uci)) return false
        return try {
            val board = Board()
            board.setEnableEvents(false)
            board.loadFromFen(fen)
            board.legalMoves().any { it.toString().equals(uci, ignoreCase = true) }
        } catch (_: Exception) {
            false
        }
    }
}
