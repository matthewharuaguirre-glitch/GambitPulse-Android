package com.gambitpulse.app

/**
 * Converts 64 ordered square predictions into a safe piece-placement FEN.
 *
 * Input order is FEN order: a8..h8, a7..h7, ... a1..h1.
 * The decoder intentionally refuses uncertain or structurally impossible
 * positions instead of passing a guessed board to Stockfish.
 *
 * Side-to-move, castling rights, en-passant and move counters cannot be
 * recovered from a single screenshot. This class returns piece placement only.
 */
internal object BoardPositionDecoder {
    private const val SQUARE_COUNT = 64
    private const val MIN_CONFIDENCE = 0.72f

    private val supportedLabels = setOf(
        "empty",
        "bb", "bk", "bn", "bp", "bq", "br",
        "wb", "wk", "wn", "wp", "wq", "wr"
    )

    data class BoardGeometry(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val blackAtBottom: Boolean
    )

    data class SquarePrediction(
        val label: String,
        val confidence: Float
    )

    sealed class Result {
        data class Accepted(
            val piecePlacementFen: String,
            val meanConfidence: Float,
            val occupiedSquares: Int,
            val boardGeometry: BoardGeometry? = null
        ) : Result()

        data class Rejected(val reason: String) : Result()
    }

    fun decode(predictions: List<SquarePrediction>): Result {
        if (predictions.size != SQUARE_COUNT) {
            return Result.Rejected("Expected 64 square predictions; received ${predictions.size}.")
        }

        if (predictions.any {
                it.label !in supportedLabels ||
                    !it.confidence.isFinite() ||
                    it.confidence !in 0f..1f
            }) {
            return Result.Rejected("The recognizer returned an unsupported label or invalid confidence.")
        }

        val meanConfidence = predictions.map { it.confidence }.average().toFloat()
        val weakest = predictions.minOf { it.confidence }
        if (weakest < MIN_CONFIDENCE) {
            return Result.Rejected(
                "Board recognition is uncertain (weakest square ${"%.2f".format(java.util.Locale.US, weakest)})."
            )
        }

        val labels = predictions.map { it.label }
        val whiteKings = labels.count { it == "wk" }
        val blackKings = labels.count { it == "bk" }
        if (whiteKings != 1 || blackKings != 1) {
            return Result.Rejected("A valid position must contain exactly one white king and one black king.")
        }

        val pieceCounts = labels.filter { it != "empty" }.groupingBy { it }.eachCount()
        if (pieceCounts.any { (piece, count) ->
                val maximum = if (piece.endsWith("p")) 8 else if (piece.endsWith("k")) 1 else 10
                count > maximum
            }) {
            return Result.Rejected("The detected position contains an impossible number of pieces.")
        }

        val ranks = (0 until 8).map { rank ->
            val encoded = StringBuilder()
            var emptyCount = 0
            for (file in 0 until 8) {
                val label = labels[rank * 8 + file]
                if (label == "empty") {
                    emptyCount++
                } else {
                    if (emptyCount > 0) {
                        encoded.append(emptyCount)
                        emptyCount = 0
                    }
                    encoded.append(toFenPiece(label))
                }
            }
            if (emptyCount > 0) encoded.append(emptyCount)
            encoded.toString()
        }

        return Result.Accepted(
            piecePlacementFen = ranks.joinToString("/"),
            meanConfidence = meanConfidence,
            occupiedSquares = labels.count { it != "empty" }
        )
    }

    private fun toFenPiece(label: String): Char {
        val piece = label[1]
        return if (label[0] == 'w') piece.uppercaseChar() else piece
    }
}
