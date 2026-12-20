package com.gambitpulse.core.domain

enum class PersonalityId {
    NORMAL, CRAZY, HUMAN, TRAPPER, DEFENSIVE, STRATEGIC, ENDGAME_MASTER, SACRIFICE, RANDOM
}

enum class ArrowStyle { STANDARD, NEON, DASHED, DOUBLE, PULSE, SHARP, GOLD, CHAOTIC, ADAPTIVE }

data class PersonalityProfile(
    val id: PersonalityId,
    val displayName: String,
    val description: String,
    val arrowStyle: ArrowStyle,
    /** Relative search/choice bias. The engine adapter must translate this into real supported options. */
    val styleBias: Map<String, Int> = emptyMap()
)

data class EngineConfig(
    val requestedDepth: Int = 15,
    val skillLevel: Int = 20,
    /** User's requested target; it is not proof the binary supports this value. */
    val requestedElo: Int? = null,
    /** Populated only from the selected binary's advertised UCI_LimitStrength/UCI_Elo options. */
    val supportedEloRange: IntRange? = null,
    /** Human-readable capability label derived from runtime option detection. */
    val engineCapLabel: String = "Normal Stockfish",
    val threads: Int = 1,
    val hashMb: Int = 128,
    val personality: PersonalityId = PersonalityId.NORMAL
) {
    init {
        require(requestedDepth in 1..18)
        require(skillLevel in 0..20)
        require(requestedElo == null || requestedElo in 1345..3500)
        require(supportedEloRange == null || supportedEloRange.first <= supportedEloRange.last)
        require(threads >= 1)
        require(hashMb >= 16)
    }
}

data class PrincipalVariation(
    val rank: Int,
    val uciMoves: List<String>,
    val scoreCentipawns: Int?,
    val mateIn: Int?,
    val depth: Int
)

data class AnalysisReport(
    val fen: String,
    val depth: Int,
    val nodes: Long,
    val nodesPerSecond: Long,
    val bestMoveUci: String?,
    val variations: List<PrincipalVariation>,
    val engineName: String,
    val completed: Boolean,
    val diagnostics: List<String> = emptyList(),
    val engineCapLabel: String = "Normal Stockfish"
)

data class OverlayState(
    val visible: Boolean = false,
    val expanded: Boolean = false,
    val targetPackage: String? = null,
    val selectedPersonality: PersonalityId = PersonalityId.NORMAL,
    val analysisEnabled: Boolean = false
)

object PersonalityProfiles {
    val normal = PersonalityProfile(PersonalityId.NORMAL, "Normal Stockfish",
        "Unmodified Stockfish playing and analysis behavior.", ArrowStyle.STANDARD)

    val all = listOf(
        normal,
        PersonalityProfile(PersonalityId.CRAZY, "Crazy", "Prioritizes unusual, sharp continuations.", ArrowStyle.CHAOTIC,
            mapOf("sharpness" to 5, "risk" to 5)),
        PersonalityProfile(PersonalityId.HUMAN, "Human", "Uses a controlled strength limit and less engine-like choices.", ArrowStyle.PULSE,
            mapOf("humanLike" to 5)),
        PersonalityProfile(PersonalityId.TRAPPER, "Trapper", "Looks for tactical traps and forcing ideas.", ArrowStyle.SHARP,
            mapOf("tactics" to 5, "forcing" to 4)),
        PersonalityProfile(PersonalityId.DEFENSIVE, "Defensive", "Favors king safety and resilient positions.", ArrowStyle.DOUBLE,
            mapOf("safety" to 5, "risk" to -3)),
        PersonalityProfile(PersonalityId.STRATEGIC, "Strategic", "Favors positional plans and long-term structure.", ArrowStyle.NEON,
            mapOf("positional" to 5)),
        PersonalityProfile(PersonalityId.ENDGAME_MASTER, "Endgame Master", "Emphasizes endgame technique and simplification.", ArrowStyle.GOLD,
            mapOf("endgame" to 5)),
        PersonalityProfile(PersonalityId.SACRIFICE, "Sacrifice", "Explores sound attacking sacrifices when justified.", ArrowStyle.DASHED,
            mapOf("initiative" to 5, "risk" to 2)),
        PersonalityProfile(PersonalityId.RANDOM, "Random Personality", "Selects a profile for each new game.", ArrowStyle.ADAPTIVE)
    )
}
