package com.gambitpulse.app

/**
 * Adapter for the Fenshot tile-classifier output.
 *
 * Fenshot emits piece-placement FEN in standard rank-8-to-rank-1 order,
 * while its 64 confidence values are ordered A1-to-H8. This adapter
 * reconciles those two orders and feeds the existing strict validator.
 *
 * This is integration glue only: a Fenshot/ONNX inference session must
 * still produce the placement and confidence values before this class
 * can be used by live screen capture.
 */
internal object FenshotPlacementAdapter {
    fun decode(
        placement: String,
        confidencesA1ToH8: List<Float>
    ): BoardPositionDecoder.Result {
        if (confidencesA1ToH8.size != 64) {
            return BoardPositionDecoder.Result.Rejected(
                "Expected 64 confidence values; received ${confidencesA1ToH8.size}."
            )
        }

        val ranks = placement.split("/")
        if (ranks.size != 8) {
            return BoardPositionDecoder.Result.Rejected("The recognizer returned an invalid FEN rank count.")
        }

        val predictions = mutableListOf<BoardPositionDecoder.SquarePrediction>()
        for (fenRankIndex in 0 until 8) {
            var file = 0
            for (symbol in ranks[fenRankIndex]) {
                if (symbol in '1'..'8') {
                    repeat(symbol.digitToInt()) {
                        if (file >= 8) {
                            return BoardPositionDecoder.Result.Rejected("The recognizer returned an oversized FEN rank.")
                        }
                        val confidenceIndex = (7 - fenRankIndex) * 8 + file
                        predictions += BoardPositionDecoder.SquarePrediction(
                            "empty",
                            confidencesA1ToH8[confidenceIndex]
                        )
                        file++
                    }
                } else {
                    val lower = symbol.lowercaseChar()
                    if (lower !in "kqrbnp") {
                        return BoardPositionDecoder.Result.Rejected("The recognizer returned an unsupported chess piece.")
                    }
                    if (file >= 8) {
                        return BoardPositionDecoder.Result.Rejected("The recognizer returned an oversized FEN rank.")
                    }
                    val confidenceIndex = (7 - fenRankIndex) * 8 + file
                    val color = if (symbol.isUpperCase()) "w" else "b"
                    predictions += BoardPositionDecoder.SquarePrediction(
                        color + lower,
                        confidencesA1ToH8[confidenceIndex]
                    )
                    file++
                }
            }
            if (file != 8) {
                return BoardPositionDecoder.Result.Rejected("The recognizer returned a rank that does not contain eight squares.")
            }
        }
        return BoardPositionDecoder.decode(predictions)
    }
}
