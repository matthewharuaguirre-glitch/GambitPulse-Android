package com.gambitpulse.app

/**
 * Validates Fenshot's documented aggregate-confidence result without inventing
 * per-square confidence scores. Fenshot 0.1.6 returns placement, meanConfidence,
 * minConfidence and reliable; it does not return a 64-item confidence array.
 */
internal object FenshotPlacementAdapter {
    fun decode(
        placement: String,
        meanConfidence: Float,
        minConfidence: Float,
        boardGeometry: BoardPositionDecoder.BoardGeometry? = null
    ): BoardPositionDecoder.Result {
        if (!meanConfidence.isFinite() || meanConfidence !in 0f..1f ||
            !minConfidence.isFinite() || minConfidence !in 0f..1f
        ) {
            return BoardPositionDecoder.Result.Rejected("The recognizer returned invalid confidence values.")
        }
        if (minConfidence < 0.72f) {
            return BoardPositionDecoder.Result.Rejected(
                "Board recognition is uncertain (weakest square ${"%.2f".format(java.util.Locale.US, minConfidence)})."
            )
        }

        val ranks = placement.split("/")
        if (ranks.size != 8) {
            return BoardPositionDecoder.Result.Rejected("The recognizer returned an invalid FEN rank count.")
        }

        val labels = mutableListOf<String>()
        for (rank in ranks) {
            var fileCount = 0
            for (symbol in rank) {
                if (symbol in '1'..'8') {
                    val empty = symbol.digitToInt()
                    fileCount += empty
                    repeat(empty) { labels += "empty" }
                } else {
                    val lower = symbol.lowercaseChar()
                    if (lower !in "kqrbnp") {
                        return BoardPositionDecoder.Result.Rejected("The recognizer returned an unsupported chess piece.")
                    }
                    fileCount++
                    labels += (if (symbol.isUpperCase()) "w" else "b") + lower
                }
                if (fileCount > 8) {
                    return BoardPositionDecoder.Result.Rejected("The recognizer returned an oversized FEN rank.")
                }
            }
            if (fileCount != 8) {
                return BoardPositionDecoder.Result.Rejected("The recognizer returned a rank that does not contain eight squares.")
            }
        }
        if (labels.size != 64) {
            return BoardPositionDecoder.Result.Rejected("The recognizer did not return exactly 64 squares.")
        }

        val whiteKings = labels.count { it == "wk" }
        val blackKings = labels.count { it == "bk" }
        if (whiteKings != 1 || blackKings != 1) {
            return BoardPositionDecoder.Result.Rejected("A valid position must contain exactly one white king and one black king.")
        }
        val counts = labels.filter { it != "empty" }.groupingBy { it }.eachCount()
        if (counts.any { (piece, count) ->
                val maximum = when {
                    piece.endsWith("p") -> 8
                    piece.endsWith("k") -> 1
                    else -> 10
                }
                count > maximum
            }) {
            return BoardPositionDecoder.Result.Rejected("The detected position contains an impossible number of pieces.")
        }

        val fenRanks = ranks.joinToString("/")
        return BoardPositionDecoder.Result.Accepted(
            piecePlacementFen = fenRanks,
            meanConfidence = meanConfidence,
            occupiedSquares = labels.count { it != "empty" },
            boardGeometry = boardGeometry
        )
    }
}
