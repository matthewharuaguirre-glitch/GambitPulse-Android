package com.gambitpulse.app

import com.gambitpulse.core.domain.PrincipalVariation
import kotlin.math.abs

/**
 * Chooses only among MultiPV candidates within a small centipawn window of
 * Stockfish's top line. Personalities never intentionally trade away a large
 * engine evaluation just to look stylistic.
 */
internal object PersonalityMoveSelector {
    private const val MAX_EVAL_LOSS_CP = 25

    data class Selection(val move: String, val variation: PrincipalVariation?)

    private data class Features(
        val capture: Boolean,
        val promotion: Boolean,
        val center: Float,
        val enemyKingPressure: Float,
        val pawnAdvance: Float,
        val piece: Char,
        val ownCaptures: Int,
        val opponentCaptures: Int,
        val recapture: Boolean,
        val pieceCount: Int
    )

    fun select(
        fen: String,
        variations: List<PrincipalVariation>,
        engineBestMove: String?,
        mode: String
    ): Selection {
        val fallback = variations.firstOrNull { it.uciMoves.firstOrNull() == engineBestMove }
            ?: variations.firstOrNull()
        val bestMove = engineBestMove ?: fallback?.uciMoves?.firstOrNull() ?: return Selection("Unavailable", null)
        val bestScore = fallback?.scoreCentipawns ?: variations.firstOrNull()?.scoreCentipawns
            ?: return Selection(bestMove, fallback)
        val safeCandidates = variations.filter { pv ->
            val move = pv.uciMoves.firstOrNull()
            val score = pv.scoreCentipawns
            !move.isNullOrBlank() && score != null && score >= bestScore - MAX_EVAL_LOSS_CP
        }
        if (safeCandidates.size < 2) return Selection(bestMove, fallback)

        val board = parseBoard(fen) ?: return Selection(bestMove, fallback)
        val endgame = board.count { it != '.' && it.lowercaseChar() != 'k' } <= 10
        if (mode == "Endgame Specialist" && !endgame) return Selection(bestMove, fallback)

        val chosen = safeCandidates.maxByOrNull { pv ->
            val features = featuresFor(board, fen, pv)
            styleScore(mode, features, endgame)
        } ?: return Selection(bestMove, fallback)
        return Selection(chosen.uciMoves.first(), chosen)
    }

    private fun parseBoard(fen: String): CharArray? {
        val placement = fen.trim().split(Regex("\\s+")).firstOrNull() ?: return null
        val ranks = placement.split("/")
        if (ranks.size != 8) return null
        val board = CharArray(64) { '.' }
        ranks.forEachIndexed { row, rank ->
            var file = 0
            for (piece in rank) {
                if (piece in '1'..'8') file += piece.digitToInt()
                else {
                    if (piece !in "prnbqkPRNBQK" || file >= 8) return null
                    board[row * 8 + file] = piece
                    file++
                }
            }
            if (file != 8) return null
        }
        return board
    }

