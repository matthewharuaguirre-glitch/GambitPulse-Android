package com.gambitpulse.core.engine

/**
 * Parsed from the selected engine's own "option name ... type ..." UCI handshake lines.
 * Absence means unsupported/unknown; callers must never infer a capability from a UI control.
 */
data class UciOption(
    val name: String,
    val type: String,
    val defaultValue: String? = null,
    val min: Int? = null,
    val max: Int? = null,
    val variants: List<String> = emptyList()
)

data class UciCapabilities(
    val engineName: String?,
    val options: Map<String, UciOption>,
    val handshakeVerified: Boolean
) {
    fun supports(name: String): Boolean = options.containsKey(name.lowercase())
    fun spinRange(name: String): IntRange? {
        val option = options[name.lowercase()] ?: return null
        if (option.type != "spin") return null
        val low = option.min ?: return null
        val high = option.max ?: return null
        return low..high
    }

    val eloRange: IntRange?
        get() = if (supports("UCI_LimitStrength") && supports("UCI_Elo")) spinRange("UCI_Elo") else null

    val engineCapLabel: String
        get() {
            val supportedEloRange = eloRange
            return when {
                supportedEloRange != null ->
                    "Elo limit supported: ${supportedEloRange.first}–${supportedEloRange.last}"
                supports("Skill Level") -> "Skill Level supported; Elo limit unavailable"
                else -> "Normal Stockfish — no advertised strength-limit option"
            }
        }
}

object UciOptionParser {
    private val optionStart = Regex("^option name (.+?) type (check|spin|combo|button|string)(.*)$", RegexOption.IGNORE_CASE)

    fun parse(lines: List<String>): UciCapabilities {
        val options = linkedMapOf<String, UciOption>()
        var engineName: String? = null
        var handshake = false
        lines.forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("id name ", ignoreCase = true) -> engineName = line.substringAfter("id name ").trim()
                line.equals("uciok", ignoreCase = true) -> handshake = true
                else -> {
                    val match = optionStart.matchEntire(line) ?: return@forEach
                    val name = match.groupValues[1].trim()
                    val type = match.groupValues[2].lowercase()
                    val tail = match.groupValues[3]
                    fun field(key: String): String? =
                        Regex("(?:^|\\s)$key\\s+(.+?)(?=\\s+(?:default|min|max|var)\\s+|$)", RegexOption.IGNORE_CASE)
                            .find(tail)?.groupValues?.get(1)?.trim()
                    val option = UciOption(
                        name = name,
                        type = type,
                        defaultValue = field("default"),
                        min = field("min")?.toIntOrNull(),
                        max = field("max")?.toIntOrNull(),
                        variants = Regex("(?:^|\\s)var\\s+(.+?)(?=\\s+var\\s+|$)", RegexOption.IGNORE_CASE)
                            .findAll(tail).map { it.groupValues[1].trim() }.toList()
                    )
                    options[name.lowercase()] = option
                }
            }
        }
        return UciCapabilities(engineName, options, handshake)
    }
}
