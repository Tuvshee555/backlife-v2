package com.backlife.feed.blocker

/**
 * Topics that are closed on YouTube whatever tab they are reached from: manhwa-style
 * recap videos, and gaming of every kind except chess.
 *
 * It goes by words in the video's title, its channel's name and what is typed into search.
 * A video that names none of them gets through; that is the limit of matching by words.
 * The same lists are in tools/pc/BackLifePC.cmd for the computer; keep the two alike.
 */
object Topics {
    private val MANHWA = Regex(
        "\\b(manhwa|manhwas|manhua|manhuas|manga|mangas|webtoon|webtoons|donghua|isekai|murim|webnovel|regressor|" +
            "web novel|light novel|reincarnated|max[- ]level|(sss|ss|s|f)[- ]rank(ed|er)?|" +
            "(anime|comic|comics) recap|recap (anime|comic|comics))\\b",
    )
    private val GAMING = Regex(
        "\\b(cs ?go|cs:go|cs ?2|counter[- ]?strike|valorant|fortnite|minecraft|roblox|gta|pubg|free fire|mobile legends|" +
            "mlbb|dota|league of legends|warzone|call of duty|apex legends|overwatch|genshin|honkai|elden ring|" +
            "ea fc|efootball|clash royale|clash of clans|brawl stars|among us|gameplay|gaming|gamer|gamers|" +
            "walkthrough|playthrough|let'?s play|speedrun|speedruns|esports|e-sports|faceit|playstation|ps5|xbox|" +
            "nintendo|video games?|pc games?|mobile games?)\\b",
    )
    private val CHESS = Regex("\\b(chess|lichess|checkmate|grandmaster|gothamchess|magnus|hikaru)\\b")

    /** "manhwa", "gaming" or null. */
    fun banned(text: String): String? {
        val t = text.lowercase()
        if (MANHWA.containsMatchIn(t)) return "manhwa"
        if (GAMING.containsMatchIn(t) && !CHESS.containsMatchIn(t)) return "gaming"
        return null
    }
}