    private fun featuresFor(
        original: CharArray,
        fen: String,
        pv: PrincipalVariation
    ): Features {
        val board = original.copyOf()
        val side = fen.trim().split(Regex("\\s+")).getOrNull(1) ?: "w"
        val own = if (side == "w") 1 else -1
        val move = pv.uciMoves.firstOrNull().orEmpty()
        if (move.length < 4) return Features(false, false, 0f, 0f, 0f, '.', 0, 0, false, board.count { it != '.' })
        val fromFile = move[0] - 'a'
        val fromRank = move[1].digitToIntOrNull() ?: 0
        val toFile = move[2] - 'a'
        val toRank = move[3].digitToIntOrNull() ?: 0
        if (fromFile !in 0..7 || toFile !in 0..7 || fromRank !in 1..8 || toRank !in 1..8) {
            return Features(false, false, 0f, 0f, 0f, '.', 0, 0, false, board.count { it != '.' })
        }
        val from = (8 - fromRank) * 8 + fromFile
        val to = (8 - toRank) * 8 + toFile
        val piece = board[from]
        val capture = board[to] != '.' || (piece.lowercaseChar() == 'p' && abs(fromFile - toFile) == 1 && board[to] == '.')
        val promotion = move.length >= 5
        val center = (3.5f - abs(toFile - 3.5f)) + (3.5f - abs(toRank - 4.5f))
        val enemyKing = board.indexOf(if (own == 1) 'k' else 'K')
        val enemyKingPressure = if (enemyKing >= 0) {
            val kingFile = enemyKing % 8
            val kingRank = 8 - enemyKing / 8
            7f - (abs(toFile - kingFile) + abs(toRank - kingRank)).toFloat()
        } else 0f
        val pawnAdvance = if (piece.lowercaseChar() == 'p') {
            if (own == 1) (toRank - fromRank).toFloat() else (fromRank - toRank).toFloat()
        } else 0f
        board[to] = if (promotion) {
            val promoted = move[4].lowercaseChar()
            if (own == 1) promoted.uppercaseChar() else promoted
        } else piece
        board[from] = '.'

        var turn = -own
        var ownCaptures = 0
        var opponentCaptures = 0
        var sawOpponentCapture = false
        var recapture = false
        for (next in pv.uciMoves.drop(1).take(4)) {
            if (next.length < 4) continue
            val ff = next[0] - 'a'
            val fr = next[1].digitToIntOrNull() ?: continue
            val tf = next[2] - 'a'
            val tr = next[3].digitToIntOrNull() ?: continue
            if (ff !in 0..7 || tf !in 0..7 || fr !in 1..8 || tr !in 1..8) continue
            val fi = (8 - fr) * 8 + ff
            val ti = (8 - tr) * 8 + tf
            val moving = board[fi]
            val isCapture = board[ti] != '.' || (moving.lowercaseChar() == 'p' && abs(ff - tf) == 1 && board[ti] == '.')
            if (isCapture) {
                if (turn == own) {
                    ownCaptures++
                    if (sawOpponentCapture) recapture = true
                } else {
                    opponentCaptures++
                    sawOpponentCapture = true
                }
            }
            board[ti] = if (next.length >= 5) {
                val promoted = next[4].lowercaseChar()
                if (turn == 1) promoted.uppercaseChar() else promoted
            } else moving
            board[fi] = '.'
            turn = -turn
        }
        return Features(
            capture, promotion, center, enemyKingPressure, pawnAdvance, piece,
            ownCaptures, opponentCaptures, recapture, original.count { it != '.' }
        )
    }

    private fun styleScore(mode: String, f: Features, endgame: Boolean): Float = when (mode) {
        "Crazy" -> (if (f.capture) 4f else 0f) + (if (f.promotion) 6f else 0f) + f.ownCaptures * 1.5f + f.center * .55f
        "Aggressive" -> (if (f.capture) 5f else 0f) + (if (f.promotion) 4f else 0f) + f.enemyKingPressure * 1.4f + f.ownCaptures
        "Trapper" -> (if (f.recapture) 5f else 0f) + f.opponentCaptures * 1.3f + f.ownCaptures * 2f + f.enemyKingPressure * .3f
        "Defensive" -> (if (!f.capture) 3f else 0f) - f.opponentCaptures * 1.4f + f.center * .35f - f.enemyKingPressure * .15f
        "Positional" -> (if (!f.capture) 2.5f else 0f) + f.center * 1.5f + (if (f.piece.lowercaseChar() == 'n' || f.piece.lowercaseChar() == 'b') 1f else 0f)
        "Counterattacker" -> (if (f.recapture) 4f else 0f) + f.ownCaptures * 2f + f.enemyKingPressure * .65f + f.center * .35f
        "Endgame Specialist" -> if (endgame) f.center * 1.1f + f.pawnAdvance * 2f + (if (f.piece.lowercaseChar() == 'k') f.center * 1.5f else 0f) else 0f
        else -> 0f
    }
}
